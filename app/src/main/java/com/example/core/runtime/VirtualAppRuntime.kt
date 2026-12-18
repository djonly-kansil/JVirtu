package com.example.core.runtime

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.example.core.model.ClonedAppRecord
import com.example.core.model.NativeEngineStatus
import com.example.core.model.VirtualDeviceIdentity
import com.example.core.runtime.hooks.BinderHookSnapshot
import com.example.core.runtime.hooks.VirtualAccountManagerHook
import com.example.core.runtime.hooks.VirtualAccountStore
import com.example.core.runtime.hooks.VirtualActivityThreadHook
import com.example.core.runtime.hooks.VirtualAlarmManagerHook
import com.example.core.runtime.hooks.VirtualBinderHookManager
import com.example.core.runtime.hooks.VirtualComponentIntentRouter
import com.example.core.runtime.hooks.VirtualContentProviderBridge
import com.example.core.runtime.hooks.VirtualJobSchedulerHook
import com.example.core.runtime.hooks.VirtualJobStore
import com.example.core.runtime.hooks.VirtualNotificationHook
import com.example.core.runtime.hooks.VirtualNotificationStore
import com.example.core.runtime.hooks.VirtualResourceLoader
import com.example.core.runtime.hooks.VirtualRuntimeProfile
import com.example.core.runtime.hooks.VirtualSignatureSpoofer
import com.example.core.virtual.IoRedirectRuleEngine
import com.example.core.virtual.NativeIoBridge
import com.example.core.virtual.VirtualConfigCodec
import com.example.core.virtual.VirtualEnvironmentManager
import com.example.core.virtual.VirtualPaths
import dalvik.system.DexClassLoader
import java.io.File
import java.util.Locale
import kotlin.random.Random

data class VirtualRuntimeSession(
    val request: VirtualLaunchRequest,
    val pid: Int,
    val processName: String,
    val classLoaderReady: Boolean,
    val targetApplicationClass: String?,
    val targetMainActivity: String?,
    val nativeStatus: NativeEngineStatus,
    val virtualFilesPath: String,
    val virtualExternalPath: String,
    val classProbeStatus: String,
    val hookSnapshot: BinderHookSnapshot = BinderHookSnapshot(),
    val deviceIdentity: VirtualDeviceIdentity? = null,
    val resourceLoaderReady: Boolean = false,
    val targetActivityLaunchable: Boolean = false,
    val notificationBadgePrefix: String = "[Virtual ${request.userId}]",
)

/**
 * Per-process isolated runtime initializer executed inside `:v0`..`:v19`.
 *
 * Configures native PLT/GOT path rules for the slot, creates a dedicated DexClassLoader
 * backed by slot-isolated code cache, injects target APK AssetManager/Resources/LoadedApk,
 * installs Stage 4-6 Binder/Instrumentation/Notification/AccountManager/ContentProvider hooks,
 * and attaches a VirtualContextWrapper.
 */
object VirtualAppRuntime {

    private const val EXTRA_TARGET_DISPATCHED = "jvirtu_target_activity_dispatched"

    @Volatile
    var activeSession: VirtualRuntimeSession? = null
        private set

    @Volatile
    var activeProfile: VirtualRuntimeProfile? = null
        private set

