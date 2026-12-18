package com.example.registry

import com.android.apksig.ApkVerifier
import com.android.apksig.SigningCertificateLineage
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.cert.X509Certificate

data class ApkVerificationInfo(
  val isVerified: Boolean,
  val schemesVerified: List<String>,
  val signerSha256s: List<String>,
  val signerCertsDerBase64: List<String>,
  val lineageNodes: List<SigningLineageNode>,
  val lineageSummary: String,
  val errors: List<String>,
  val warnings: List<String>,
)

object Base64Compat {
  private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

  fun encode(data: ByteArray): String {
    if (data.isEmpty()) return ""
    val out = StringBuilder((data.size + 2) / 3 * 4)
    var i = 0
    while (i < data.size) {
      val b0 = data[i].toInt() and 0xFF
      val has1 = i + 1 < data.size
      val has2 = i + 2 < data.size
      val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
      val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
      val triple = (b0 shl 16) or (b1 shl 8) or b2
      out.append(ALPHABET[(triple ushr 18) and 0x3F])
      out.append(ALPHABET[(triple ushr 12) and 0x3F])
      out.append(if (has1) ALPHABET[(triple ushr 6) and 0x3F] else '=')
      out.append(if (has2) ALPHABET[triple and 0x3F] else '=')
      i += 3
    }
    return out.toString()
  }

  fun decode(encoded: String): ByteArray {
    val clean = encoded.trim()
    if (clean.isEmpty()) return ByteArray(0)
    val rev = IntArray(128) { -1 }
    for (idx in ALPHABET.indices) rev[ALPHABET[idx].code] = idx
    val out = ByteArrayOutputStream(clean.length * 3 / 4)
    var i = 0
    while (i + 3 < clean.length) {
      val c0 = rev.getOrElse(clean[i].code) { -1 }
      val c1 = rev.getOrElse(clean[i + 1].code) { -1 }
      val c2Char = clean[i + 2]
      val c3Char = clean[i + 3]
      val c2 = if (c2Char == '=') 0 else rev.getOrElse(c2Char.code) { -1 }
      val c3 = if (c3Char == '=') 0 else rev.getOrElse(c3Char.code) { -1 }
      if (c0 < 0 || c1 < 0 || c2 < 0 || c3 < 0) break
      val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
      out.write((triple ushr 16) and 0xFF)
      if (c2Char != '=') out.write((triple ushr 8) and 0xFF)
      if (c3Char != '=') out.write(triple and 0xFF)
      i += 4
    }
    return out.toByteArray()
  }
}

object ApkSignatureVerifier {

  fun verify(apkFile: File): ApkVerificationInfo {
    return try {
      val result = ApkVerifier.Builder(apkFile).build().verify()
      val schemes =
        buildList {
          if (result.isVerifiedUsingV1Scheme) add("v1")
          if (result.isVerifiedUsingV2Scheme) add("v2")
          if (result.isVerifiedUsingV3Scheme) add("v3")
          if (result.isVerifiedUsingV31Scheme) add("v3.1")
        }

      val certs: List<X509Certificate> = result.signerCertificates ?: emptyList()
      val sha256s = certs.map { sha256Hex(it.encoded) }
      val certsBase64 = certs.map { Base64Compat.encode(it.encoded) }

      val lineageNodes = extractLineageNodes(result.signingCertificateLineage)
      val lineageSummary =
        if (lineageNodes.isEmpty()) {
          "None"
        } else {
          "${lineageNodes.size} cert(s): " + lineageNodes.joinToString(" -> ") { it.sha256.take(12) }
        }

      val errors =
        (result.allErrors?.map { it.toString() } ?: emptyList())
          .distinct()
      val warnings =
        buildList {
          result.warnings?.forEach { add(it.toString()) }
          result.v1SchemeSigners?.forEach { s -> s.warnings?.forEach { add("v1: $it") } }
          result.v2SchemeSigners?.forEach { s -> s.warnings?.forEach { add("v2: $it") } }
          result.v3SchemeSigners?.forEach { s -> s.warnings?.forEach { add("v3: $it") } }
          result.v31SchemeSigners?.forEach { s -> s.warnings?.forEach { add("v3.1: $it") } }
        }.distinct()

      ApkVerificationInfo(
        isVerified = result.isVerified && sha256s.isNotEmpty(),
        schemesVerified = schemes,
        signerSha256s = sha256s,
        signerCertsDerBase64 = certsBase64,
        lineageNodes = lineageNodes,
        lineageSummary = lineageSummary,
        errors = errors,
        warnings = warnings,
      )
    } catch (t: Throwable) {
      ApkVerificationInfo(
        isVerified = false,
        schemesVerified = emptyList(),
        signerSha256s = emptyList(),
        signerCertsDerBase64 = emptyList(),
        lineageNodes = emptyList(),
        lineageSummary = "Unavailable",
        errors = listOf("ApkVerifier exception: ${t.message ?: t.javaClass.simpleName}"),
        warnings = emptyList(),
      )
    }
  }

