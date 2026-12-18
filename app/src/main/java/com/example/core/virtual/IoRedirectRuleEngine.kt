package com.example.core.virtual

import com.example.core.model.ClonedAppRecord
import com.example.core.model.RedirectCategory
import com.example.core.model.RedirectRule

/**
 * Deterministic longest-prefix I/O redirection rule builder and Kotlin mirror engine.
 *
 * Enforces the JVirtu isolation invariant:
 * - GMS and GSF paths map strictly into internal virtual/data/user/<slot>/ and user_de/<slot>/.
 * - Cloned app external Android/data paths map strictly into per-slot isolated external storage.
 */
object IoRedirectRuleEngine {

    fun protectedVirtualPrefixes(paths: VirtualPaths): List<String> = listOf(
        normalizePrefix(paths.virtualRoot.absolutePath),
        "/data/data/com.jvirtu.virtual/virtual",
        "/data/user/0/com.jvirtu.virtual/virtual",
        normalizePrefix(paths.externalRoot.absolutePath),
    ).distinct()

    fun buildRulesForSlot(
        paths: VirtualPaths,
        userId: Int,
        clonesInSlot: List<ClonedAppRecord>,
    ): List<RedirectRule> {
        val rules = mutableListOf<RedirectRule>()

        // 1. Google GMS & GSF: strictly internal CE & DE isolation only (never external)
        listOf(VirtualPaths.GMS_PACKAGE, VirtualPaths.GSF_PACKAGE).forEach { googlePkg ->
            val internalCe = paths.userAppDataDir(userId, googlePkg).absolutePath
            val internalDe = paths.userDeAppDataDir(userId, googlePkg).absolutePath

            rules += RedirectRule(
                id = "gms_ce_data_$googlePkg",
                sourcePrefix = "/data/data/$googlePkg",
                targetPrefix = internalCe,
                category = RedirectCategory.INTERNAL_GMS_GSF,
                description = "GMS/GSF internal CE (/data/data)",
            )
            rules += RedirectRule(
                id = "gms_ce_user_$googlePkg",
                sourcePrefix = "/data/user/0/$googlePkg",
                targetPrefix = internalCe,
                category = RedirectCategory.INTERNAL_GMS_GSF,
                description = "GMS/GSF internal CE (/data/user/0)",
            )
            rules += RedirectRule(
                id = "gms_de_user_$googlePkg",
                sourcePrefix = "/data/user_de/0/$googlePkg",
                targetPrefix = internalDe,
                category = RedirectCategory.INTERNAL_GMS_GSF,
                description = "GMS/GSF internal DE (/data/user_de/0)",
            )
        }

        // 2. Cloned third-party apps: internal CE/DE + per-slot external Android/data
        clonesInSlot
            .filter { !VirtualPaths.isProtectedGoogleCore(it.packageName) }
            .forEach { clone ->
                val pkg = clone.packageName
                val internalCe = paths.userAppDataDir(userId, pkg).absolutePath
                val internalDe = paths.userDeAppDataDir(userId, pkg).absolutePath
                val externalSlot = paths.externalAppDataDir(userId, pkg).absolutePath

                rules += RedirectRule(
                    id = "clone_ce_data_$pkg",
                    sourcePrefix = "/data/data/$pkg",
                    targetPrefix = internalCe,
                    category = RedirectCategory.INTERNAL_CLONE_CE,
                    description = "Clone internal CE (/data/data)",
                )
                rules += RedirectRule(
                    id = "clone_ce_user_$pkg",
                    sourcePrefix = "/data/user/0/$pkg",
                    targetPrefix = internalCe,
                    category = RedirectCategory.INTERNAL_CLONE_CE,
                    description = "Clone internal CE (/data/user/0)",
                )
                rules += RedirectRule(
                    id = "clone_de_user_$pkg",
                    sourcePrefix = "/data/user_de/0/$pkg",
                    targetPrefix = internalDe,
                    category = RedirectCategory.INTERNAL_CLONE_DE,
                    description = "Clone internal DE (/data/user_de/0)",
                )
                rules += RedirectRule(
                    id = "clone_ext_sdcard_$pkg",
                    sourcePrefix = "/sdcard/Android/data/$pkg",
                    targetPrefix = externalSlot,
                    category = RedirectCategory.EXTERNAL_CLONE_SLOT,
                    description = "Clone isolated external (/sdcard/Android/data)",
                )
                rules += RedirectRule(
                    id = "clone_ext_emulated_$pkg",
                    sourcePrefix = "/storage/emulated/0/Android/data/$pkg",
                    targetPrefix = externalSlot,
                    category = RedirectCategory.EXTERNAL_CLONE_SLOT,
                    description = "Clone isolated external (/storage/emulated/0/Android/data)",
                )
            }

        return rules.sortedByDescending { it.sourcePrefix.length }
    }

    fun translateKotlin(
        inputPath: String,
        protectedPrefixes: List<String>,
        rules: List<RedirectRule>,
    ): Pair<String, RedirectRule?> {
        if (inputPath.isBlank()) return inputPath to null

        for (guard in protectedPrefixes) {
            val cleanGuard = normalizePrefix(guard)
            if (hasPathPrefix(inputPath, cleanGuard)) {
                return inputPath to null
            }
        }

        val sorted = rules.sortedByDescending { it.sourcePrefix.length }
        for (rule in sorted) {
            val cleanSrc = normalizePrefix(rule.sourcePrefix)
            if (hasPathPrefix(inputPath, cleanSrc)) {
                val remainder = inputPath.substring(cleanSrc.length)
                return "${normalizePrefix(rule.targetPrefix)}$remainder" to rule
            }
        }
        return inputPath to null
    }

    private fun normalizePrefix(raw: String): String =
        if (raw.length > 1) raw.trimEnd('/') else raw

    private fun hasPathPrefix(path: String, prefix: String): Boolean {
        if (prefix.isEmpty() || path.length < prefix.length) return false
        if (!path.startsWith(prefix)) return false
        if (path.length == prefix.length) return true
        return prefix.endsWith("/") || path[prefix.length] == '/'
    }
}
