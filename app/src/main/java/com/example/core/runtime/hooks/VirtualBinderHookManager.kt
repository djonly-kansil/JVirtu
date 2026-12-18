package com.example.core.runtime.hooks

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Build
import android.os.Process
import com.example.core.virtual.VirtualPaths
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Installs dynamic Proxy wrappers for IPackageManager, IActivityManager, and IActivityTaskManager
 * inside the isolated :vK stub process so cloned apps receive slot-isolated metadata and route
 * component Intents through JVirtu's stub pool without OS manifest conflicts.
 */
object VirtualBinderHookManager {

    @Volatile
    var activeProfile: VirtualRuntimeProfile? = null

    fun installAll(
        context: Context,
        profile: VirtualRuntimeProfile,
    ): BinderHookSnapshot {
        activeProfile = profile
        VirtualSignatureSpoofer.preloadHostSignatures(
            context,
            listOf(profile.virtualPackageName, VirtualPaths.GMS_PACKAGE, VirtualPaths.GSF_PACKAGE),
        )
        val hiddenApi = HiddenApiExemptor.ensureExemptions()
        val pmHooked = hookPackageManager(context)
        val amHooked = hookActivityManager(context)
        val atmHooked = hookActivityTaskManager(context)

        return BinderHookSnapshot(
            hiddenApiJavaExempted = hiddenApi.javaMetaReflectionOk,
            hiddenApiNativeExempted = hiddenApi.nativeJniHelperOk,
            packageManagerHooked = pmHooked,
            activityManagerHooked = amHooked,
            activityTaskManagerHooked = atmHooked,
            contentProviderBridgeActive = VirtualContentProviderBridge.bridgeActive,
            signatureSpooferReady = VirtualSignatureSpoofer.getCachedSignatures(profile.virtualPackageName) != null,
            broadcastIsolationActive = amHooked,
        )
    }

    fun clear() {
        activeProfile = null
    }

    fun hookPackageManager(context: Context): Boolean {
        return runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val currentAtMethod = activityThreadClass.getDeclaredMethod("currentActivityThread")
            currentAtMethod.isAccessible = true
            val activityThread = currentAtMethod.invoke(null)

            val sPmField = activityThreadClass.getDeclaredField("sPackageManager")
            sPmField.isAccessible = true
            val originalPm = sPmField.get(activityThread) ?: return false

            val iPmClass = Class.forName("android.content.pm.IPackageManager")
            val proxy = if (isOurProxy(originalPm)) {
                originalPm
            } else {
                createPackageManagerProxy(originalPm, arrayOf(iPmClass), context).also {
                    sPmField.set(activityThread, it)
                }
            }

            // Also update the ApplicationPackageManager mPM reference held by Context
            runCatching {
                val pm = context.packageManager
                val mPmField = findFieldRecursive(pm.javaClass, "mPM")
                mPmField?.let { field ->
                    field.isAccessible = true
                    val currentMpm = field.get(pm)
                    if (currentMpm != null && !isOurProxy(currentMpm)) {
                        field.set(pm, proxy)
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    fun hookActivityManager(context: Context): Boolean {
        return runCatching {
            val singletonField = runCatching {
                ActivityManager::class.java.getDeclaredField("IActivityManagerSingleton")
            }.getOrNull() ?: runCatching {
                Class.forName("android.app.ActivityManagerNative").getDeclaredField("gDefault")
            }.getOrNull() ?: return false

            singletonField.isAccessible = true
            val singleton = singletonField.get(null) ?: return false

            val singletonClass = Class.forName("android.util.Singleton")
            val getMethod = singletonClass.getDeclaredMethod("get")
            getMethod.isAccessible = true
            val originalAm = getMethod.invoke(singleton) ?: return false

            if (isOurProxy(originalAm)) return true

            val iAmClass = Class.forName("android.app.IActivityManager")
            val proxy = createActivityManagerProxy(originalAm, arrayOf(iAmClass), context)
            val mInstanceField = singletonClass.getDeclaredField("mInstance")
            mInstanceField.isAccessible = true
            mInstanceField.set(singleton, proxy)
            true
        }.getOrDefault(false)
    }

    fun hookActivityTaskManager(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return runCatching {
            val atmClass = Class.forName("android.app.ActivityTaskManager")
            val singletonField = atmClass.getDeclaredField("IActivityTaskManagerSingleton")
            singletonField.isAccessible = true
            val singleton = singletonField.get(null) ?: return false

            val singletonClass = Class.forName("android.util.Singleton")
            val getMethod = singletonClass.getDeclaredMethod("get")
            getMethod.isAccessible = true
            val originalAtm = getMethod.invoke(singleton) ?: return false

            if (isOurProxy(originalAtm)) return true

            val iAtmClass = Class.forName("android.app.IActivityTaskManager")
            val proxy = createActivityTaskManagerProxy(originalAtm, arrayOf(iAtmClass), context)
            val mInstanceField = singletonClass.getDeclaredField("mInstance")
            mInstanceField.isAccessible = true
            mInstanceField.set(singleton, proxy)
            true
        }.getOrDefault(false)
    }

    internal fun createPackageManagerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            PackageManagerHandler(original),
        )
    }

    internal fun createActivityManagerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            ActivityManagerHandler(original, context.applicationContext ?: context),
        )
    }

