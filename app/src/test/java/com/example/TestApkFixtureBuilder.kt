package com.example

import com.android.apksig.ApkSigner
import com.android.apksig.SigningCertificateLineage
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM builder for real signed APK and container (.apks/.apkm/.xapk) fixtures
 * using com.android.apksig.ApkSigner, real RSA keypairs, real X.509 certificates,
 * and valid Android binary XML (AXML) manifests.
 */
object TestApkFixtureBuilder {

  data class SignerMaterial(
    val keyPair: KeyPair,
    val cert: X509Certificate,
    val sha256: String,
  )

  fun generateSigner(cn: String = "TestSigner", serial: Long = 1001L): SignerMaterial {
    val gen = KeyPairGenerator.getInstance("RSA")
    gen.initialize(2048)
    val kp = gen.generateKeyPair()
    val cert = createSelfSignedX509(kp, cn, serial)
    val sha =
      MessageDigest.getInstance("SHA-256")
        .digest(cert.encoded)
        .joinToString("") { "%02x".format(it) }
    return SignerMaterial(kp, cert, sha)
  }

  fun buildUnsignedApk(
    destFile: File,
    packageName: String,
    versionCode: Long,
    versionName: String = "1.0.$versionCode",
    minSdk: Int = 24,
    targetSdk: Int = 33,
    splitName: String? = null,
    configForSplit: String? = null,
    isFeatureSplit: Boolean = false,
    isSplitRequired: Boolean = false,
    usesSplits: List<String> = emptyList(),
    abis: List<String> = emptyList(),
    includeDex: Boolean = splitName.isNullOrBlank(),
    extraEntries: Map<String, ByteArray> = emptyMap(),
  ): File {
    val axml =
      encodeBinaryAxml(
        packageName = packageName,
        versionCode = versionCode,
        versionName = versionName,
        minSdk = minSdk,
        targetSdk = targetSdk,
        splitName = splitName,
        configForSplit = configForSplit,
        isFeatureSplit = isFeatureSplit,
        isSplitRequired = isSplitRequired,
        usesSplits = usesSplits,
      )
    destFile.parentFile?.mkdirs()
    ZipOutputStream(destFile.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
      zip.write(axml)
      zip.closeEntry()

      if (includeDex) {
        zip.putNextEntry(ZipEntry("classes.dex"))
        // Minimal valid DEX header magic + dummy bytes for staging/inspection
        val dex = ByteArray(112)
        "dex\n035\u0000".toByteArray(Charsets.US_ASCII).copyInto(dex, 0)
        zip.write(dex)
        zip.closeEntry()
      }

      abis.forEach { abi ->
        zip.putNextEntry(ZipEntry("lib/$abi/libfixture.so"))
        zip.write(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0))
        zip.closeEntry()
      }

      zip.putNextEntry(ZipEntry("res/raw/marker.txt"))
      zip.write("marker-$packageName-${splitName ?: "base"}".toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      extraEntries.forEach { (name, data) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
      }
    }
    return destFile
  }

  fun signApk(
    unsignedApk: File,
    signedApk: File,
    signer: SignerMaterial,
    v1Enabled: Boolean = true,
    v2Enabled: Boolean = true,
    v3Enabled: Boolean = true,
    lineage: SigningCertificateLineage? = null,
    minSdkVersion: Int? = null,
    additionalSigners: List<SignerMaterial> = emptyList(),
  ): File {
    val allSigners = listOf(signer) + additionalSigners
    val signerConfigs =
      allSigners.mapIndexed { idx, s ->
        ApkSigner.SignerConfig.Builder("signer$idx", s.keyPair.private, listOf(s.cert)).build()
      }
    val builder =
      ApkSigner.Builder(signerConfigs)
        .setInputApk(unsignedApk)
        .setOutputApk(signedApk)
        .setV1SigningEnabled(v1Enabled)
        .setV2SigningEnabled(v2Enabled)
        .setV3SigningEnabled(v3Enabled)
    if (lineage != null) {
      builder.setSigningCertificateLineage(lineage)
    }
    if (minSdkVersion != null) {
      builder.setMinSdkVersion(minSdkVersion)
    }
    builder.build().sign()
    return signedApk
  }

  fun buildRotationLineage(oldSigner: SignerMaterial, newSigner: SignerMaterial): SigningCertificateLineage {
    val oldCfg =
      SigningCertificateLineage.SignerConfig.Builder(oldSigner.keyPair.private, oldSigner.cert).build()
    val newCfg =
      SigningCertificateLineage.SignerConfig.Builder(newSigner.keyPair.private, newSigner.cert).build()
    return SigningCertificateLineage.Builder(oldCfg, newCfg).build()
  }

