package com.example.runtime

import android.app.Activity
import android.app.AppComponentFactory
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.os.Build
import com.example.compat.PermissionBroker
import com.example.compat.VirtualPackageManagerFacade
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
  val stubClassName: String,
  val launchMode: Int,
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
  val selectedNativeAbi: String,
  val extractedNativeCount: Int,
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
  val activeTaskIds: MutableSet<Int> = Collections.synchronizedSet(mutableSetOf())
  private val probes = ConcurrentHashMap<String, AdapterProbeResult>()

  fun recordProbe(probe: AdapterProbeResult) {
    probes[probe.component] = probe
  }

  fun snapshot(taskStack: List<String> = emptyList()): SessionSnapshot {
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
      selectedNativeAbi = selectedNativeAbi,
      extractedNativeCount = extractedNativeCount,
      activeActivityCount = liveActivities,
      taskStack = taskStack,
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
  lateinit var permissionBroker: PermissionBroker
    private set
  lateinit var packageManagerFacade: VirtualPackageManagerFacade
    private set
  lateinit var performanceManager: PerformanceManager
    private set
  var gmsEngine: com.example.compat.VirtualGmsEngine? = null
    private set

  private val taskStackManager = TaskStackManager()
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
    permissions: PermissionBroker,
    pmFacade: VirtualPackageManagerFacade,
    perfManager: PerformanceManager,
    gms: com.example.compat.VirtualGmsEngine? = null,
  ) {
    appContext = context.applicationContext
    storageManager = storage
    registryRepository = registry
    permissionBroker = permissions
    packageManagerFacade = pmFacade
    performanceManager = perfManager
    gmsEngine = gms
    if (gms != null && pmFacade.gmsEngine == null) {
      pmFacade.gmsEngine = gms
    }
    CrashBoundary.installUncaughtObserver(
      storageManager = storage,
      registryRepository = registry,
      activeSessionProvider = { activeSessions.values.toList() },
    )
    publishSnapshots()
  }

  fun isInitialized(): Boolean = ::appContext.isInitialized

  fun activeSession(instanceId: String): GuestRuntimeSession? = activeSessions[instanceId]

  fun activeSessionCount(): Int = activeSessions.size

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

      // Enforce PerformanceMode active session limit before launching
      val evictIds =
        performanceManager.determineEvictionsForLaunch(
          targetInstanceId = instance.instanceId,
          activeSessions = activeSessions.values.toList(),
        )
      evictIds.forEach { evictId ->
        stopInstance(evictId)
        if (performanceManager.currentMode.trimIdleCachesOnStop) {
          storageManager.clearInstanceCache(evictId)
        }
        RuntimeLogStore.log(
          level = LogLevel.INFO,
          instanceId = evictId,
          component = "PerformanceManager",
          event = "IDLE_SESSION_EVICTED",
          detail = "Evicted by ${performanceManager.currentMode.name} policy before launching ${instance.instanceId}",
        )
      }

      CrashBoundary.clearCrashRecord(storageManager, instance.instanceId)
      val session = activeSessions[instance.instanceId] ?: createSession(pkg, instance)
      val launchMode = pkg.activityLaunchModes[targetActivity] ?: StubSlotSelector.LAUNCH_MODE_STANDARD
      val stubClass = StubSlotSelector.selectStubClass(launchMode, instance.slotIndex)
      val token = UUID.randomUUID().toString()
      val guestIntent = Intent().setClassName(pkg.packageName, targetActivity)
      pendingLaunches[token] =
        PendingLaunchRecord(
          launchToken = token,
          session = session,
          targetActivityClassName = targetActivity,
          stubClassName = stubClass.name,
          launchMode = launchMode,
          guestIntent = guestIntent,
        )

      val stubIntent =
        Intent(launcherContext, stubClass).apply {
          putExtra(EXTRA_LAUNCH_TOKEN, token)
          // Open cloned instance in a separate OS window/task distinct from JVirtu Host
          addFlags(
            Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
              Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
              Intent.FLAG_ACTIVITY_NEW_TASK
          )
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
        detail = "stub=${stubClass.simpleName} mode=$launchMode token=$token",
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
    val apkFile = File(pkg.baseApkPath)
    require(apkFile.exists()) { "Guest base.apk missing at ${pkg.baseApkPath}" }

    val nativeExtraction =
      NativeLibraryManager.prepareNativeLibraries(
        pkg = pkg,
        storageManager = storageManager,
        sessionId = sessionId,
        instanceId = instance.instanceId,
      )

    val (guestClassLoader, classLoaderProbe) =
      GuestClassLoaderFactory.create(
        hostContext = appContext,
        baseApkPath = apkFile.absolutePath,
        splitApkPaths = pkg.splitApkPaths,
        optimizedCodeCacheDir = storagePaths.codeCacheDir,
        nativeLibraryDir = nativeExtraction.extractedDir,
        splitNames = pkg.splitNames,
        splitDependencies = pkg.splitDependencies,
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
        selectedNativeAbi = nativeExtraction.selectedAbi ?: "mismatch",
        extractedNativeCount = nativeExtraction.extractedLibraries.size,
      )
    session.recordProbe(classLoaderProbe)
    session.recordProbe(resourceProbe)
    session.recordProbe(nativeExtraction.probeResult)
    session.recordProbe(
      AdapterProbeResult(
        component = "VirtualStorage",
        status = CompatibilityStatus.WORKING,
        detail = "slot=${instance.slotIndex}, files=${storagePaths.rootDir.name}, de=${storagePaths.deviceProtectedRootDir.name}, ext=${storagePaths.externalRootDir.name}",
      )
    )

    gmsEngine?.let { engine ->
      if (engine.isEnabled()) {
        engine.provisionSlot(instance.slotIndex, listOf(pkg.packageName))
        val st = engine.status()
        session.recordProbe(
          AdapterProbeResult(
            component = "VirtualGmsEngine",
            status = st.overallStatus,
            detail = "GMS=${st.gms.sourceMode}(v${st.gms.versionName ?: "?"}) GSF=${st.gsf.sourceMode} slot=${instance.slotIndex}",
          )
        )
      }
    }

    val guestAppContext = VirtualGuestContext(appContext, session, storageManager)

    // 1. Instantiate & attach Guest Application FIRST so session.guestApplication is valid
    //    when ContentProviders (e.g. androidx.startup.InitializationProvider) and Application.onCreate()
    //    call context.getApplicationContext().
    val createdApp =
      GuestApplicationFactory.instantiateAndAttach(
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

    // 2. Initialize declared ContentProviders with guestApplication already attached
    val providerProbe = VirtualProviderRouter.initializeProviders(session, guestAppContext)
    session.recordProbe(providerProbe)

    // 3. Invoke Guest Application.onCreate() after ContentProviders are attached
    GuestApplicationFactory.callOnCreate(
      created = createdApp,
      packageId = pkg.virtualPackageId,
      instanceId = instance.instanceId,
      sessionId = sessionId,
    )

    session.state = RuntimeSessionState.APPLICATION_READY

    activeSessions[instance.instanceId] = session
    publishSnapshots()
    return session
  }

  fun rewriteGuestIntentIfNeeded(
    session: GuestRuntimeSession,
    intent: Intent,
    callerContext: Context,
    requestCode: Int = -1,
  ): Intent {
    val targetClass = intent.component?.className ?: return intent
    val targetPkg = intent.component?.packageName
    val isGuestComponent =
      (targetPkg == null || targetPkg == session.packageRecord.packageName || targetPkg == appContext.packageName) &&
        session.packageRecord.declaredActivities.contains(targetClass)

    if (!isGuestComponent) {
      return intent
    }

    val launchMode =
      session.packageRecord.activityLaunchModes[targetClass] ?: StubSlotSelector.LAUNCH_MODE_STANDARD
    val stubClass = StubSlotSelector.selectStubClass(launchMode, session.instanceRecord.slotIndex)
    val token = UUID.randomUUID().toString()
    val guestIntentCopy =
      Intent(intent).apply { setClassName(session.packageRecord.packageName, targetClass) }
    pendingLaunches[token] =
      PendingLaunchRecord(
        launchToken = token,
        session = session,
        targetActivityClassName = targetClass,
        stubClassName = stubClass.name,
        launchMode = launchMode,
        guestIntent = guestIntentCopy,
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = targetClass,
      event = "INTENT_REWRITTEN_TO_STUB",
      detail = "stub=${stubClass.simpleName} mode=$launchMode reqCode=$requestCode",
    )

    return Intent(callerContext, stubClass).apply {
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
    runCatching {
      if (activity.taskId != -1) record.session.activeTaskIds.add(activity.taskId)
    }
    taskStackManager.push(
      TaskStackEntry(
        instanceId = record.session.instanceId,
        activityClassName = record.targetActivityClassName,
        stubClassName = record.stubClassName,
        launchMode = record.launchMode,
        launchToken = record.launchToken,
      )
    )
    record.session.recordProbe(
      AdapterProbeResult(
        component = "HostAppComponentFactory",
        status =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) CompatibilityStatus.WORKING
          else CompatibilityStatus.UNSUPPORTED,
        detail = "Instantiated ${activity.javaClass.simpleName} via ${record.stubClassName.substringAfterLast('.')}",
      )
    )
    publishSnapshots()
  }

  fun lookupBoundActivity(activity: Activity): PendingLaunchRecord? = boundActivities[activity]

  fun markActivityCreated(activity: Activity) {
    val record = boundActivities[activity] ?: return
    runCatching {
      if (activity.taskId != -1) record.session.activeTaskIds.add(activity.taskId)
    }
    record.session.state = RuntimeSessionState.ACTIVE
    publishSnapshots()
  }

  fun onActivityDestroyed(activity: Activity) {
    val record = boundActivities.remove(activity) ?: return
    taskStackManager.popByToken(record.session.instanceId, record.launchToken)
    synchronized(record.session.activeActivities) {
      record.session.activeActivities.removeAll { it.get() == null || it.get() === activity }
    }
    publishSnapshots()
  }

  fun stopInstance(instanceId: String) {
    VirtualServiceRouter.stopAllForInstance(instanceId)
    VirtualBroadcastRouter.clearForInstance(instanceId)
    VirtualProviderRouter.clearForInstance(instanceId)
    taskStackManager.clearInstance(instanceId)

    val session = activeSessions.remove(instanceId)
    if (session != null) {
      session.state = RuntimeSessionState.STOPPING
      val toFinish = synchronized(session.activeActivities) { session.activeActivities.mapNotNull { it.get() } }
      val taskIds = session.activeTaskIds.toSet()
      if (::appContext.isInitialized && taskIds.isNotEmpty()) {
        runCatching {
          val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
          am?.appTasks?.forEach { appTask ->
            val tId =
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) appTask.taskInfo.taskId
              else @Suppress("DEPRECATION") appTask.taskInfo.id
            if (tId in taskIds) {
              appTask.finishAndRemoveTask()
            }
          }
        }
      }
      toFinish.forEach { act ->
        runCatching {
          if (!act.isFinishing) act.finishAndRemoveTask()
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
        detail = "Closed ${toFinish.size} active Guest activities and ${taskIds.size} task window(s)",
      )
    }
    registryRepository.updateInstanceState(instanceId = instanceId, status = InstanceStatus.STOPPED)
    publishSnapshots()
  }

  private fun publishSnapshots() {
    _sessionSnapshots.value =
      activeSessions.values
        .map { session ->
          val stack = taskStackManager.snapshot(session.instanceId).map { it.activityClassName.substringAfterLast('.') }
          session.snapshot(taskStack = stack)
        }
        .sortedByDescending { it.startedAtMillis }
  }
}
