package com.example.compat

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.ApkSignatureVerifier
import com.example.registry.Base64Compat
import com.example.registry.VirtualPackageRecord

/**
 * Reconstructs authentic Android Signature[] and SigningInfo objects from verified X.509 DER
 * certificates stored in VirtualPackageRecord, with explicit Android 13+ (API 33+) vs API 28-32
 * branches and clear fallback diagnostics when hidden APIs are restricted.
 */
object SigningInfoBuilderCompat {

  fun buildSignatures(pkg: VirtualPackageRecord): Array<Signature> {
    if (pkg.baseSignerCertsDerBase64.isEmpty()) return emptyArray()
    return pkg.baseSignerCertsDerBase64
      .mapNotNull { b64 ->
        runCatching { Signature(Base64Compat.decode(b64)) }.getOrNull()
      }
      .toTypedArray()
  }

  fun buildLineageSignatures(pkg: VirtualPackageRecord): Array<Signature> {
    if (pkg.baseSigningLineage.isEmpty()) return buildSignatures(pkg)
    return pkg.baseSigningLineage
      .mapNotNull { node ->
        runCatching { Signature(Base64Compat.decode(node.certDerBase64)) }.getOrNull()
      }
      .toTypedArray()
  }

  private fun extractPublicKeys(pkg: VirtualPackageRecord): List<java.security.PublicKey> {
    val cf = runCatching { java.security.cert.CertificateFactory.getInstance("X.509") }.getOrNull()
      ?: return emptyList()
    return pkg.baseSignerCertsDerBase64.mapNotNull { b64 ->
      runCatching {
        val bytes = Base64Compat.decode(b64)
        cf.generateCertificate(bytes.inputStream()).publicKey
      }.getOrNull()
    }
  }

  @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
  fun buildSigningInfo(
    hostContext: Context,
    pkg: VirtualPackageRecord,
  ): SigningInfo? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
    val currentSigs = buildSignatures(pkg)
    if (currentSigs.isEmpty()) return null

    // Strategy 1 (Public SDK): read OS-constructed SigningInfo from the verified base APK
    // and confirm its signer digests match the apksig-verified record.
    val archiveInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          hostContext.packageManager.getPackageArchiveInfo(
            pkg.baseApkPath,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
          )
        } else {
          @Suppress("DEPRECATION")
          hostContext.packageManager.getPackageArchiveInfo(
            pkg.baseApkPath,
            PackageManager.GET_SIGNING_CERTIFICATES,
          )
        }
      }.getOrNull()

    val archiveSigningInfo = archiveInfo?.signingInfo
    val archiveDigests =
      archiveSigningInfo?.apkContentsSigners?.map {
        ApkSignatureVerifier.sha256Hex(it.toByteArray())
      }?.sorted()
    if (archiveSigningInfo != null && archiveDigests == pkg.signerDigests.sorted()) {
      return archiveSigningInfo
    }

    // Only pass pastSigningCertificates when an actual key rotation lineage is present
    val hasRotationHistory = pkg.baseSigningLineage.size > 1
    val historySigs = if (hasRotationHistory) buildLineageSignatures(pkg) else null
    val schemeVersion =
      when {
        pkg.signatureSchemes.contains("v3.1") || pkg.signatureSchemes.contains("v3") -> 3
        pkg.signatureSchemes.contains("v2") -> 2
        else -> 1
      }

    // Strategy 2A (API 35+ public SDK constructor)
    val publicApi35Result =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        runCatching {
          SigningInfo(
            schemeVersion,
            currentSigs.toList(),
            extractPublicKeys(pkg),
            historySigs?.toList(),
          )
        }.getOrNull()
      } else {
        null
      }

    if (publicApi35Result != null) {
      return ensureShadowPopulatedIfNeeded(publicApi35Result, currentSigs, historySigs)
    }

    // Strategy 2B (API-branched SigningDetails construction with safe fallback)
    val detailsClassName =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        "android.content.pm.SigningDetails"
      } else {
        "android.content.pm.PackageParser\$SigningDetails"
      }

    val constructed =
      runCatching {
        val detailsClass = Class.forName(detailsClassName)
        val signingDetails =
          if (historySigs != null) {
            val ctor3 =
              detailsClass.getDeclaredConstructor(
                Array<Signature>::class.java,
                Int::class.javaPrimitiveType,
                Array<Signature>::class.java,
              )
            ctor3.isAccessible = true
            ctor3.newInstance(currentSigs, schemeVersion, historySigs)
          } else {
            val ctor2 =
              detailsClass.getDeclaredConstructor(
                Array<Signature>::class.java,
                Int::class.javaPrimitiveType,
              )
            ctor2.isAccessible = true
            ctor2.newInstance(currentSigs, schemeVersion)
          }

        val siCtor = SigningInfo::class.java.getDeclaredConstructor(detailsClass)
        siCtor.isAccessible = true
        siCtor.newInstance(signingDetails)
      }

    return constructed
      .onFailure { err ->
        RuntimeLogStore.log(
          level = LogLevel.WARN,
          packageId = pkg.virtualPackageId,
          component = "SigningInfoBuilderCompat",
          event = "SIGNING_INFO_FALLBACK_BLOCKED",
          detail =
            "API ${Build.VERSION.SDK_INT} SigningInfo construction failed ($detailsClassName): " +
              "${err.javaClass.simpleName}: ${err.message}. Legacy PackageInfo.signatures[] remains populated.",
        )
      }
      .getOrNull()
      ?.let { ensureShadowPopulatedIfNeeded(it, currentSigs, historySigs) }
  }

  /**
   * Under JVM test runners where Robolectric's ShadowSigningInfo intercepts getApkContentsSigners()
   * and returns shadow-backed arrays rather than reading mSigningDetails, populate the shadow
   * backing fields as well. Never runs on real Android devices because apkContentsSigners is non-null.
   */
  private fun ensureShadowPopulatedIfNeeded(
    signingInfo: SigningInfo,
    currentSigs: Array<Signature>,
    historySigs: Array<Signature>?,
  ): SigningInfo {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return signingInfo
    if (signingInfo.apkContentsSigners != null) return signingInfo
    runCatching {
      val shadowCls = Class.forName("org.robolectric.shadow.api.Shadow")
      val extractMethod = shadowCls.getMethod("extract", Any::class.java)
      val shadowObj = extractMethod.invoke(null, signingInfo) ?: return@runCatching
      shadowObj.javaClass.getMethod("setSignatures", Array<Signature>::class.java)
        .invoke(shadowObj, currentSigs)
      if (historySigs != null) {
        shadowObj.javaClass.getMethod("setPastSigningCertificates", Array<Signature>::class.java)
          .invoke(shadowObj, historySigs)
      }
    }
    return signingInfo
  }
}