  /**
   * Produces a valid Android binary XML (AXML) manifest with proper UTF-16 string pool,
   * resource ID map (for Android PackageParser/ApkVerifier), and attributes.
   */
  private fun encodeBinaryAxml(
    packageName: String,
    versionCode: Long,
    versionName: String,
    minSdk: Int,
    targetSdk: Int,
    splitName: String?,
    configForSplit: String?,
    isFeatureSplit: Boolean,
    isSplitRequired: Boolean,
    usesSplits: List<String>,
  ): ByteArray {
    // Attribute names that correspond to android:* resource IDs MUST come first in the string pool
    val androidAttrRes =
      listOf(
        "versionCode" to 0x0101021b,
        "versionName" to 0x0101021c,
        "minSdkVersion" to 0x0101020c,
        "targetSdkVersion" to 0x01010270,
        "name" to 0x01010003,
        "isSplitRequired" to 0x01010591,
        "configForSplit" to 0x010105a4,
        "isFeatureSplit" to 0x0101055b,
      )

    val strings = mutableListOf<String>()
    val resIds = mutableListOf<Int>()
    androidAttrRes.forEach { (attr, id) ->
      strings += attr
      resIds += id
    }
    val nsUri = "http://schemas.android.com/apk/res/android"
    fun idx(s: String): Int {
      val existing = strings.indexOf(s)
      if (existing >= 0) return existing
      strings += s
      return strings.lastIndex
    }

    val nsIdx = idx(nsUri)
    val manifestTag = idx("manifest")
    val pkgAttrIdx = idx("package")
    val splitAttrIdx = idx("split")
    val usesSdkTag = idx("uses-sdk")
    val usesSplitTag = idx("uses-split")
    val appTag = idx("application")
    val activityTag = idx("activity")
    val pkgValIdx = idx(packageName)
    val verNameValIdx = idx(versionName)
    val splitValIdx = splitName?.let { idx(it) }
    val configForSplitValIdx = configForSplit?.let { idx(it) }
    val usesSplitIdxs = usesSplits.map { idx(it) }
    val mainActIdx = idx("$packageName.MainActivity")

    // Build XML body chunks
    val body = ByteArrayOutputStream()
    val leBody = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)

    // Namespace start
    writeStartNamespace(leBody, nsIdx, idx("android").also { /* ensure in pool */ })

    // Re-order? No! Wait: strings cannot change after writing startNamespace if idx was added after pool!
    // Everything needed is already added BEFORE we build the string pool below!
    leBody.clear()

    // Actually write StartNamespace (prefix="android", uri=nsIdx)
    val prefixAndroidIdx = idx("android")

    val xmlBuf = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    writeStartNamespace(xmlBuf, prefixAndroidIdx, nsIdx)

    // <manifest>
    val manifestAttrs = mutableListOf<AxmlAttr>()
    manifestAttrs += AxmlAttr(-1, pkgAttrIdx, pkgValIdx, 0x03, pkgValIdx)
    manifestAttrs += AxmlAttr(nsIdx, 0, -1, 0x10, versionCode.toInt()) // versionCode
    manifestAttrs += AxmlAttr(nsIdx, 1, verNameValIdx, 0x03, verNameValIdx) // versionName
    if (!splitName.isNullOrBlank() && splitValIdx != null) {
      manifestAttrs += AxmlAttr(-1, splitAttrIdx, splitValIdx, 0x03, splitValIdx)
    }
    if (!configForSplit.isNullOrBlank() && configForSplitValIdx != null) {
      manifestAttrs += AxmlAttr(nsIdx, 6, configForSplitValIdx, 0x03, configForSplitValIdx)
    }
    if (isFeatureSplit) {
      manifestAttrs += AxmlAttr(nsIdx, 7, -1, 0x12, -1)
    }
    if (isSplitRequired) {
      manifestAttrs += AxmlAttr(nsIdx, 5, -1, 0x12, -1)
    }
    writeStartElement(xmlBuf, -1, manifestTag, manifestAttrs)

    // <uses-sdk>
    writeStartElement(
      xmlBuf,
      -1,
      usesSdkTag,
      listOf(
        AxmlAttr(nsIdx, 2, -1, 0x10, minSdk),
        AxmlAttr(nsIdx, 3, -1, 0x10, targetSdk),
      ),
    )
    writeEndElement(xmlBuf, -1, usesSdkTag)

