package com.example.runtime

import android.app.Activity
import android.app.AppComponentFactory
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.os.Build
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.InstanceStatus
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.storage.InstanceStoragePaths
import com.example.storage.VirtualStorageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
  val startedAtMillis: Long = System.currentTimeMillis(),
) {
  val instanceId: String
    get() = instanceRecord.instanceId

  @Volatile var state: RuntimeSessionState = RuntimeSessionState.INITIALIZING
  @Volatile var guestApplication: Application? = null
  @Volatile var guestComponentFactory: AppComponentFactory? = null
  @Volatile var lastCrash: CrashRecord? = null

  val activeActivities: MutableList<WeakReference<Activity>> =
    Collections.synchronizedList(mutableListOf())
  private val probes = ConcurrentHashMap<String, AdapterProbeResult>()

  fun recordProbe(probe: AdapterProbeResult) {
    probes[probe.component] = probe
  }

  fun snapshot(): SessionSnapshot {
    val liveActivities =
      synchronized(activeActivities) {
        activeActivities.count { it.get()?.let { act -> !act.isDestroyed } == true }
      }
    return SessionSnapshot(
      sessionId = sessionId,
      instanceId = instanceId,
      packageId = packageRecord.virtualPackageId,
      state = state,
      startedAtMillis = startedAtMillis,
      resourceStrategy = resourceStrategy,
      activeActivityCount = liveActivities,
      adapterProbes = probes.values.sortedBy { it.component },
      lastCrash = lastCrash,
    )
  }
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

  private val _sessionSnapshots = MutableStateFlow<List<SessionSnapshot>>(emptyList())
  val sessionSnapshots: StateFlow<List<SessionSnapshot>> = _sessionSnapshots.asStateFlow()

  fun initialize(
    context: Context,
    storage: VirtualStorageManager,
    registry: VirtualRegistryRepository,
  ) {
    appContext = context.applicationContext
    storageManager = storage
    registryRepository = registry
    CrashBoundary.installUncaughtObserver(
      storageManager = storage,
      registryRepository = registry,
      activeSessionProvider = { activeSessions.values.toList() },
    )
    publishSnapshots()
  }

  fun isInitialized(): Boolean = ::appContext.isInitialized

  fun activeSession(instanceId: String): GuestRuntimeSession? = activeSessions[instanceId]

  fun readPersistedCrash(instanceId: String): CrashRecord? =
    CrashBoundary.readCrashRecord(storageManager, instanceId)

  fun launchInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ): Result<GuestRuntimeSession> {
    val sessionIdHint = activeSessions[instance.instanceId]?.sessionId ?: "prelaunch"
    return runCatching {
      val targetActivity =
        pkg.launchActivityClassName
          ?: pkg.declaredActivities.firstOrNull()
          ?: error("No launchable Activity found in ${pkg.packageName}")

      CrashBoundary.clearCrashRecord(storageManager, instance.instanceId)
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
      publishSnapshots()
      session
    }.onFailure { err ->
      val crash = CrashBoundary.buildCrashRecord(sessionIdHint, "VirtualRuntimeManager.launch", err)
      CrashBoundary.saveCrashRecord(storageManager, instance.instanceId, crash)
      activeSessions[instance.instanceId]?.let {
        it.state = RuntimeSessionState.CRASHED
        it.lastCrash = crash
      }
      RuntimeLogStore.log(
        level = LogLevel.ERROR,
        packageId = pkg.virtualPackageId,
        instanceId = instance.instanceId,
        sessionId = sessionIdHint,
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
      publishSnapshots()
    }
  }

  fun restartInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ): Result<GuestRuntimeSession> {
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      component = "VirtualRuntimeManager",
      event = "INSTANCE_RESTART_REQUESTED",
      detail = "Preserving persistent files/prefs/databases",
    )
    stopInstance(instance.instanceId)
    val refreshed = registryRepository.findInstance(instance.instanceId) ?: instance
    return launchInstance(launcherContext, pkg, refreshed)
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

    val (guestClassLoader, classLoaderProbe) =
      GuestClassLoaderFactory.create(
        hostContext = appContext,
        baseApkPath = apkFile.absolutePath,
        splitApkPaths = pkg.splitApkPaths,
        optimizedCodeCacheDir = storagePaths.codeCacheDir,
        nativeLibraryDir = nativeLibDir,
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      sessionId = sessionId,
      component = "GuestClassLoaderFactory",
      event = "CLASSLOADER_CREATED",
      detail = classLoaderProbe.detail,
    )

    val loadedRes =
      GuestResourceLoader.load(
        hostContext = appContext,
        pkg = pkg,
        instanceDataDir = storagePaths.dataDir.absolutePath,
        sessionId = sessionId,
      )
    val resourceProbe =
      AdapterProbeResult(
        component = "GuestResources",
        status =
          if (loadedRes.strategy == "PUBLIC_SDK_GET_RESOURCES_FOR_APP") CompatibilityStatus.WORKING
          else CompatibilityStatus.EXPERIMENTAL,
        detail = loadedRes.strategy,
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
    session.recordProbe(classLoaderProbe)
    session.recordProbe(resourceProbe)
    session.recordProbe(
      AdapterProbeResult(
        component = "VirtualStorage",
        status = CompatibilityStatus.WORKING,
        detail = "files=${storagePaths.filesDir.name}, prefs=XML, db=SQLite",
      )
    )

    val guestAppContext = VirtualGuestContext(appContext, session, storageManager)
    val createdApp =
      GuestApplicationFactory.createAndInitialize(
        guestClassLoader = guestClassLoader,
        guestAppContext = guestAppContext,
        applicationClassName = pkg.applicationClassName,
        appComponentFactoryClassName = pkg.appComponentFactoryClassName,
        packageId = pkg.virtualPackageId,
        instanceId = instance.instanceId,
        sessionId = sessionId,
      )
    session.guestApplication = createdApp.application
    session.guestComponentFactory = createdApp.guestComponentFactory
    session.recordProbe(createdApp.probeResult)
    session.state = RuntimeSessionState.APPLICATION_READY

    activeSessions[instance.instanceId] = session
    publishSnapshots()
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
    val guestIntentCopy =
      Intent(intent).apply { setClassName(session.packageRecord.packageName, targetClass) }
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
    record.session.recordProbe(
      AdapterProbeResult(
        component = "HostAppComponentFactory",
        status =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) CompatibilityStatus.WORKING
          else CompatibilityStatus.UNSUPPORTED,
        detail = "Instantiated ${activity.javaClass.simpleName}",
      )
    )
    publishSnapshots()
  }

  fun lookupBoundActivity(activity: Activity): PendingLaunchRecord? = boundActivities[activity]

  fun markActivityCreated(activity: Activity) {
    val record = boundActivities[activity] ?: return
    record.session.state = RuntimeSessionState.ACTIVE
    publishSnapshots()
  }

  fun onActivityDestroyed(activity: Activity) {
    val record = boundActivities.remove(activity) ?: return
    synchronized(record.session.activeActivities) {
      record.session.activeActivities.removeAll { it.get() == null || it.get() === activity }
    }
    publishSnapshots()
  }

  fun stopInstance(instanceId: String) {
    val session = activeSessions.remove(instanceId)
    if (session != null) {
      session.state = RuntimeSessionState.STOPPING
      val toFinish = synchronized(session.activeActivities) { session.activeActivities.mapNotNull { it.get() } }
      toFinish.forEach { act ->
        runCatching {
          if (!act.isFinishing) act.finish()
        }
      }
      pendingLaunches.entries.removeIf { it.value.session.instanceId == instanceId }
      session.state = RuntimeSessionState.STOPPED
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
    publishSnapshots()
  }

  private fun publishSnapshots() {
    _sessionSnapshots.value = activeSessions.values.map { it.snapshot() }.sortedByDescending { it.startedAtMillis }
  }
}