  /**
   * Returns true if split and base share the exact same sorted active signers,
   * OR if both are single-signer verified and lie on a consistent verified rotation lineage.
   */
  fun signersMatchOrShareLineage(
    base: ApkVerificationInfo,
    split: ApkVerificationInfo,
  ): Pair<Boolean, Boolean> {
    if (!base.isVerified || !split.isVerified) return false to false
    val baseSorted = base.signerSha256s.sorted()
    val splitSorted = split.signerSha256s.sorted()
    if (baseSorted.isNotEmpty() && baseSorted == splitSorted) {
      return true to false
    }
    // Check v3/v3.1 SigningCertificateLineage rotation continuity
    if (base.signerSha256s.size == 1 && split.signerSha256s.size == 1) {
      val baseActive = base.signerSha256s.first()
      val splitActive = split.signerSha256s.first()
      val baseChain = base.lineageNodes.map { it.sha256 }
      val splitChain = split.lineageNodes.map { it.sha256 }

      val baseHasSplitWithConsistentChain =
        splitActive in baseChain &&
          (splitChain.isEmpty() || isPrefixChain(splitChain, baseChain))
      val splitHasBaseWithConsistentChain =
        baseActive in splitChain &&
          (baseChain.isEmpty() || isPrefixChain(baseChain, splitChain))

      if (baseHasSplitWithConsistentChain || splitHasBaseWithConsistentChain) {
        return true to true
      }
    }
    return false to false
  }

  private fun isPrefixChain(shorter: List<String>, longer: List<String>): Boolean {
    if (shorter.size > longer.size) return false
    return shorter.indices.all { shorter[it] == longer[it] }
  }

  private fun extractLineageNodes(lineage: SigningCertificateLineage?): List<SigningLineageNode> {
    if (lineage == null) return emptyList()
    return runCatching {
      lineage.certificatesInLineage.map { cert ->
        val caps: SigningCertificateLineage.SignerCapabilities? =
          runCatching { lineage.getSignerCapabilities(cert) }.getOrNull()
        var mask = 0
        if (caps != null) {
          if (caps.hasInstalledData()) mask = mask or 1
          if (caps.hasSharedUid()) mask = mask or 2
          if (caps.hasPermission()) mask = mask or 4
          if (caps.hasRollback()) mask = mask or 8
          if (caps.hasAuth()) mask = mask or 16
        } else {
          mask = 0x1F
        }
        SigningLineageNode(
          certDerBase64 = Base64Compat.encode(cert.encoded),
          sha256 = sha256Hex(cert.encoded),
          capabilities = mask,
        )
      }
    }.getOrDefault(emptyList())
  }

  fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
      .digest(bytes)
      .joinToString("") { "%02x".format(it) }
}