    // <uses-split>
    usesSplitIdxs.forEach { splitStrIdx ->
      writeStartElement(
        xmlBuf,
        -1,
        usesSplitTag,
        listOf(AxmlAttr(nsIdx, 4, splitStrIdx, 0x03, splitStrIdx)),
      )
      writeEndElement(xmlBuf, -1, usesSplitTag)
    }

    // <application>
    if (splitName.isNullOrBlank()) {
      val appAttrs =
        if (isSplitRequired) listOf(AxmlAttr(nsIdx, 5, -1, 0x12, -1)) else emptyList()
      writeStartElement(xmlBuf, -1, appTag, appAttrs)
      writeStartElement(
        xmlBuf,
        -1,
        activityTag,
        listOf(AxmlAttr(nsIdx, 4, mainActIdx, 0x03, mainActIdx)),
      )
      writeEndElement(xmlBuf, -1, activityTag)
      writeEndElement(xmlBuf, -1, appTag)
    }

    writeEndElement(xmlBuf, -1, manifestTag)
    writeEndNamespace(xmlBuf, prefixAndroidIdx, nsIdx)

    val xmlBytes = xmlBuf.array().copyOf(xmlBuf.position())
    val stringPoolBytes = encodeStringPool(strings)
    val resMapBytes = encodeResourceMap(resIds)

