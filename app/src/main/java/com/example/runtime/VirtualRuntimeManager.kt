package com.example.runtime

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.InstanceStatus
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.storage.InstanceStoragePaths
import com.example.storage.VirtualStorageManager
import dalvik.system.DexClassLoader
import java.io.File
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PendingLaunchRecord(
  val launchToken: String,
  val session: GuestRuntimeSession,
  val targetActivityClassName: String,
  val guestIntent: Intent?,
)

class GuestRuntimeSession(
  val sessionId: String,
  val packageRecord: VirtualPackageRecord,
  val instanceRecord: VirtualInstanceRecord,
  val storagePaths: InstanceStoragePaths,
  val guestClassLoader: ClassLoader,
  val guestResources: Resources,
  val guestApplicationInfo: ApplicationInfo,
  val resourceStrategy: String,
) {
  val instanceId: String
    get() = instanceRecord.instanceId

  var guestApplication: Application? = null
  val activeActivities: MutableList<WeakReference<Activity>> = mutableListOf()
}

object VirtualRuntimeManager {
  const val EXTRA_LAUNCH_TOKEN = "com.example.jvirtu.EXTRA_LAUNCH_TOKEN"

  private lateinit var appContext: Context
  lateinit var storageManager: VirtualStorageManager
    private set
  lateinit var registryRepository: VirtualRegistryRepository
    private set

  private val activeSessions = ConcurrentHashMap<String, GuestRuntimeSession>()
  private val pendingLaunches = ConcurrentHashMap<String, PendingLaunchRecord>()
  private val boundActivities: MutableMap<Activity, PendingLaunchRecord> =
    Collections.synchronizedMap(IdentityHashMap())

  fun initialize(
    context: Context,
    storage: VirtualStorageManager,
    registry: VirtualRegistryRepository,
  ) {
    appContext = context.applicationContext
    storageManager = storage
    registryRepository = registry
  }

  fun isInitialized(): Boolean = ::appContext.isInitialized

  fun activeSession(instanceId: String): GuestRuntimeSession? = activeSessions[instanceId]

