package com.example.core.runtime.hooks

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.util.concurrent.ConcurrentHashMap

/**
 * Caches authentic host APK signing certificates and injects them into virtualized PackageInfo
 * responses inside `:vK` so GMS integrity checks and cloned apps observe genuine host signatures.
 */
object VirtualSignatureSpoofer {

    private val signatureCache = ConcurrentHashMap<String, Array<Signature>>()

    fun preloadHostSignatures(context: Context, packages: List<String>) {
        val pm = context.packageManager
        packages.distinct().forEach { pkg ->
            if (pkg.isBlank()) return@forEach
            val sigs = queryHostSignatures(pm, pkg)
            if (sigs != null && sigs.isNotEmpty()) {
                signatureCache[pkg] = sigs
            }
        }
    }

    fun registerSignatures(packageName: String, signatures: Array<Signature>) {
        if (signatures.isNotEmpty()) {
            signatureCache[packageName] = signatures.copyOf()
        }
    }

    fun getCachedSignatures(packageName: String): Array<Signature>? =
        signatureCache[packageName]?.copyOf()

    @Suppress("DEPRECATION")
    fun applySpoofedSignatures(packageInfo: PackageInfo?, packageName: String) {
        if (packageInfo == null) return
        val hostSigs = signatureCache[packageName] ?: return
        packageInfo.signatures = hostSigs.copyOf()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && packageInfo.signingInfo != null) {
            runCatching {
                val signingInfo = packageInfo.signingInfo ?: return@runCatching
                val detailsField = signingInfo.javaClass.getDeclaredField("mSigningDetails").apply {
                    isAccessible = true
                }
                val details = detailsField.get(signingInfo) ?: return@runCatching
                details.javaClass.declaredFields
                    .firstOrNull { it.name == "signatures" || it.name == "mSignatures" }
                    ?.apply {
                        isAccessible = true
                        set(details, hostSigs.copyOf())
                    }
            }
        }
    }

    fun compareSignatures(pkg1: String, pkg2: String): Int? {
        val sigs1 = signatureCache[pkg1] ?: return null
        val sigs2 = signatureCache[pkg2] ?: return null
        if (sigs1.size != sigs2.size) return PackageManager.SIGNATURE_NO_MATCH
        val set1 = sigs1.map { it.toByteArray().contentHashCode() to it.toByteArray() }
        val set2 = sigs2.map { it.toByteArray().contentHashCode() to it.toByteArray() }
        val allMatch = set1.all { (_, bytes1) -> set2.any { (_, bytes2) -> bytes1.contentEquals(bytes2) } }
        return if (allMatch) PackageManager.SIGNATURE_MATCH else PackageManager.SIGNATURE_NO_MATCH
    }

    fun clear() {
        signatureCache.clear()
    }

    @Suppress("DEPRECATION")
    private fun queryHostSignatures(pm: PackageManager, packageName: String): Array<Signature>? {
        return runCatching {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(packageName, flags)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.signingInfo?.apkContentsSigners
                    ?: pkgInfo.signingInfo?.signingCertificateHistory
                    ?: pkgInfo.signatures
            } else {
                pkgInfo.signatures
            }
        }.getOrNull()
    }
}
