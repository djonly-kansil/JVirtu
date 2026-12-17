package com.example.runtime

import android.app.ActivityManager
import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import com.example.core.model.InstanceRuntimeState
import com.example.core.model.PerformanceMode
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.JVirtuDatabase
import com.example.data.db.RuntimeLogEntity
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.data.prefs.HostSettingsRepository
import com.example.storage.VirtualStorageManager
import dalvik.system.DexClassLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ActiveRuntimeSession(
  val sessionId: String,
  val instanceId: String,
  val virtualPackageId: String,
  val packageName: String,
  val displayName: String,
  val slot: RuntimeProcessSlot,
  val startedAtMillis: Long,
  var lastActiveAtMillis: Long,
  val guestClassLoader: DexClassLoader,
  val guestContext: GuestContextWrapper,
  val guestApplication: Application,
  val guestResources: LoadedGuestResources,
  val nativeReport: NativeResolutionReport,
  val serviceManager: VirtualServiceManager,
  val broadcastDispatcher: VirtualBroadcastDispatcher,
  val contentProvider: CompositeGuestContentProvider,
  var lastAttachTelemetry: ActivityAttachTelemetry? = null,
)

data class RuntimeSessionSnapshot(
  val sessionId: String,
  val instanceId: String,
  val packageName: String,
  val displayName: String,
  val slot: RuntimeProcessSlot,
  val startedAtMillis: Long,
  val uptimeMillis: Long,
  val resourceLoadMethod: String,
  val selectedAbi: String?,
  val extractedNativeLibs: List<String>,
  val attachedFields: List<String>,
  val blockedFields: List<String>,
  val estimatedProcessPssKb: Int,
)

class VirtualRuntimeManager private constructor(private val appContext: Context) {
  private val db = JVirtuDatabase.getInstance(appContext)
  private val storage = VirtualStorageManager(appContext)
  private val settingsRepo = HostSettingsRepository(appContext)
  private val abiResolver = AbiNativeResolver(storage)
  private val resourceLoader = GuestResourceLoader(appContext)
  private val intentRouter = VirtualIntentRouter()
  private val permissionBroker = PermissionBroker(appContext, db.permissionPolicyDao())
  private val lifecycleAdapter = ActivityLifecycleAdapter()
  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val sessions = ConcurrentHashMap<String, ActiveRuntimeSession>()
  private val _activeSnapshots = MutableStateFlow<List<RuntimeSessionSnapshot>>(emptyList())
  val activeSnapshots: StateFlow<List<RuntimeSessionSnapshot>> = _activeSnapshots.asStateFlow()

  private val _lastObservedTelemetry = MutableStateFlow<ActivityAttachTelemetry?>(null)
  val lastObservedTelemetry: StateFlow<ActivityAttachTelemetry?> = _lastObservedTelemetry.asStateFlow()

  suspend fun launchInstance(
    launcherContext: Context,
    instanceId: String,
    targetActivityClass: String? = null,
  ): Result<ActiveRuntimeSession> {
    return runCatching {
      val inst = db.virtualInstanceDao().getById(instanceId)
        ?: throw IllegalStateException("Instance $instanceId not found.")
      val pkg = db.virtualPackageDao().getById(inst.virtualPackageId)
        ?: throw IllegalStateException("Virtual package ${inst.virtualPackageId} not found.")

      val settings = settingsRepo.settingsFlow.first()
      enforceResourceGuardrails(settings.performanceMode, settings.maxActiveInstancesCap, instanceId)

      val slot = RuntimeProcessSlot.entries.firstOrNull { it.slotId == inst.preferredProcessSlot }
        ?: RuntimeProcessSlot.GUEST_0

      val activityClass = targetActivityClass
        ?: pkg.launchableActivity
        ?: parseJsonList(pkg.activitiesJson).firstOrNull()
        ?: throw IllegalStateException("No launchable Activity found in ${pkg.packageName}.")

      val stubIntent = Intent(launcherContext, intentRouter.stubClassForSlot(slot)).apply {
        putExtra(VirtualIntentRouter.EXTRA_INSTANCE_ID, instanceId)
        putExtra(VirtualIntentRouter.EXTRA_VIRTUAL_PKG_ID, pkg.virtualPackageId)
        putExtra(VirtualIntentRouter.EXTRA_GUEST_PACKAGE, pkg.packageName)
        putExtra(VirtualIntentRouter.EXTRA_GUEST_COMPONENT, activityClass)
        putExtra(VirtualIntentRouter.EXTRA_PROCESS_SLOT, slot.slotId)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }

      val session = getOrCreateSession(instanceId, slot)
      db.virtualInstanceDao().markLaunched(
        instanceId,
        InstanceRuntimeState.RUNNING.name,
        System.currentTimeMillis(),
      )
      launcherContext.startActivity(stubIntent)
      session
    }
  }