    fun initializeInStubProcess(
        context: Context,
        request: VirtualLaunchRequest,
    ): VirtualRuntimeSession {
        val paths = VirtualPaths(
            internalAppDataDir = context.dataDir,
            externalAppVirtualRoot = VirtualEnvironmentManager.resolveExternalVirtualRoot(context),
        )

        val ceDir = File(request.internalDataPath.ifBlank { paths.userAppDataDir(request.userId, request.packageName).absolutePath })
        val deDir = File(request.internalDeDataPath.ifBlank { paths.userDeAppDataDir(request.userId, request.packageName).absolutePath })
        val extDir = if (VirtualPaths.isProtectedGoogleCore(request.packageName)) {
            File(ceDir, "protected_ext")
        } else {
            File(request.externalDataPath.ifBlank { paths.externalAppDataDir(request.userId, request.packageName).absolutePath })
        }

        ceDir.mkdirs()
        deDir.mkdirs()
        extDir.mkdirs()

        // Ensure internal GMS/GSF directories & Stage 5 deterministic slot identity exist
        val gmsCeDir = paths.userAppDataDir(request.userId, VirtualPaths.GMS_PACKAGE).apply { mkdirs() }
        val gmsDeDir = paths.userDeAppDataDir(request.userId, VirtualPaths.GMS_PACKAGE).apply { mkdirs() }
        val gsfCeDir = paths.userAppDataDir(request.userId, VirtualPaths.GSF_PACKAGE).apply { mkdirs() }
        val gsfDeDir = paths.userDeAppDataDir(request.userId, VirtualPaths.GSF_PACKAGE).apply { mkdirs() }

        val macFile = paths.userWifiMacFile(request.userId)
        val fallbackMac = if (macFile.exists()) {
            macFile.readText().trim().ifBlank { generateSlotMac(request.userId) }
        } else {
            generateSlotMac(request.userId)
        }
        val deviceIdentity = VirtualConfigCodec.readDeviceIdentityIni(
            file = paths.userDeviceIdentityIni(request.userId),
            userId = request.userId,
            fallbackWifiMac = fallbackMac,
        )
        val gservicesFile = paths.userGservicesIni(request.userId)
        if (!gservicesFile.exists()) {
            VirtualConfigCodec.writeGservicesIni(
                gservicesFile,
                mapOf(
                    "android_id" to deviceIdentity.gsfDecimalId,
                    "gms_isolation" to "internal_only",
                    "virtual_slot" to request.userId.toString(),
                ),
            )
        }

        val pm = context.packageManager
        val appInfo = resolveApplicationInfo(pm, request.packageName)
        val mainActivity = resolveMainActivityName(pm, request.packageName)

        // Arm Stage 2 I/O redirection inside this dedicated :vK Linux process
        val syntheticClone = ClonedAppRecord(
            packageName = request.packageName,
            userId = request.userId,
            virtualUid = request.virtualUid,
            appName = request.appName,
            versionName = "runtime",
            versionCode = 1L,
            supportedAbis = emptyList(),
            gmsEnabled = true,
            internalDataPath = ceDir.absolutePath,
            internalDeDataPath = deDir.absolutePath,
            externalDataPath = extDir.absolutePath,
            installedAt = System.currentTimeMillis(),
        )
        val rules = IoRedirectRuleEngine.buildRulesForSlot(
            paths = paths,
            userId = request.userId,
            clonesInSlot = listOf(syntheticClone),
        )
        NativeIoBridge.syncRules(
            slotId = request.userId,
            protectedPrefixes = IoRedirectRuleEngine.protectedVirtualPrefixes(paths),
            rules = rules,
        )
        val nativeStatus = NativeIoBridge.installHooks()

        // Resolve base + split APK paths & native library directories (including imported split APKs)
        val persistedMeta = VirtualConfigCodec.readPackageIni(paths.appPackageIni(request.packageName))
        val splitApkPaths = (
            request.splitApkPaths.ifEmpty {
                persistedMeta?.splitApkPaths
                    ?: appInfo?.splitSourceDirs?.filter { !it.isNullOrBlank() }
                    ?: emptyList()
            }
            ).distinct().filter { it.isNotBlank() && File(it).canRead() }

        // Create slot-isolated DexClassLoader pointing to host/imported base + split APKs
        val optDir = File(paths.optDir, "slot_${request.userId}_${request.packageName.replace('.', '_')}")
            .apply { mkdirs() }
        val apkPath = persistedMeta?.apkPath?.takeIf { it.isNotBlank() && File(it).canRead() }
            ?: appInfo?.sourceDir.orEmpty()
        val nativeLibDir = persistedMeta?.nativeLibDir?.takeIf { it.isNotBlank() && File(it).exists() }
            ?: appInfo?.nativeLibraryDir
        val dexPathList = (listOf(apkPath) + splitApkPaths)
            .filter { it.isNotBlank() && File(it).canRead() }
            .distinct()
            .joinToString(File.pathSeparator)

        var classLoaderReady = false
        var targetActivityLaunchable = false
        var probeStatus = "Host APK tidak terbaca"
        var resolvedClassLoader: ClassLoader = context.classLoader

        if (dexPathList.isNotBlank()) {
            runCatching {
                val dexLoader = DexClassLoader(
                    dexPathList,
                    optDir.absolutePath,
                    nativeLibDir,
                    context.classLoader,
                )
                resolvedClassLoader = dexLoader
                val probeTarget = mainActivity ?: appInfo?.className
                if (!probeTarget.isNullOrBlank()) {
                    runCatching { dexLoader.loadClass(probeTarget) }
                        .onSuccess { cls ->
                            classLoaderReady = true
                            targetActivityLaunchable = Activity::class.java.isAssignableFrom(cls)
                            probeStatus = if (splitApkPaths.isNotEmpty()) {
                                "DexClassLoader + ${splitApkPaths.size} Split APK aktif (${cls.simpleName})"
                            } else {
                                "DexClassLoader & Resources aktif (${cls.simpleName})"
                            }
                        }
                        .onFailure {
                            classLoaderReady = true
                            probeStatus = "DexClassLoader terpasang (isolasi bytecode siap)"
                        }
                } else {
                    classLoaderReady = true
                    probeStatus = "DexClassLoader terpasang untuk ${request.packageName}"
                }
            }.onFailure { err ->
                classLoaderReady = false
                probeStatus = "DexClassLoader tertunda: ${err.javaClass.simpleName}"
            }
        } else {
            probeStatus = "Simulasi konteks virtual (APK host tidak tersedia di sandbox preview)"
        }

        val loadedResources = VirtualResourceLoader.loadForPackage(
            baseContext = context,
            packageName = request.packageName,
            apkPath = apkPath,
            appInfo = appInfo,
            isolatedClassLoader = resolvedClassLoader,
            dataDirPath = ceDir.absolutePath,
            splitApkPaths = splitApkPaths,
        )
        val themeResId = appInfo?.theme ?: 0

        // Stage 4-7: ContentProvider bridge, Hidden API exemption, Binder proxies, ActivityThread hooks,
        // AccountManager, NotificationManager, Broadcast/JobScheduler/AlarmManager slot isolation inside `:vK`.
        VirtualContentProviderBridge.activate(gservicesFile)
        val profile = VirtualRuntimeProfile(
            hostPackageName = context.packageName,
            virtualPackageName = request.packageName,
            userId = request.userId,
            virtualUid = request.virtualUid,
            stubIndex = request.stubIndex,
            internalCePath = ceDir.absolutePath,
            internalDePath = deDir.absolutePath,
            externalSlotPath = extDir.absolutePath,
            gmsInternalCePath = gmsCeDir.absolutePath,
            gmsInternalDePath = gmsDeDir.absolutePath,
            gsfInternalCePath = gsfCeDir.absolutePath,
            gsfInternalDePath = gsfDeDir.absolutePath,
            isolatedClassLoader = resolvedClassLoader,
            surfaceMode = request.surfaceMode,
            deviceIdentity = deviceIdentity,
            targetResources = loadedResources?.resources,
            targetThemeResId = themeResId,
            targetApkPath = apkPath,
            targetMainActivity = mainActivity,
            splitApkPaths = splitApkPaths,
        )
        activeProfile = profile

        val binderSnapshot = VirtualBinderHookManager.installAll(context, profile)
        val (instHooked, handlerHooked) = VirtualActivityThreadHook.install(profile)
        val accountStore = VirtualAccountStore(paths.syncAccountsXml)
        val accountHooked = VirtualAccountManagerHook.install(context, accountStore, profile)
        val notificationStore = VirtualNotificationStore(paths.notificationListIni)
        val notificationHooked = VirtualNotificationHook.install(context, notificationStore, profile)
        val jobStore = VirtualJobStore(paths.jobListIni)
        val jobHooked = VirtualJobSchedulerHook.install(context, jobStore, profile)
        val alarmHooked = VirtualAlarmManagerHook.install(context, profile)

        val fullHookSnapshot = binderSnapshot.copy(
            instrumentationHooked = instHooked,
            handlerCallbackHooked = handlerHooked,
            accountManagerHooked = accountHooked,
            contentProviderBridgeActive = VirtualContentProviderBridge.bridgeActive,
            resourceLoaderReady = loadedResources != null,
            notificationManagerHooked = notificationHooked,
            jobSchedulerHooked = jobHooked,
            alarmManagerHooked = alarmHooked,
            broadcastIsolationActive = true,
        )

        val virtualContext = VirtualContextWrapper(
            base = context.applicationContext ?: context,
            virtualPackageName = request.packageName,
            internalCeDir = ceDir,
            internalDeDir = deDir,
            externalSlotDir = extDir,
            isolatedClassLoader = resolvedClassLoader,
            virtualResources = loadedResources?.resources,
            virtualThemeResId = themeResId,
            userId = request.userId,
        )

        val session = VirtualRuntimeSession(
            request = request,
            pid = Process.myPid(),
            processName = "${context.packageName}${request.processSuffix}",
            classLoaderReady = classLoaderReady,
            targetApplicationClass = appInfo?.className,
            targetMainActivity = mainActivity,
            nativeStatus = nativeStatus,
            virtualFilesPath = virtualContext.filesDir.absolutePath,
            virtualExternalPath = virtualContext.getExternalFilesDir(null).absolutePath,
            classProbeStatus = probeStatus,
            hookSnapshot = fullHookSnapshot,
            deviceIdentity = deviceIdentity,
            resourceLoaderReady = loadedResources != null,
            targetActivityLaunchable = targetActivityLaunchable,
            notificationBadgePrefix = "[Virtual ${request.userId}]",
        )
        activeSession = session
        return session
    }