    internal fun createActivityTaskManagerProxy(
        original: Any,
        interfaces: Array<Class<*>>,
        context: Context,
    ): Any {
        return Proxy.newProxyInstance(
            context.classLoader ?: original.javaClass.classLoader,
            interfaces,
            ActivityTaskManagerHandler(original, context.applicationContext ?: context),
        )
    }

    internal fun rewriteApplicationInfo(info: ApplicationInfo?, profile: VirtualRuntimeProfile) {
        if (info == null) return
        when (info.packageName) {
            profile.virtualPackageName -> {
                info.dataDir = profile.internalCePath
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    info.deviceProtectedDataDir = profile.internalDePath
                }
                info.uid = profile.virtualUid
                info.processName = "${profile.hostPackageName}${profile.processSuffix}"
            }
            VirtualPaths.GMS_PACKAGE -> {
                info.dataDir = profile.gmsInternalCePath
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    info.deviceProtectedDataDir = profile.gmsInternalDePath
                }
            }
            VirtualPaths.GSF_PACKAGE -> {
                info.dataDir = profile.gsfInternalCePath
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    info.deviceProtectedDataDir = profile.gsfInternalDePath
                }
            }
        }
    }

    private fun isOurProxy(instance: Any): Boolean {
        if (!Proxy.isProxyClass(instance.javaClass)) return false
        val handler = Proxy.getInvocationHandler(instance)
        return handler is BaseBinderHandler
    }

    private fun findFieldRecursive(startClass: Class<*>, fieldName: String): Field? {
        var current: Class<*>? = startClass
        while (current != null && current != Any::class.java) {
            val found = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
            if (found != null) return found
            current = current.superclass
        }
        return null
    }

    private abstract class BaseBinderHandler(protected val original: Any) : InvocationHandler {
        protected fun invokeOriginal(method: Method, args: Array<Any?>?): Any? {
            return try {
                if (args == null) {
                    method.invoke(original)
                } else {
                    method.invoke(original, *args)
                }
            } catch (ite: InvocationTargetException) {
                throw ite.targetException ?: ite
            }
        }
    }

    private class PackageManagerHandler(original: Any) : BaseBinderHandler(original) {
        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = activeProfile ?: return invokeOriginal(method, args)
            val mutableArgs = args?.copyOf()

            when (method.name) {
                "getApplicationInfo", "getPackageInfo" -> {
                    normalizeUserIdArg(mutableArgs)
                    val result = invokeOriginal(method, mutableArgs)
                    if (result is ApplicationInfo) {
                        rewriteApplicationInfo(result, profile)
                    } else if (result is PackageInfo) {
                        rewriteApplicationInfo(result.applicationInfo, profile)
                        VirtualSignatureSpoofer.applySpoofedSignatures(result, result.packageName)
                    }
                    return result
                }
                "checkSignatures" -> {
                    val pkg1 = mutableArgs?.getOrNull(0) as? String
                    val pkg2 = mutableArgs?.getOrNull(1) as? String
                    if (pkg1 != null && pkg2 != null) {
                        VirtualSignatureSpoofer.compareSignatures(pkg1, pkg2)?.let { return it }
                    }
                }
                "checkPermission", "checkUidPermission" -> {
                    rewriteCallerPackageArgs(mutableArgs, profile)
                    normalizeUserIdArg(mutableArgs)
                }
                "getPackageUid" -> {
                    normalizeUserIdArg(mutableArgs)
                    val targetPkg = mutableArgs?.firstOrNull() as? String
                    if (targetPkg == profile.virtualPackageName) {
                        return profile.virtualUid
                    }
                }
                "getPackagesForUid" -> {
                    val uidArg = mutableArgs?.firstOrNull() as? Int
                    if (uidArg == profile.virtualUid || uidArg == Process.myUid()) {
                        return arrayOf(profile.virtualPackageName)
                    }
                }
            }

            return invokeOriginal(method, mutableArgs)
        }

        private fun normalizeUserIdArg(args: Array<Any?>?) {
            if (args == null || args.isEmpty()) return
            val lastIdx = args.lastIndex
            if (args[lastIdx] is Int && (args[lastIdx] as Int) != 0 && args.size >= 3) {
                args[lastIdx] = 0
            }
        }
    }

    private class ActivityManagerHandler(
        original: Any,
        private val context: Context,
    ) : BaseBinderHandler(original) {
        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = activeProfile ?: return invokeOriginal(method, args)
            val mutableArgs = args?.copyOf()

            when {
                method.name == "startActivity" || method.name.startsWith("startActivity") -> {
                    rewriteCallerPackageArgs(mutableArgs, profile)
                    rewriteIntentArgs(mutableArgs) { intent ->
                        VirtualComponentIntentRouter.wrapActivityIntent(context, intent, profile)
                    }
                }
                method.name == "startService" ||
                    method.name == "bindService" ||
                    method.name == "bindServiceInstance" ||
                    method.name == "bindIsolatedService" ||
                    method.name == "stopService" -> {
                    rewriteCallerPackageArgs(mutableArgs, profile)
                    rewriteIntentArgs(mutableArgs) { intent ->
                        VirtualComponentIntentRouter.wrapServiceIntent(context, intent, profile)
                    }
                }
                method.name.startsWith("broadcastIntent") -> {
                    rewriteCallerPackageArgs(mutableArgs, profile)
                    normalizeSlotUserIdArgs(mutableArgs, profile.userId)
                    VirtualBroadcastRouter.sealIntentArgs(mutableArgs, profile)
                }
                method.name.startsWith("registerReceiver") -> {
                    rewriteCallerPackageArgs(mutableArgs, profile)
                    normalizeSlotUserIdArgs(mutableArgs, profile.userId)
                }
                method.name == "getContentProvider" || method.name == "getContentProviderExternal" -> {
                    rewriteCallerPackageArgs(mutableArgs, profile)
                    normalizeSlotUserIdArgs(mutableArgs, profile.userId)
                    val targetAuthority = mutableArgs
                        ?.filterIsInstance<String>()
                        ?.firstOrNull { VirtualContentProviderBridge.shouldInterceptAuthority(it) }
                    val holder = invokeOriginal(method, mutableArgs)
                    if (targetAuthority != null) {
                        return VirtualContentProviderBridge.wrapContentProviderHolder(
                            holder = holder,
                            authority = targetAuthority,
                            context = context,
                            profile = profile,
                        )
                    }
                    return holder
                }
                method.name == "getRunningAppProcesses" -> {
                    val res = invokeOriginal(method, mutableArgs)
                    @Suppress("UNCHECKED_CAST")
                    val list = res as? List<ActivityManager.RunningAppProcessInfo>
                    list?.forEach { procInfo ->
                        if (procInfo.pid == Process.myPid() ||
                            procInfo.processName?.endsWith(profile.processSuffix) == true
                        ) {
                            procInfo.processName = profile.virtualPackageName
                            procInfo.pkgList = arrayOf(profile.virtualPackageName)
                        }
                    }
                    return res
                }
            }

            return invokeOriginal(method, mutableArgs)
        }

        private fun normalizeSlotUserIdArgs(args: Array<Any?>?, slotUserId: Int) {
            if (args == null || slotUserId == 0) return
            for (i in args.indices) {
                if (args[i] == slotUserId) {
                    args[i] = 0
                }
            }
        }
    }

    private class ActivityTaskManagerHandler(
        original: Any,
        private val context: Context,
    ) : BaseBinderHandler(original) {
        override fun invoke(proxy: Any, method: Method, args: Array<Any?>?): Any? {
            val profile = activeProfile ?: return invokeOriginal(method, args)
            val mutableArgs = args?.copyOf()

            if (method.name.startsWith("startActivity")) {
                rewriteCallerPackageArgs(mutableArgs, profile)
                rewriteIntentArgs(mutableArgs) { intent ->
                    VirtualComponentIntentRouter.wrapActivityIntent(context, intent, profile)
                }
            }

            return invokeOriginal(method, mutableArgs)
        }
    }

    private fun rewriteCallerPackageArgs(args: Array<Any?>?, profile: VirtualRuntimeProfile) {
        if (args == null) return
        for (i in args.indices) {
            if (args[i] == profile.virtualPackageName) {
                args[i] = profile.hostPackageName
            }
        }
    }

    private inline fun rewriteIntentArgs(args: Array<Any?>?, mapper: (Intent) -> Intent) {
        if (args == null) return
        for (i in args.indices) {
            val item = args[i]
            if (item is Intent) {
                args[i] = mapper(item)
            }
        }
    }
}