  suspend fun getOrCreateSession(
    instanceId: String,
    slotOverride: RuntimeProcessSlot? = null,
  ): ActiveRuntimeSession {
    sessions[instanceId]?.let { existing ->
      existing.lastActiveAtMillis = System.currentTimeMillis()
      refreshSnapshots()
      return existing
    }

    val inst = db.virtualInstanceDao().getById(instanceId)
      ?: throw IllegalStateException("Instance $instanceId not found.")
    val pkg = db.virtualPackageDao().getById(inst.virtualPackageId)
      ?: throw IllegalStateException("Virtual package ${inst.virtualPackageId} not found.")
    val slot = slotOverride
      ?: RuntimeProcessSlot.entries.firstOrNull { it.slotId == inst.preferredProcessSlot }
      ?: RuntimeProcessSlot.GUEST_0

    val sessionId = "sess_${UUID.randomUUID().toString().take(8)}"
    val layout = storage.getInstanceLayout(instanceId)
    val apkPaths = listOf(pkg.baseApkPath) + parseJsonList(pkg.splitApkPathsJson)
    val apkFiles = apkPaths.map { File(it) }.filter { it.exists() }
    require(apkFiles.isNotEmpty()) { "Missing Guest APK files for ${pkg.packageName}" }

    // Ensure APK files remain read-only for DexClassLoader safety
    apkFiles.forEach { it.setWritable(false, false) }

    val nativeReport = abiResolver.prepareNativeLibraries(pkg.virtualPackageId, apkFiles)
    val optDir = storage.resolveSafeChild(storage.getGuestDir(pkg.virtualPackageId), "odex")
      .apply { mkdirs() }

    // Use system boot ClassLoader as parent so Host AndroidX/Compose classes never collide with Guest
    val bootParent = ClassLoader.getSystemClassLoader().parent ?: appContext.classLoader.parent
    val dexPaths = apkFiles.joinToString(File.pathSeparator) { it.absolutePath }
    val guestClassLoader = DexClassLoader(
      dexPaths,
      optDir.absolutePath,
      nativeReport.nativeLibraryDir.absolutePath,
      bootParent,
    )

    val guestAppInfo = ApplicationInfo().apply {
      packageName = pkg.packageName
      name = pkg.label
      className = pkg.applicationClassName
      sourceDir = pkg.baseApkPath
      publicSourceDir = pkg.baseApkPath
      splitSourceDirs = apkFiles.drop(1).map { it.absolutePath }.toTypedArray().ifEmpty { null }
      splitPublicSourceDirs = splitSourceDirs
      dataDir = layout.dataDir.absolutePath
      nativeLibraryDir = nativeReport.nativeLibraryDir.absolutePath
      minSdkVersion = pkg.minSdk
      targetSdkVersion = pkg.targetSdk
      uid = android.os.Process.myUid()
      flags = ApplicationInfo.FLAG_HAS_CODE
    }

    val loadedRes = resourceLoader.loadGuestResources(guestAppInfo, apkFiles)
    val vpm = VirtualPackageManager(
      hostPackageManager = appContext.packageManager,
      guestPackageEntity = pkg,
      guestApplicationInfo = guestAppInfo,
      guestResources = loadedRes.resources,
      permissionBroker = permissionBroker,
      instanceId = instanceId,
    )

    val logFn: (String, String, String) -> Unit = { component, event, msg ->
      recordLog(
        virtualPackageId = pkg.virtualPackageId,
        instanceId = instanceId,
        sessionId = sessionId,
        componentClass = component,
        lifecycleEvent = event,
        level = if (event.contains("ERROR")) "ERROR" else "INFO",
        message = msg,
      )
    }

    val serviceManager = VirtualServiceManager(appContext, logFn)
    val broadcastDispatcher = VirtualBroadcastDispatcher(guestClassLoader, pkg, logFn)
    val compositeProvider = CompositeGuestContentProvider(appContext.contentResolver, logFn)
    val wrappedResolver = ContentResolver.wrap(compositeProvider)

    val guestContext = GuestContextWrapper(
      hostBaseContext = appContext,
      instanceId = instanceId,
      slot = slot,
      guestPackage = pkg,
      guestAppInfo = guestAppInfo,
      guestResources = loadedRes.resources,
      guestTheme = loadedRes.theme,
      guestClassLoader = guestClassLoader,
      storage = storage,
      layout = layout,
      virtualPackageManager = vpm,
      intentRouter = intentRouter,
      serviceManager = serviceManager,
      broadcastDispatcher = broadcastDispatcher,
      guestContentResolver = wrappedResolver,
      logEvent = logFn,
    )

    val guestApp = lifecycleAdapter.instantiateAndAttachGuestApplication(
      classLoader = guestClassLoader,
      appClassName = pkg.applicationClassName,
      guestContext = guestContext,
    )
    compositeProvider.registerGuestProviders(guestContext, guestClassLoader, pkg)

    val now = System.currentTimeMillis()
    val session = ActiveRuntimeSession(
      sessionId = sessionId,
      instanceId = instanceId,
      virtualPackageId = pkg.virtualPackageId,
      packageName = pkg.packageName,
      displayName = inst.displayName,
      slot = slot,
      startedAtMillis = now,
      lastActiveAtMillis = now,
      guestClassLoader = guestClassLoader,
      guestContext = guestContext,
      guestApplication = guestApp,
      guestResources = loadedRes,
      nativeReport = nativeReport,
      serviceManager = serviceManager,
      broadcastDispatcher = broadcastDispatcher,
      contentProvider = compositeProvider,
    )

    sessions[instanceId] = session
    logFn(
      pkg.applicationClassName ?: "android.app.Application",
      "Session.Boot",
      "Session ready slot=${slot.slotId} res=${loadedRes.methodUsed} abi=${nativeReport.selectedAbi ?: "none"}",
    )
    refreshSnapshots()
    return session
  }

