package com.example.core.runtime.hooks

import android.os.Build
import com.example.core.virtual.NativeIoBridge
import java.lang.reflect.Method

data class HiddenApiExemptionResult(
    val javaMetaReflectionOk: Boolean,
    val nativeJniHelperOk: Boolean,
) {
    val anySucceeded: Boolean get() = javaMetaReflectionOk || nativeJniHelperOk
}

/**
 * Dual-layer Android 10-15 Hidden API exemption helper.
 *
 * Layer 1: Java meta-reflection invoking VMRuntime.setHiddenApiExemptions(["L"]).
 * Layer 2: C++ JNI invocation via libjvirtu-native.so when running on device NDK build.
 */
object HiddenApiExemptor {

    @Volatile
    private var cachedResult: HiddenApiExemptionResult? = null

    fun ensureExemptions(): HiddenApiExemptionResult {
        cachedResult?.let { return it }

        val javaOk = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            true
        } else {
            exemptViaJavaMetaReflection()
        }

        val nativeOk = NativeIoBridge.exemptHiddenApisViaNative()

        return HiddenApiExemptionResult(
            javaMetaReflectionOk = javaOk,
            nativeJniHelperOk = nativeOk,
        ).also { result ->
            if (result.anySucceeded) {
                cachedResult = result
            }
        }
    }

    internal fun resetForTest() {
        cachedResult = null
    }

    private fun exemptViaJavaMetaReflection(): Boolean {
        return runCatching {
            val forNameMethod = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                "getDeclaredMethod",
                String::class.java,
                arrayOf<Class<*>>().javaClass,
            )

            val vmRuntimeClass = forNameMethod.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val getRuntimeMethod = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "getRuntime",
                emptyArray<Class<*>>(),
            ) as Method
            val setHiddenApiExemptions = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "setHiddenApiExemptions",
                arrayOf(arrayOf<String>().javaClass),
            ) as Method

            val runtime = getRuntimeMethod.invoke(null)
            setHiddenApiExemptions.invoke(runtime, arrayOf("L"))
            true
        }.getOrDefault(false)
    }
}