    val totalSize = 8 + stringPoolBytes.size + resMapBytes.size + xmlBytes.size
    val out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
    out.putShort(0x0003) // RES_XML_TYPE
    out.putShort(8)
    out.putInt(totalSize)
    out.put(stringPoolBytes)
    out.put(resMapBytes)
    out.put(xmlBytes)
    return out.array()
  }

  private data class AxmlAttr(
    val nsIdx: Int,
    val nameIdx: Int,
    val rawValIdx: Int,
    val dataType: Int,
    val data: Int,
  )

  private fun encodeStringPool(strings: List<String>): ByteArray {
    val encoded = strings.map { it.toByteArray(Charsets.UTF_16LE) }
    val stringsData = ByteArrayOutputStream()
    val offsets = IntArray(strings.size)
    encoded.forEachIndexed { idx, bytes ->
      offsets[idx] = stringsData.size()
      val charLen = strings[idx].length
      stringsData.write(charLen and 0xFF)
      stringsData.write((charLen ushr 8) and 0xFF)
      stringsData.write(bytes)
      stringsData.write(0)
      stringsData.write(0)
    }
    while (stringsData.size() % 4 != 0) stringsData.write(0)
    val headerSize = 28
    val stringsStart = headerSize + offsets.size * 4
    val totalSize = stringsStart + stringsData.size()
    val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0001)
    buf.putShort(headerSize.toShort())
    buf.putInt(totalSize)
    buf.putInt(strings.size)
    buf.putInt(0) // styleCount
    buf.putInt(0) // flags (UTF-16LE)
    buf.putInt(stringsStart)
    buf.putInt(0) // stylesStart
    offsets.forEach { buf.putInt(it) }
    buf.put(stringsData.toByteArray())
    return buf.array()
  }

  private fun encodeResourceMap(resIds: List<Int>): ByteArray {
    val size = 8 + resIds.size * 4
    val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0x0180)
    buf.putShort(8)
    buf.putInt(size)
    resIds.forEach { buf.putInt(it) }
    return buf.array()
  }

  private fun writeStartNamespace(buf: ByteBuffer, prefixIdx: Int, uriIdx: Int) {
    buf.putShort(0x0100)
    buf.putShort(16)
    buf.putInt(24)
    buf.putInt(1) // lineNumber
    buf.putInt(-1) // comment
    buf.putInt(prefixIdx)
    buf.putInt(uriIdx)
  }

  private fun writeEndNamespace(buf: ByteBuffer, prefixIdx: Int, uriIdx: Int) {
    buf.putShort(0x0101)
    buf.putShort(16)
    buf.putInt(24)
    buf.putInt(1)
    buf.putInt(-1)
    buf.putInt(prefixIdx)
    buf.putInt(uriIdx)
  }

  private fun writeStartElement(
    buf: ByteBuffer,
    nsIdx: Int,
    nameIdx: Int,
    attrs: List<AxmlAttr>,
  ) {
    val chunkSize = 36 + attrs.size * 20
    buf.putShort(0x0102)
    buf.putShort(16)
    buf.putInt(chunkSize)
    buf.putInt(1) // lineNumber
    buf.putInt(-1) // comment
    buf.putInt(nsIdx)
    buf.putInt(nameIdx)
    buf.putShort(20) // attrStart
    buf.putShort(20) // attrSize
    buf.putShort(attrs.size.toShort())
    buf.putShort(0) // idIndex
    buf.putShort(0) // classIndex
    buf.putShort(0) // styleIndex
    attrs.forEach { a ->
      buf.putInt(a.nsIdx)
      buf.putInt(a.nameIdx)
      buf.putInt(a.rawValIdx)
      buf.putShort(8) // typedValue size
      buf.put(0) // res0
      buf.put(a.dataType.toByte())
      buf.putInt(a.data)
    }
  }

  private fun writeEndElement(buf: ByteBuffer, nsIdx: Int, nameIdx: Int) {
    buf.putShort(0x0103)
    buf.putShort(16)
    buf.putInt(24)
    buf.putInt(1)
    buf.putInt(-1)
    buf.putInt(nsIdx)
    buf.putInt(nameIdx)
  }

  // Minimal RFC 5280 self-signed X.509 v3 DER certificate generator using pure ASN.1
  private fun createSelfSignedX509(kp: KeyPair, cn: String, serial: Long): X509Certificate {
    val now = System.currentTimeMillis()
    val notBefore = Date(now - 60_000L)
    val notAfter = Date(now + 3650L * 86_400_000L)

    val sha256WithRsaOid = derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11))
    val algId = derSeq(sha256WithRsaOid, derNull())
    val cnOid = derOid(intArrayOf(2, 5, 4, 3))
    val rdn = derSet(derSeq(cnOid, derUtf8(cn)))
    val name = derSeq(rdn)

    val validity = derSeq(derUtcTime(notBefore), derUtcTime(notAfter))
    val version = derTaggedExplicit(0, derInteger(BigInteger.valueOf(2)))
    val serialDer = derInteger(BigInteger.valueOf(serial))
    val spki = kp.public.encoded

    val tbs = derSeq(version, serialDer, algId, name, validity, name, spki)

    val sig = Signature.getInstance("SHA256withRSA")
    sig.initSign(kp.private)
    sig.update(tbs)
    val sigBytes = sig.sign()

    val certDer = derSeq(tbs, algId, derBitString(sigBytes))
    val cf = CertificateFactory.getInstance("X.509")
    return cf.generateCertificate(certDer.inputStream()) as X509Certificate
  }

  private fun derTag(tag: Int, content: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(tag)
    val len = content.size
    when {
      len < 128 -> out.write(len)
      len < 256 -> {
        out.write(0x81)
        out.write(len)
      }
      else -> {
        out.write(0x82)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
      }
    }
    out.write(content)
    return out.toByteArray()
  }

  private fun derSeq(vararg items: ByteArray): ByteArray {
    val body = ByteArrayOutputStream()
    items.forEach { body.write(it) }
    return derTag(0x30, body.toByteArray())
  }

  private fun derSet(vararg items: ByteArray): ByteArray {
    val body = ByteArrayOutputStream()
    items.forEach { body.write(it) }
    return derTag(0x31, body.toByteArray())
  }

  private fun derTaggedExplicit(tagNo: Int, inner: ByteArray): ByteArray =
    derTag(0xA0 or tagNo, inner)

  private fun derInteger(v: BigInteger): ByteArray = derTag(0x02, v.toByteArray())

  private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

  private fun derUtf8(s: String): ByteArray = derTag(0x0C, s.toByteArray(Charsets.UTF_8))

  private fun derBitString(bytes: ByteArray): ByteArray =
    derTag(0x03, byteArrayOf(0) + bytes)

  private fun derUtcTime(date: Date): ByteArray {
    val fmt = java.text.SimpleDateFormat("yyMMddHHmmss'Z'", java.util.Locale.US).apply {
      timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
    return derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
  }

  private fun derOid(arcs: IntArray): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(arcs[0] * 40 + arcs[1])
    for (i in 2 until arcs.size) {
      var v = arcs[i]
      val stack = mutableListOf<Int>()
      stack += v and 0x7F
      v = v ushr 7
      while (v > 0) {
        stack += (v and 0x7F) or 0x80
        v = v ushr 7
      }
      for (j in stack.indices.reversed()) out.write(stack[j])
    }
    return derTag(0x06, out.toByteArray())
  }
}