  fun launchInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ): Result<GuestRuntimeSession> = runCatching {
    val targetActivity =
      pkg.launchActivityClassName
        ?: pkg.declaredActivities.firstOrNull()
        ?: error("No launchable Activity found in ${pkg.packageName}")

    val session = activeSessions[instance.instanceId] ?: createSession(pkg, instance)
    val token = UUID.randomUUID().toString()
    val guestIntent = Intent().setClassName(pkg.packageName, targetActivity)
    pendingLaunches[token] =
      PendingLaunchRecord(
        launchToken = token,
        session = session,
        targetActivityClassName = targetActivity,
        guestIntent = guestIntent,
      )

    val stubIntent =
      Intent(launcherContext, StubActivityStandard::class.java).apply {
        putExtra(EXTRA_LAUNCH_TOKEN, token)
        if (launcherContext !is Activity) {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      }

    registryRepository.updateInstanceState(
      instanceId = instance.instanceId,
      status = InstanceStatus.RUNNING,
      lastLaunchedAtMillis = System.currentTimeMillis(),
      lastError = null,
    )
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      sessionId = session.sessionId,
      component = targetActivity,
      event = "LAUNCH_STUB_ACTIVITY",
      detail = "token=$token resourceStrategy=${session.resourceStrategy}",
    )
    launcherContext.startActivity(stubIntent)
    session
  }.onFailure { err ->
    RuntimeLogStore.log(
      level = LogLevel.ERROR,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      component = "VirtualRuntimeManager",
      event = "LAUNCH_FAILED",
      detail = err.message ?: "Unknown launch error",
      throwable = err,
    )
    registryRepository.updateInstanceState(
      instanceId = instance.instanceId,
      status = InstanceStatus.CRASHED,
      lastError = err.message ?: err.javaClass.simpleName,
    )
  }

  private fun createSession(
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ): GuestRuntimeSession {
    val sessionId = "sess_${UUID.randomUUID().toString().take(8)}"
    val storagePaths = storageManager.instancePaths(instance.instanceId)
    val nativeLibDir = storageManager.guestNativeDir(pkg.virtualPackageId)
    val apkFile = File(pkg.baseApkPath)
    require(apkFile.exists()) { "Guest base.apk missing at ${pkg.baseApkPath}" }

    val bootParent = appContext.classLoader.parent ?: ClassLoader.getSystemClassLoader()
    val guestClassLoader =
      DexClassLoader(
        apkFile.absolutePath,
        storagePaths.codeCacheDir.absolutePath,
        nativeLibDir.absolutePath,
        bootParent,
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      sessionId = sessionId,
      component = "DexClassLoader",
      event = "CLASSLOADER_CREATED",
      detail = "dex=${apkFile.name} parent=${bootParent.javaClass.simpleName}",
    )

    val loadedRes =
      GuestResourceLoader.load(
        hostContext = appContext,
        pkg = pkg,
        instanceDataDir = storagePaths.dataDir.absolutePath,
        sessionId = sessionId,
      )

    val session =
      GuestRuntimeSession(
        sessionId = sessionId,
        packageRecord = pkg,
        instanceRecord = instance,
        storagePaths = storagePaths,
        guestClassLoader = guestClassLoader,
        guestResources = loadedRes.resources,
        guestApplicationInfo = loadedRes.applicationInfo,
        resourceStrategy = loadedRes.strategy,
      )

    val guestAppContext = VirtualGuestContext(appContext, session, storageManager)
    val appClassName = pkg.applicationClassName ?: Application::class.java.name
    val appClass =
      if (appClassName == Application::class.java.name) {
        Application::class.java
      } else {
        guestClassLoader.loadClass(appClassName)
      }

    // Public SDK Instrumentation.newApplication attaches guestAppContext via framework Application.attach
    val instrumentation = Instrumentation()
    val guestApp = Instrumentation.newApplication(appClass, guestAppContext)
    session.guestApplication = guestApp
    instrumentation.callApplicationOnCreate(guestApp)

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      sessionId = sessionId,
      component = appClassName,
      event = "GUEST_APPLICATION_ON_CREATE",
      detail = "Application instantiated via Instrumentation.newApplication",
    )

    activeSessions[instance.instanceId] = session
    return session
  }

  fun rewriteGuestIntentIfNeeded(
    session: GuestRuntimeSession,
    intent: Intent,
    callerContext: Context,
  ): Intent {
    val targetClass = intent.component?.className ?: return intent
    val targetPkg = intent.component?.packageName
    val isGuestComponent =
      (targetPkg == null || targetPkg == session.packageRecord.packageName || targetPkg == appContext.packageName) &&
        session.packageRecord.declaredActivities.contains(targetClass)

    if (!isGuestComponent) {
      return intent
    }

    val token = UUID.randomUUID().toString()
    val guestIntentCopy = Intent(intent).apply { setClassName(session.packageRecord.packageName, targetClass) }
    pendingLaunches[token] =
      PendingLaunchRecord(
        launchToken = token,
        session = session,
        targetActivityClassName = targetClass,
        guestIntent = guestIntentCopy,
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = targetClass,
      event = "INTENT_REWRITTEN_TO_STUB",
      detail = "token=$token",
    )

    return Intent(callerContext, StubActivityStandard::class.java).apply {
      putExtra(EXTRA_LAUNCH_TOKEN, token)
      intent.extras?.let { putExtras(it) }
      putExtra(EXTRA_LAUNCH_TOKEN, token)
      if (callerContext !is Activity) {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    }
  }

  fun findPendingLaunch(token: String?): PendingLaunchRecord? =
    if (token.isNullOrBlank()) null else pendingLaunches[token]

  fun bindActivityInstance(activity: Activity, record: PendingLaunchRecord) {
    boundActivities[activity] = record
    record.session.activeActivities.add(WeakReference(activity))
  }

  fun lookupBoundActivity(activity: Activity): PendingLaunchRecord? = boundActivities[activity]

  fun onActivityDestroyed(activity: Activity) {
    val record = boundActivities.remove(activity) ?: return
    record.session.activeActivities.removeAll { it.get() == null || it.get() === activity }
  }

  fun stopInstance(instanceId: String) {
    val session = activeSessions.remove(instanceId)
    if (session != null) {
      val toFinish = session.activeActivities.mapNotNull { it.get() }
      toFinish.forEach { act ->
        runCatching {
          if (!act.isFinishing) act.finish()
        }
      }
      pendingLaunches.entries.removeIf { it.value.session.instanceId == instanceId }
      RuntimeLogStore.log(
        level = LogLevel.INFO,
        packageId = session.packageRecord.virtualPackageId,
        instanceId = instanceId,
        sessionId = session.sessionId,
        component = "VirtualRuntimeManager",
        event = "INSTANCE_STOPPED",
        detail = "Closed ${toFinish.size} active Guest activities",
      )
    }
    registryRepository.updateInstanceState(instanceId = instanceId, status = InstanceStatus.STOPPED)
  }
}
