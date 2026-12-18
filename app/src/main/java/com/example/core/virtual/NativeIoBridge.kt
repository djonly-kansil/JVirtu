package com.example.core.virtual

import android.os.Build
import com.example.core.model.NativeEngineStatus
import com.example.core.model.PathTranslationResult
import com.example.core.model.RedirectRule

/**
 * JNI bridge to libjvirtu-native.so (Stage 2 PLT/GOT I/O syscall redirector).
 *
 * Gracefully degrades to Kotlin rule mirroring when running in environments without
 * compiled NDK binaries (such as JVM/Robolectric tests or NDK-less preview builds).
 */
object NativeIoBridge {

    val isLibraryLoaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("jvirtu-native")
            true
        }.getOrDefault(false)
    }

    private var cachedProtectedPrefixes: List<String> = emptyList()
    private var cachedRules: List<RedirectRule> = emptyList()
    private var cachedSlotId: Int = 0

    fun syncRules(
        slotId: Int,
        protectedPrefixes: List<String>,
        rules: List<RedirectRule>,
    ): NativeEngineStatus {
        cachedSlotId = slotId
        cachedProtectedPrefixes = protectedPrefixes
        cachedRules = rules

        if (isLibraryLoaded) {
            nativeConfigureRules(
                protectedPrefixes = protectedPrefixes.toTypedArray(),
                sourcePrefixes = rules.map { it.sourcePrefix }.toTypedArray(),
                targetPrefixes = rules.map { it.targetPrefix }.toTypedArray(),
            )
        }
        return currentStatus()
    }

    fun installHooks(): NativeEngineStatus {
        if (isLibraryLoaded) {
            nativeInstallIoHooks()
        }
        return currentStatus()
    }

    fun translatePath(inputPath: String): PathTranslationResult {
        val trimmed = inputPath.trim()
        val (_, matchedRule) = IoRedirectRuleEngine.translateKotlin(
            inputPath = trimmed,
            protectedPrefixes = cachedProtectedPrefixes,
            rules = cachedRules,
        )

        if (isLibraryLoaded) {
            val nativeTranslated = nativeTranslatePath(trimmed)
            return PathTranslationResult(
                inputPath = trimmed,
                translatedPath = nativeTranslated ?: trimmed,
                matchedRule = matchedRule,
                wasRedirected = nativeTranslated != null && nativeTranslated != trimmed,
                executedByNative = true,
            )
        }

        val (kotlinTranslated, rule) = IoRedirectRuleEngine.translateKotlin(
            inputPath = trimmed,
            protectedPrefixes = cachedProtectedPrefixes,
            rules = cachedRules,
        )
        return PathTranslationResult(
            inputPath = trimmed,
            translatedPath = kotlinTranslated,
            matchedRule = rule,
            wasRedirected = rule != null && kotlinTranslated != trimmed,
            executedByNative = false,
        )
    }

    fun currentStatus(): NativeEngineStatus {
        if (!isLibraryLoaded) {
            return NativeEngineStatus(
                libraryLoaded = false,
                nativeVersion = "C++17 NDK (siap di CI)",
                nativeAbi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a",
                hooksInstalled = false,
                hookedSymbolsCount = 0,
                registeredRuleCount = cachedRules.size,
                activeSlotId = cachedSlotId,
            )
        }

        val stats = nativeGetHookStats()
        return NativeEngineStatus(
            libraryLoaded = true,
            nativeVersion = nativeGetVersion(),
            nativeAbi = nativeGetAbi(),
            hooksInstalled = stats.getOrNull(0) == 1,
            hookedSymbolsCount = stats.getOrNull(1) ?: 0,
            registeredRuleCount = stats.getOrNull(2) ?: cachedRules.size,
            activeSlotId = cachedSlotId,
        )
    }

    fun exemptHiddenApisViaNative(): Boolean {
        if (!isLibraryLoaded) return false
        return runCatching { nativeExemptHiddenApis() }.getOrDefault(false)
    }

    private external fun nativeGetVersion(): String
    private external fun nativeGetAbi(): String
    private external fun nativeConfigureRules(
        protectedPrefixes: Array<String>,
        sourcePrefixes: Array<String>,
        targetPrefixes: Array<String>,
    ): Int
    private external fun nativeInstallIoHooks(): Int
    private external fun nativeTranslatePath(inputPath: String): String?
    private external fun nativeGetHookStats(): IntArray
    private external fun nativeExemptHiddenApis(): Boolean
}