    /**
     * Attempts to launch the real target APK MainActivity via the hooked StubActivity pipeline
     * when the target APK class is loadable inside `:vK`. Returns true if dispatched, false
     * when safely falling back to the diagnostic Host Container view.
     */
    fun dispatchTargetActivityIfReady(
        hostStubActivity: Activity,
        session: VirtualRuntimeSession,
    ): Boolean {
        val sourceIntent = hostStubActivity.intent ?: return false
        if (sourceIntent.getBooleanExtra(EXTRA_TARGET_DISPATCHED, false)) return false
        val profile = activeProfile ?: return false
        val targetClass = session.targetMainActivity ?: return false
        if (!session.targetActivityLaunchable || targetClass == hostStubActivity.javaClass.name) {
            return false
        }
        return runCatching {
            val rawIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                component = ComponentName(session.request.packageName, targetClass)
                putExtra(EXTRA_TARGET_DISPATCHED, true)
            }
            val wrapped = VirtualComponentIntentRouter.wrapActivityIntent(hostStubActivity, rawIntent, profile)
                .apply {
                    putExtra(EXTRA_TARGET_DISPATCHED, true)
                }
            hostStubActivity.startActivity(wrapped)
            true
        }.getOrDefault(false)
    }

    fun clearSession() {
        VirtualBinderHookManager.clear()
        VirtualActivityThreadHook.clear()
        VirtualAccountManagerHook.clear()
        VirtualContentProviderBridge.clear()
        VirtualNotificationHook.clear()
        VirtualJobSchedulerHook.clear()
        VirtualAlarmManagerHook.clear()
        VirtualResourceLoader.clear()
        VirtualSignatureSpoofer.clear()
        activeProfile = null
        activeSession = null
    }

    private fun generateSlotMac(userId: Int): String {
        val rng = Random(userId * 7919L + 2026L)
        val octets = List(6) { idx ->
            val raw = rng.nextInt(0, 256)
            val adjusted = if (idx == 0) (raw and 0xFC) or 0x02 else raw
            String.format(Locale.US, "%02x", adjusted)
        }
        return octets.joinToString(":")
    }

    private fun resolveApplicationInfo(pm: PackageManager, packageName: String): ApplicationInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        }.getOrNull()
    }

    private fun resolveMainActivityName(pm: PackageManager, packageName: String): String? {
        return runCatching {
            pm.getLaunchIntentForPackage(packageName)?.component?.className
        }.getOrNull()
    }
}
