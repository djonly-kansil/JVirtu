package com.example.core.runtime.hooks

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Message
import com.example.core.runtime.BaseVirtualStubActivity
import java.lang.reflect.Field

/**
 * Wraps ActivityThread's Instrumentation and Handler (mH) inside the isolated :vK process
 * to unwrap stubbed component Intents and supply slot-isolated ClassLoader / Context metadata.
 */
object VirtualActivityThreadHook {

    private const val MSG_LAUNCH_ACTIVITY = 100
    private const val MSG_EXECUTE_TRANSACTION = 159

    @Volatile
    private var activeProfile: VirtualRuntimeProfile? = null

    @Volatile
    private var originalInstrumentation: Instrumentation? = null

    @Volatile
    private var originalCallback: Handler.Callback? = null

    fun install(profile: VirtualRuntimeProfile): Pair<Boolean, Boolean> {
        activeProfile = profile
        val instOk = installInstrumentation()
        val handlerOk = installHandlerCallback()
        return instOk to handlerOk
    }

    fun clear() {
        activeProfile = null
        restoreOriginalHooks()
    }

    private fun installInstrumentation(): Boolean {
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getDeclaredMethod("currentActivityThread").apply {
                isAccessible = true
            }.invoke(null) ?: return false

            val mInstField = atClass.getDeclaredField("mInstrumentation").apply {
                isAccessible = true
            }
            val currentInst = mInstField.get(currentAt) as? Instrumentation
            if (currentInst is VirtualInstrumentation) {
                return true
            }
            if (currentInst != null && currentInst.javaClass.name.startsWith("org.robolectric.")) {
                return false
            }

            originalInstrumentation = currentInst
            val wrapped = VirtualInstrumentation(currentInst) { activeProfile }.also { target ->
                if (currentInst != null) {
                    copyInstrumentationFields(from = currentInst, to = target)
                }
            }
            mInstField.set(currentAt, wrapped)
            true
        }.getOrDefault(false)
    }

    private fun installHandlerCallback(): Boolean {
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getDeclaredMethod("currentActivityThread").apply {
                isAccessible = true
            }.invoke(null) ?: return false

            val mHField = atClass.getDeclaredField("mH").apply {
                isAccessible = true
            }
            val mH = mHField.get(currentAt) as? Handler ?: return false
            val mCallbackField = Handler::class.java.getDeclaredField("mCallback").apply {
                isAccessible = true
            }
            val existingCallback = mCallbackField.get(mH) as? Handler.Callback
            if (existingCallback is VirtualHCallback) {
                return true
            }

            originalCallback = existingCallback
            mCallbackField.set(mH, VirtualHCallback(existingCallback) { activeProfile })
            true
        }.getOrDefault(false)
    }

    private fun restoreOriginalHooks() {
        runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getDeclaredMethod("currentActivityThread").apply {
                isAccessible = true
            }.invoke(null) ?: return

            originalInstrumentation?.let { origInst ->
                val mInstField = atClass.getDeclaredField("mInstrumentation").apply {
                    isAccessible = true
                }
                if (mInstField.get(currentAt) is VirtualInstrumentation) {
                    mInstField.set(currentAt, origInst)
                }
            }

            val mHField = atClass.getDeclaredField("mH").apply {
                isAccessible = true
            }
            val mH = mHField.get(currentAt) as? Handler
            if (mH != null) {
                val mCallbackField = Handler::class.java.getDeclaredField("mCallback").apply {
                    isAccessible = true
                }
                if (mCallbackField.get(mH) is VirtualHCallback) {
                    mCallbackField.set(mH, originalCallback)
                }
            }
        }
    }

    private fun copyInstrumentationFields(from: Instrumentation, to: Instrumentation) {
        for (field in Instrumentation::class.java.declaredFields) {
            if (java.lang.reflect.Modifier.isStatic(field.modifiers)) continue
            runCatching {
                field.isAccessible = true
                field.set(to, field.get(from))
            }
        }
    }

    class VirtualInstrumentation(
        private val base: Instrumentation?,
        private val profileProvider: () -> VirtualRuntimeProfile?,
    ) : Instrumentation() {

        override fun finish(resultCode: Int, results: Bundle?) {
            if (base != null) {
                base.finish(resultCode, results)
            } else {
                super.finish(resultCode, results)
            }
        }

        override fun newActivity(cl: ClassLoader, className: String, intent: Intent): Activity {
            val profile = profileProvider()
            val targetIntent = VirtualComponentIntentRouter.unwrapTargetIntent(intent)
            val resolvedClassName = targetIntent?.component?.className ?: className
            val resolvedClassLoader = if (targetIntent != null && profile != null) {
                profile.isolatedClassLoader
            } else {
                cl
            }

            if (targetIntent != null) {
                intent.putExtra(VirtualComponentIntentRouter.EXTRA_TARGET_USER_ID, profile?.userId ?: 0)
            }

            return if (base != null) {
                base.newActivity(resolvedClassLoader, resolvedClassName, targetIntent ?: intent)
            } else {
                super.newActivity(resolvedClassLoader, resolvedClassName, targetIntent ?: intent)
            }
        }

        override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
            if (activity !is BaseVirtualStubActivity) {
                val profile = profileProvider()
                if (profile != null) {
                    applyVirtualDataDirIfPresent(activity, profile)
                }
            }
            if (base != null) {
                base.callActivityOnCreate(activity, icicle)
            } else {
                super.callActivityOnCreate(activity, icicle)
            }
        }

        private fun applyVirtualDataDirIfPresent(activity: Activity, profile: VirtualRuntimeProfile) {
            runCatching {
                profile.targetResources?.let { targetRes ->
                    findFieldRecursive(activity.javaClass, "mResources")?.apply {
                        isAccessible = true
                        set(activity, targetRes)
                    }
                    if (profile.targetThemeResId != 0) {
                        val theme = targetRes.newTheme().apply {
                            applyStyle(profile.targetThemeResId, true)
                        }
                        findFieldRecursive(activity.javaClass, "mTheme")?.apply {
                            isAccessible = true
                            set(activity, theme)
                        }
                    }
                }
                val baseCtx = activity.baseContext ?: return
                val pkgInfoField = findFieldRecursive(baseCtx.javaClass, "mPackageInfo") ?: return
                pkgInfoField.isAccessible = true
                val loadedApk = pkgInfoField.get(baseCtx) ?: return
                findFieldRecursive(loadedApk.javaClass, "mDataDir")?.apply {
                    isAccessible = true
                    set(loadedApk, profile.internalCePath)
                }
                profile.targetResources?.let { targetRes ->
                    findFieldRecursive(loadedApk.javaClass, "mResources")?.apply {
                        isAccessible = true
                        set(loadedApk, targetRes)
                    }
                }
            }
        }
    }

    class VirtualHCallback(
        private val original: Handler.Callback?,
        private val profileProvider: () -> VirtualRuntimeProfile?,
    ) : Handler.Callback {

        override fun handleMessage(msg: Message): Boolean {
            when (msg.what) {
                MSG_LAUNCH_ACTIVITY -> unwrapLaunchActivityRecord(msg.obj)
                MSG_EXECUTE_TRANSACTION -> unwrapClientTransaction(msg.obj)
            }
            return original?.handleMessage(msg) ?: false
        }

        private fun unwrapLaunchActivityRecord(record: Any?) {
            if (record == null) return
            val profile = profileProvider() ?: return
            runCatching {
                val intentField = findFieldRecursive(record.javaClass, "intent") ?: return
                intentField.isAccessible = true
                val stubIntent = intentField.get(record) as? Intent ?: return
                val targetIntent = VirtualComponentIntentRouter.unwrapTargetIntent(stubIntent) ?: return
                val targetClass = targetIntent.component?.className ?: return
                // Only swap if target class is loadable in the isolated ClassLoader
                runCatching { profile.isolatedClassLoader.loadClass(targetClass) }.getOrNull() ?: return
                intentField.set(record, targetIntent)
            }
        }

        private fun unwrapClientTransaction(transaction: Any?) {
            if (transaction == null) return
            val profile = profileProvider() ?: return
            runCatching {
                val getCallbacks = transaction.javaClass.getDeclaredMethod("getCallbacks").apply {
                    isAccessible = true
                }
                val callbacks = getCallbacks.invoke(transaction) as? List<*> ?: return
                for (item in callbacks) {
                    if (item == null) continue
                    if (item.javaClass.name.endsWith("LaunchActivityItem")) {
                        val intentField = findFieldRecursive(item.javaClass, "mIntent") ?: continue
                        intentField.isAccessible = true
                        val stubIntent = intentField.get(item) as? Intent ?: continue
                        val targetIntent = VirtualComponentIntentRouter.unwrapTargetIntent(stubIntent) ?: continue
                        val targetClass = targetIntent.component?.className ?: continue
                        runCatching { profile.isolatedClassLoader.loadClass(targetClass) }.getOrNull() ?: continue
                        intentField.set(item, targetIntent)
                    }
                }
            }
        }
    }

    private fun findFieldRecursive(startClass: Class<*>, name: String): Field? {
        var current: Class<*>? = startClass
        while (current != null && current != Any::class.java) {
            val found = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (found != null) return found
            current = current.superclass
        }
        return null
    }
}
