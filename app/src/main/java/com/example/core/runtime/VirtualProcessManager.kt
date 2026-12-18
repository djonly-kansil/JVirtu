package com.example.core.runtime

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.core.model.ClonedAppRecord
import com.example.core.model.DeviceCapacityReport
import com.example.core.model.ProcessLifecycleState
import com.example.core.model.VirtualProcessRecord
import com.example.core.model.VirtualSurfaceMode
import com.example.core.virtual.VirtualPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File

object VirtualProcessIpc {
    const val ACTION_PROCESS_STATE_CHANGED = "com.jvirtu.virtual.action.PROCESS_STATE_CHANGED"
    const val ACTION_FORCE_STOP_SLOT = "com.jvirtu.virtual.action.FORCE_STOP_SLOT"

    const val EXTRA_SLOT_KEY = "slot_key"
    const val EXTRA_USER_ID = "user_id"
    const val EXTRA_PACKAGE_NAME = "package_name"
    const val EXTRA_APP_NAME = "app_name"
    const val EXTRA_STUB_INDEX = "stub_index"
    const val EXTRA_PID = "pid"
    const val EXTRA_VIRTUAL_UID = "virtual_uid"
    const val EXTRA_STATE = "state"
    const val EXTRA_CLASS_LOADER_READY = "class_loader_ready"
    const val EXTRA_TARGET_MAIN_ACTIVITY = "target_main_activity"
    const val EXTRA_NATIVE_HOOKS_COUNT = "native_hooks_count"
    const val EXTRA_HOOKS_INSTALLED = "hooks_installed"
    const val EXTRA_MESSAGE = "message"

    fun broadcastProcessState(
        context: Context,
        request: VirtualLaunchRequest,
        pid: Int,
        state: ProcessLifecycleState,
        classLoaderReady: Boolean = false,
        targetMainActivity: String? = null,
        nativeHooksCount: Int = 0,
        hooksInstalled: Boolean = false,
        message: String = "",
    ) {
        val intent = Intent(ACTION_PROCESS_STATE_CHANGED).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_SLOT_KEY, request.slotKey)
            putExtra(EXTRA_USER_ID, request.userId)
            putExtra(EXTRA_PACKAGE_NAME, request.packageName)
            putExtra(EXTRA_APP_NAME, request.appName)
            putExtra(EXTRA_STUB_INDEX, request.stubIndex)
            putExtra(EXTRA_PID, pid)
            putExtra(EXTRA_VIRTUAL_UID, request.virtualUid)
            putExtra(EXTRA_STATE, state.name)
            putExtra(EXTRA_CLASS_LOADER_READY, classLoaderReady)
            putExtra(EXTRA_TARGET_MAIN_ACTIVITY, targetMainActivity)
            putExtra(EXTRA_NATIVE_HOOKS_COUNT, nativeHooksCount)
            putExtra(EXTRA_HOOKS_INSTALLED, hooksInstalled)
            putExtra(EXTRA_MESSAGE, message)
        }
        context.sendBroadcast(intent)
    }
}

/**
 * Coordinates unlimited logical virtual slots over Android's OS stub process pool (:v0..:v19),
 * performs LRU stub reclamation when concurrent active processes exceed the pool size,
 * and handles Launch / PID reconciliation / Force Stop lifecycle transitions.
 */
