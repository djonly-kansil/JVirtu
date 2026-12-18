package com.example.registry

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

data class ApkInspectionResult(
  val packageName: String,
  val label: String,
  val versionCode: Long,
  val versionName: String,
  val minSdk: Int,
  val targetSdk: Int,
  val applicationClassName: String?,
  val appComponentFactoryClassName: String?,
  val launchActivityClassName: String?,
  val declaredActivities: List<String>,
  val signerDigests: List<String>,
  val supportedAbisInApk: List<String>,
  val apkSha256: String,
  val apkSizeBytes: Long,
)

class ApkInspector(
  private val context: Context,
  private val storageManager: VirtualStorageManager,
) {

  fun inspectAndImportFromUri(uri: Uri): Result<VirtualPackageRecord> = runCatching {
    val stagingDir = File(context.cacheDir, "apk_import_staging").apply { mkdirs() }
    val tempApk = File(stagingDir, "import_${System.currentTimeMillis()}.apk")
    try {
      context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(tempApk).use { out -> input.copyTo(out) }
      } ?: error("Cannot open SAF URI stream: $uri")

      importFromTempFile(tempApk)
    } finally {
      tempApk.delete()
    }
  }

  private fun importFromTempFile(tempApk: File): VirtualPackageRecord {
    val inspection = inspectApkFile(tempApk)
    val virtualPackageId =
      "${inspection.packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}_${inspection.apkSha256.take(8)}"
    val apkDir = storageManager.guestApkDir(virtualPackageId)
    val targetApk = storageManager.resolveChildSafe(apkDir, "base.apk")
    if (targetApk.exists()) {
      targetApk.setWritable(true)
      targetApk.delete()
    }
    tempApk.copyTo(targetApk, overwrite = true)
    targetApk.setReadOnly()

    val record =
      VirtualPackageRecord(
        virtualPackageId = virtualPackageId,
        packageName = inspection.packageName,
        label = inspection.label,
        versionCode = inspection.versionCode,
        versionName = inspection.versionName,
        minSdk = inspection.minSdk,
        targetSdk = inspection.targetSdk,
        applicationClassName = inspection.applicationClassName,
        appComponentFactoryClassName = inspection.appComponentFactoryClassName,
        launchActivityClassName = inspection.launchActivityClassName,
        declaredActivities = inspection.declaredActivities,
        signerDigests = inspection.signerDigests,
        supportedAbisInApk = inspection.supportedAbisInApk,
        apkSha256 = inspection.apkSha256,
        apkSizeBytes = inspection.apkSizeBytes,
        baseApkPath = targetApk.absolutePath,
        importedAtMillis = System.currentTimeMillis(),
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = record.virtualPackageId,
      component = "ApkInspector",
      event = "APK_IMPORTED_SAF",
      detail =
        "pkg=${record.packageName} ver=${record.versionName}(${record.versionCode}) " +
          "launcher=${record.launchActivityClassName} abis=${record.supportedAbisInApk} " +
          "signer=${record.signerDigests.firstOrNull()?.take(16)}",
    )
    return record
  }

  fun inspectApkFile(apkFile: File): ApkInspectionResult {
    require(apkFile.exists() && apkFile.length() > 0) { "APK file missing or empty" }

    var hasDex = false
    var axmlBytes: ByteArray? = null
    val abis = sortedSetOf<String>()

    ZipFile(apkFile).use { zip ->
      val manifestEntry = zip.getEntry("AndroidManifest.xml")
        ?: error("Invalid APK: missing AndroidManifest.xml")
      axmlBytes = zip.getInputStream(manifestEntry).use { it.readBytes() }

      val entries = zip.entries()
      while (entries.hasMoreElements()) {
        val name = entries.nextElement().name
        if (name == "classes.dex" || name.matches(Regex("classes\\d+\\.dex"))) {
          hasDex = true
        }
        if (name.startsWith("lib/") && name.endsWith(".so")) {
          val parts = name.split('/')
          if (parts.size >= 3) abis.add(parts[1])
        }
      }
    }
    require(hasDex) { "Invalid APK: no classes.dex found" }

    val axml = AxmlManifestParser.parse(axmlBytes!!)
    val pkgInfo = readPackageArchiveInfo(apkFile)
      ?: error("PackageManager.getPackageArchiveInfo returned null for ${apkFile.name}")

    val packageName = pkgInfo.packageName ?: axml.packageName ?: error("Missing packageName in APK")
    val appInfo =
      pkgInfo.applicationInfo?.apply {
        sourceDir = apkFile.absolutePath
        publicSourceDir = apkFile.absolutePath
      }

    val label =
      runCatching {
        if (appInfo != null) {
          context.packageManager.getResourcesForApplication(appInfo).let { res ->
            if (appInfo.labelRes != 0) res.getString(appInfo.labelRes) else null
          } ?: appInfo.nonLocalizedLabel?.toString()
        } else {
          null
        }
      }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName

    val versionCode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pkgInfo.longVersionCode
      } else {
        @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
      }

    val activities =
      pkgInfo.activities?.mapNotNull {
        AxmlManifestParser.resolveClassName(packageName, it.name)
      } ?: emptyList()

    val launcher =
      axml.launchActivityClassName
        ?: activities.firstOrNull()

    val appClass =
      AxmlManifestParser.resolveClassName(packageName, appInfo?.className)
        ?: axml.applicationClassName

    val signerDigests = extractSignerDigests(pkgInfo)
    val apkSha256 = sha256File(apkFile)

    return ApkInspectionResult(
      packageName = packageName,
      label = label,
      versionCode = versionCode,
      versionName = pkgInfo.versionName ?: "unknown",
      minSdk = appInfo?.minSdkVersion ?: axml.minSdkVersion ?: 1,
      targetSdk = appInfo?.targetSdkVersion ?: axml.targetSdkVersion ?: 1,
      applicationClassName = appClass,
      appComponentFactoryClassName = axml.appComponentFactoryClassName,
      launchActivityClassName = launcher,
      declaredActivities = activities,
      signerDigests = signerDigests,
      supportedAbisInApk = if (abis.isEmpty()) listOf("noarch (pure DEX)") else abis.toList(),
      apkSha256 = apkSha256,
      apkSizeBytes = apkFile.length(),
    )
  }

  private fun readPackageArchiveInfo(apkFile: File): PackageInfo? {
    val flags =
      PackageManager.GET_ACTIVITIES or
        PackageManager.GET_META_DATA or
        PackageManager.GET_SIGNING_CERTIFICATES
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.packageManager.getPackageArchiveInfo(
        apkFile.absolutePath,
        PackageManager.PackageInfoFlags.of(flags.toLong()),
      )
    } else {
      @Suppress("DEPRECATION")
      context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
    }
  }

  private fun extractSignerDigests(pkgInfo: PackageInfo): List<String> {
    val signers =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pkgInfo.signingInfo?.apkContentsSigners?.toList()
          ?: pkgInfo.signingInfo?.signingCertificateHistory?.toList()
          ?: emptyList()
      } else {
        @Suppress("DEPRECATION") pkgInfo.signatures?.toList() ?: emptyList()
      }
    if (signers.isEmpty()) return listOf("UNSIGNED_OR_UNREADABLE")
    val md = MessageDigest.getInstance("SHA-256")
    return signers.map { sig ->
      md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
    }
  }

  private fun sha256File(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buf = ByteArray(8192)
      var read = input.read(buf)
      while (read > 0) {
        md.update(buf, 0, read)
        read = input.read(buf)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }
}