  fun getSession(instanceId: String): ActiveRuntimeSession? = sessions[instanceId]

  fun updateAttachTelemetry(instanceId: String, telemetry: ActivityAttachTelemetry) {
    sessions[instanceId]?.lastAttachTelemetry = telemetry
    _lastObservedTelemetry.value = telemetry
    refreshSnapshots()
  }

  suspend fun stopInstance(instanceId: String) {
    val removed = sessions.remove(instanceId)
    if (removed != null) {
      removed.serviceManager.stopAllForInstance(instanceId)
      removed.broadcastDispatcher.clearAll()
      recordLog(
        virtualPackageId = removed.virtualPackageId,
        instanceId = instanceId,
        sessionId = removed.sessionId,
        componentClass = removed.packageName,
        lifecycleEvent = "Session.Stop",
        level = "INFO",
        message = "Stopped active runtime session cleanly.",
      )
    }
    val sizeBytes = storage.calculateInstanceSizeBytes(instanceId)
    db.virtualInstanceDao().updateStorageBytes(instanceId, sizeBytes)
    db.virtualInstanceDao().updateRuntimeState(instanceId, InstanceRuntimeState.STOPPED.name, null)
    refreshSnapshots()
  }

  suspend fun trimIdleSessions(mode: PerformanceMode) {
    val cutoff = System.currentTimeMillis() - (mode.idleTrimMinutes * 60_000L)
    val idleIds = sessions.values
      .filter { it.lastActiveAtMillis < cutoff }
      .map { it.instanceId }
    for (id in idleIds) {
      stopInstance(id)
    }
  }