class VirtualProcessManager(
    private val context: Context,
    private val paths: VirtualPaths,
) {
    private val _processes = MutableStateFlow<Map<String, VirtualProcessRecord>>(emptyMap())
    val processes: StateFlow<Map<String, VirtualProcessRecord>> = _processes.asStateFlow()

    private val lock = Any()
    private var receiverRegistered = false

    private val ipcReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != VirtualProcessIpc.ACTION_PROCESS_STATE_CHANGED) return
            val slotKey = intent.getStringExtra(VirtualProcessIpc.EXTRA_SLOT_KEY) ?: return
            val stateName = intent.getStringExtra(VirtualProcessIpc.EXTRA_STATE) ?: return
            val state = runCatching { ProcessLifecycleState.valueOf(stateName) }
                .getOrDefault(ProcessLifecycleState.RUNNING)
            val stubIndex = intent.getIntExtra(VirtualProcessIpc.EXTRA_STUB_INDEX, 0)
            val pid = intent.getIntExtra(VirtualProcessIpc.EXTRA_PID, 0)
            val userId = intent.getIntExtra(VirtualProcessIpc.EXTRA_USER_ID, 0)
            val packageName = intent.getStringExtra(VirtualProcessIpc.EXTRA_PACKAGE_NAME).orEmpty()
            val appName = intent.getStringExtra(VirtualProcessIpc.EXTRA_APP_NAME).orEmpty()
            val virtualUid = intent.getIntExtra(VirtualProcessIpc.EXTRA_VIRTUAL_UID, 10001)
            val classLoaderReady = intent.getBooleanExtra(VirtualProcessIpc.EXTRA_CLASS_LOADER_READY, false)
            val targetMain = intent.getStringExtra(VirtualProcessIpc.EXTRA_TARGET_MAIN_ACTIVITY)
            val hookCount = intent.getIntExtra(VirtualProcessIpc.EXTRA_NATIVE_HOOKS_COUNT, 0)
            val hooksInstalled = intent.getBooleanExtra(VirtualProcessIpc.EXTRA_HOOKS_INSTALLED, false)
            val message = intent.getStringExtra(VirtualProcessIpc.EXTRA_MESSAGE).orEmpty()

            synchronized(lock) {
                _processes.update { current ->
                    val existing = current[slotKey]
                    val nextMap = current.toMutableMap()
                    if (state == ProcessLifecycleState.STOPPED) {
                        nextMap.remove(slotKey)
                    } else {
                        nextMap[slotKey] = VirtualProcessRecord(
                            slotKey = slotKey,
                            userId = userId,
                            packageName = packageName.ifBlank { existing?.packageName.orEmpty() },
                            appName = appName.ifBlank { existing?.appName.orEmpty() },
                            stubIndex = stubIndex,
                            processSuffix = ":v$stubIndex",
                            pid = if (pid > 0) pid else (existing?.pid ?: 0),
                            virtualUid = virtualUid,
                            state = state,
                            classLoaderReady = classLoaderReady,
                            targetMainActivity = targetMain ?: existing?.targetMainActivity,
                            nativeHooksCount = hookCount,
                            hooksInstalled = hooksInstalled,
                            surfaceMode = existing?.surfaceMode ?: VirtualSurfaceMode.HOST_CONTAINER,
                            startedAt = existing?.startedAt ?: System.currentTimeMillis(),
                            lastMessage = message,
                        )
                    }
                    nextMap
                }
            }
        }
    }

    fun registerIpc() {
        if (receiverRegistered) return
        val filter = IntentFilter(VirtualProcessIpc.ACTION_PROCESS_STATE_CHANGED)
        ContextCompat.registerReceiver(
            context,
            ipcReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        receiverRegistered = true
    }

    fun unregisterIpc() {
        if (!receiverRegistered) return
        runCatching { context.unregisterReceiver(ipcReceiver) }
        receiverRegistered = false
    }

    /**
     * Pure deterministic slot allocation algorithm so arbitrary numbers of logical slots
     * can run on top of Android's manifest-declared stub process pool.
     */
    fun allocateStubIndex(slotKey: String): Int = synchronized(lock) {
        val current = _processes.value
        current[slotKey]?.let { existing ->
            if (existing.state != ProcessLifecycleState.STOPPED) {
                return existing.stubIndex
            }
        }

        val usedIndices = current.values
            .filter { it.state != ProcessLifecycleState.STOPPED }
            .map { it.stubIndex }
            .toSet()

        val freeIndex = (0 until STUB_POOL_SIZE).firstOrNull { it !in usedIndices }
        if (freeIndex != null) {
            return freeIndex
        }

        // Pool saturated (>20 concurrent live processes): reclaim least-recently-started slot
        val lru = current.values
            .filter { it.state != ProcessLifecycleState.STOPPED }
            .minByOrNull { it.startedAt }

        return if (lru != null) {
            forceStopInternalLocked(lru.slotKey, lru.stubIndex)
            lru.stubIndex
        } else {
            0
        }
    }

    fun launchClone(
        clone: ClonedAppRecord,
        surface: VirtualLaunchSurface = HostContainerLaunchSurface,
    ): VirtualProcessRecord {
        val slotKey = "${clone.userId}:${clone.packageName}"
        val stubIndex = allocateStubIndex(slotKey)
        val request = VirtualLaunchRequest(
            userId = clone.userId,
            packageName = clone.packageName,
            appName = clone.appName,
            virtualUid = clone.virtualUid,
            stubIndex = stubIndex,
            internalDataPath = clone.internalDataPath,
            internalDeDataPath = clone.internalDeDataPath,
            externalDataPath = clone.externalDataPath,
            surfaceMode = surface.mode,
            splitApkPaths = clone.splitApkPaths,
        )

        val startingRecord = VirtualProcessRecord(
            slotKey = slotKey,
            userId = clone.userId,
            packageName = clone.packageName,
            appName = clone.appName,
            stubIndex = stubIndex,
            processSuffix = ":v$stubIndex",
            pid = 0,
            virtualUid = clone.virtualUid,
            state = ProcessLifecycleState.STARTING,
            classLoaderReady = false,
            targetMainActivity = null,
            nativeHooksCount = 0,
            hooksInstalled = false,
            surfaceMode = surface.mode,
            startedAt = System.currentTimeMillis(),
            lastMessage = "Memulai proses terisolasi :v$stubIndex…",
        )

        synchronized(lock) {
            _processes.update { it + (slotKey to startingRecord) }
        }

        val serviceClass = StubProcessRegistry.serviceClass(stubIndex)
        val serviceIntent = request.writeToIntent(Intent(context, serviceClass)).apply {
            action = BaseVirtualStubService.ACTION_PREPARE_SLOT
        }
        runCatching { context.startService(serviceIntent) }

        val activityClass = StubProcessRegistry.activityClass(stubIndex)
        val launchIntent = surface.createLaunchIntent(context, activityClass, request)
        if (context !is android.app.Activity) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launchOptions = surface.createLaunchOptions(context)
        runCatching {
            if (launchOptions != null) {
                context.startActivity(launchIntent, launchOptions)
            } else {
                context.startActivity(launchIntent)
            }
        }

        return startingRecord
    }

    fun pinCloneShortcut(
        clone: ClonedAppRecord,
        surface: VirtualLaunchSurface = HostContainerLaunchSurface,
    ): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            return false
        }
        val slotKey = "${clone.userId}:${clone.packageName}"
        val stubIndex = allocateStubIndex(slotKey)
        val request = VirtualLaunchRequest(
            userId = clone.userId,
            packageName = clone.packageName,
            appName = clone.appName,
            virtualUid = clone.virtualUid,
            stubIndex = stubIndex,
            internalDataPath = clone.internalDataPath,
            internalDeDataPath = clone.internalDeDataPath,
            externalDataPath = clone.externalDataPath,
            surfaceMode = surface.mode,
            splitApkPaths = clone.splitApkPaths,
        )
        val activityClass = StubProcessRegistry.activityClass(stubIndex)
        val shortcutIntent = surface.createLaunchIntent(context, activityClass, request).apply {
            action = Intent.ACTION_MAIN
        }
        val iconCompat = buildShortcutIcon(clone.packageName)
        val shortcutInfo = ShortcutInfoCompat.Builder(context, "jvirtu_u${clone.userId}_${clone.packageName}")
            .setShortLabel("${clone.appName} (V${clone.userId})")
            .setLongLabel("${clone.appName} • Virtual ${clone.userId}")
            .setIcon(iconCompat)
            .setIntent(shortcutIntent)
            .build()
        return runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcutInfo, null)
        }.getOrDefault(false)
    }

    fun forceStopClone(userId: Int, packageName: String): Boolean {
        val slotKey = "$userId:$packageName"
        synchronized(lock) {
            com.example.core.runtime.hooks.VirtualNotificationHook.cancelSlotNotifications(
                context = context,
                notificationListFile = paths.notificationListIni,
                userId = userId,
                packageName = packageName,
            )
            com.example.core.runtime.hooks.VirtualJobSchedulerHook.cancelSlotJobs(
                context = context,
                jobListFile = paths.jobListIni,
                userId = userId,
                packageName = packageName,
            )
            val record = _processes.value[slotKey] ?: return false
            forceStopInternalLocked(slotKey, record.stubIndex)
            return true
        }
    }

    fun forceStopSpace(userId: Int): Int {
        synchronized(lock) {
            com.example.core.runtime.hooks.VirtualNotificationHook.cancelSlotNotifications(
                context = context,
                notificationListFile = paths.notificationListIni,
                userId = userId,
            )
            com.example.core.runtime.hooks.VirtualJobSchedulerHook.cancelSlotJobs(
                context = context,
                jobListFile = paths.jobListIni,
                userId = userId,
            )
            val slotProcs = _processes.value.values.filter { it.userId == userId }
            slotProcs.forEach { rec ->
                forceStopInternalLocked(rec.slotKey, rec.stubIndex)
            }
            return slotProcs.size
        }
    }

    fun forceStopAll(): Int {
        synchronized(lock) {
            val active = _processes.value.values.toList()
            active.forEach { rec ->
                com.example.core.runtime.hooks.VirtualNotificationHook.cancelSlotNotifications(
                    context = context,
                    notificationListFile = paths.notificationListIni,
                    userId = rec.userId,
                    packageName = rec.packageName,
                )
                com.example.core.runtime.hooks.VirtualJobSchedulerHook.cancelSlotJobs(
                    context = context,
                    jobListFile = paths.jobListIni,
                    userId = rec.userId,
                    packageName = rec.packageName,
                )
                forceStopInternalLocked(rec.slotKey, rec.stubIndex)
            }
            return active.size
        }
    }

    private fun buildShortcutIcon(packageName: String): IconCompat {
        val drawable: Drawable? = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return IconCompat.createWithBitmap(drawable.bitmap)
        }
        if (drawable != null) {
            val w = drawable.intrinsicWidth.coerceIn(64, 192)
            val h = drawable.intrinsicHeight.coerceIn(64, 192)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            return IconCompat.createWithBitmap(bmp)
        }
        return IconCompat.createWithResource(context, com.example.R.mipmap.ic_launcher)
    }

    fun reconcileWithRunningProcesses(): Map<String, VirtualProcessRecord> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val runningBySuffix = am?.runningAppProcesses
            ?.associateBy(
                keySelector = { info ->
                    val name = info.processName.orEmpty()
                    val colonIdx = name.indexOf(':')
                    if (colonIdx >= 0) name.substring(colonIdx) else ""
                },
                valueTransform = { it.pid },
            ) ?: emptyMap()

        synchronized(lock) {
            _processes.update { current ->
                val updated = mutableMapOf<String, VirtualProcessRecord>()
                current.forEach { (key, record) ->
                    val livePid = runningBySuffix[record.processSuffix]
                    if (livePid != null && livePid > 0) {
                        updated[key] = record.copy(
                            pid = livePid,
                            state = ProcessLifecycleState.RUNNING,
                        )
                    } else if (record.state == ProcessLifecycleState.STARTING &&
                        System.currentTimeMillis() - record.startedAt < 4000L
                    ) {
                        updated[key] = record
                    }
                }
                updated
            }
            return _processes.value
        }
    }

    fun queryDeviceCapacity(logicalSpacesCount: Int, logicalClonesCount: Int): DeviceCapacityReport {
        val memInfo = ActivityManager.MemoryInfo()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        runCatching { am?.getMemoryInfo(memInfo) }

        val freeInternal = queryAvailableBytes(paths.virtualRoot)
        val freeExternal = queryAvailableBytes(paths.externalRoot)

        return DeviceCapacityReport(
            availableRamBytes = memInfo.availMem.coerceAtLeast(0L),
            totalRamBytes = memInfo.totalMem.coerceAtLeast(0L),
            lowMemory = memInfo.lowMemory,
            freeInternalBytes = freeInternal,
            freeExternalBytes = freeExternal,
            activeProcessCount = _processes.value.values.count { it.state != ProcessLifecycleState.STOPPED },
            stubPoolCapacity = STUB_POOL_SIZE,
            logicalSpacesCount = logicalSpacesCount,
            logicalClonesCount = logicalClonesCount,
            unboundedLogicalSlots = true,
        )
    }

    private fun forceStopInternalLocked(slotKey: String, stubIndex: Int) {
        val serviceClass = StubProcessRegistry.serviceClass(stubIndex)
        runCatching { context.stopService(Intent(context, serviceClass)) }

        val stopIntent = Intent(VirtualProcessIpc.ACTION_FORCE_STOP_SLOT).apply {
            setPackage(context.packageName)
            putExtra(VirtualProcessIpc.EXTRA_SLOT_KEY, slotKey)
            putExtra(VirtualProcessIpc.EXTRA_STUB_INDEX, stubIndex)
        }
        runCatching { context.sendBroadcast(stopIntent) }

        _processes.update { current -> current - slotKey }
    }

    private fun queryAvailableBytes(dir: File): Long {
        val target = if (dir.exists()) dir else (dir.parentFile ?: return 0L)
        return runCatching {
            val stat = StatFs(target.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    companion object {
        const val STUB_POOL_SIZE = 20
    }
}