  suspend fun reportInstanceCrash(
    instanceId: String,
    componentClass: String,
    throwable: Throwable,
  ) {
    val session = sessions.remove(instanceId)
    session?.serviceManager?.stopAllForInstance(instanceId)
    session?.broadcastDispatcher?.clearAll()

    val sw = StringWriter()
    throwable.printStackTrace(PrintWriter(sw))
    val summary = "${throwable.javaClass.simpleName}: ${throwable.message ?: "(no message)"}"

    db.virtualInstanceDao().updateRuntimeState(
      instanceId,
      InstanceRuntimeState.CRASHED.name,
      summary,
    )
    recordLog(
      virtualPackageId = session?.virtualPackageId ?: "unknown",
      instanceId = instanceId,
      sessionId = session?.sessionId ?: "none",
      componentClass = componentClass,
      lifecycleEvent = "Runtime.CRASH",
      level = "ERROR",
      message = summary,
      stackTrace = sw.toString().take(4000),
    )
    refreshSnapshots()
  }

  fun recordLog(
    virtualPackageId: String,
    instanceId: String,
    sessionId: String,
    componentClass: String,
    lifecycleEvent: String,
    level: String,
    message: String,
    stackTrace: String? = null,
  ) {
    ioScope.launch {
      db.runtimeLogDao().insert(
        RuntimeLogEntity(
          timestampMillis = System.currentTimeMillis(),
          virtualPackageId = virtualPackageId,
          instanceId = instanceId,
          sessionId = sessionId,
          componentClass = componentClass,
          lifecycleEvent = lifecycleEvent,
          level = level,
          message = message,
          stackTrace = stackTrace,
        ),
      )
    }
  }

  private suspend fun enforceResourceGuardrails(
    mode: PerformanceMode,
    userMaxCap: Int,
    launchingInstanceId: String,
  ) {
    val am = appContext.getSystemService(ActivityManager::class.java)
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)

    val effectiveLimit = when {
      memInfo.lowMemory -> 1
      mode == PerformanceMode.BATTERY_SAVING -> 1
      else -> userMaxCap.coerceAtLeast(mode.maxActiveInstancesFloor).coerceAtMost(4)
    }

    val otherActive = sessions.values
      .filter { it.instanceId != launchingInstanceId }
      .sortedBy { it.lastActiveAtMillis }

    val toStopCount = (otherActive.size + 1) - effectiveLimit
    if (toStopCount > 0) {
      otherActive.take(toStopCount).forEach { oldest ->
        stopInstance(oldest.instanceId)
      }
    }
  }

  fun refreshSnapshots() {
    val now = System.currentTimeMillis()
    val am = appContext.getSystemService(ActivityManager::class.java)
    val pssKb = runCatching {
      am?.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))
        ?.firstOrNull()?.totalPss ?: 0
    }.getOrDefault(0)

    _activeSnapshots.value = sessions.values.map { s ->
      RuntimeSessionSnapshot(
        sessionId = s.sessionId,
        instanceId = s.instanceId,
        packageName = s.packageName,
        displayName = s.displayName,
        slot = s.slot,
        startedAtMillis = s.startedAtMillis,
        uptimeMillis = (now - s.startedAtMillis).coerceAtLeast(0L),
        resourceLoadMethod = s.guestResources.methodUsed,
        selectedAbi = s.nativeReport.selectedAbi,
        extractedNativeLibs = s.nativeReport.extractedLibraries,
        attachedFields = s.lastAttachTelemetry?.attachedFields.orEmpty(),
        blockedFields = s.lastAttachTelemetry?.blockedOrMissingFields.orEmpty(),
        estimatedProcessPssKb = pssKb,
      )
    }
  }

  private fun parseJsonList(json: String): List<String> = runCatching {
    val arr = JSONArray(json)
    List(arr.length()) { arr.getString(it) }
  }.getOrDefault(emptyList())

  companion object {
    @Volatile private var instance: VirtualRuntimeManager? = null

    fun getInstance(context: Context): VirtualRuntimeManager =
      instance ?: synchronized(this) {
        instance ?: VirtualRuntimeManager(context.applicationContext).also { instance = it }
      }
  }
}
