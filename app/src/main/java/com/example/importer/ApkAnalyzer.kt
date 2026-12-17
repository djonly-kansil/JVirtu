package com.example.importer

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import com.example.core.model.ApkComponentSummary
import com.example.core.model.ApkInspectionResult
import com.example.core.model.ApkSplitEntry
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

class ApkAnalyzer(private val context: Context) {

  fun inspectApkFiles(apkFiles: List<File>): ApkInspectionResult {
    require(apkFiles.isNotEmpty()) { "No APK files provided for inspection." }
    val pm = context.packageManager
    val flags = (
      PackageManager.GET_ACTIVITIES.toLong() or
        PackageManager.GET_SERVICES.toLong() or
        PackageManager.GET_RECEIVERS.toLong() or
        PackageManager.GET_PROVIDERS.toLong() or
        PackageManager.GET_PERMISSIONS.toLong() or
        PackageManager.GET_SIGNING_CERTIFICATES.toLong() or
        PackageManager.GET_META_DATA.toLong()
      )

    var baseFile: File? = null
    var baseInfo: PackageInfo? = null
    val parsedPairs = mutableListOf<Pair<File, PackageInfo?>>()

    for (file in apkFiles) {
      val info = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags))
      parsedPairs += file to info
      if (info != null && info.splitNames.isNullOrEmpty() && baseFile == null) {
        // Note: base APKs have null/empty splitName on archive ApplicationInfo or PackageInfo
        val isSplit = !info.applicationInfo?.splitNames.isNullOrEmpty() &&
          file.name.contains("split_", ignoreCase = true)
        if (!isSplit) {
          baseFile = file
          baseInfo = info
        }
      }
    }

    if (baseFile == null || baseInfo == null) {
      val fallback = parsedPairs.firstOrNull { it.second != null }
        ?: throw IllegalArgumentException("Could not parse a valid Android base APK from selected file(s).")
      baseFile = fallback.first
      baseInfo = fallback.second!!
    }

    val appInfo = baseInfo.applicationInfo
      ?: throw IllegalArgumentException("APK lacks ApplicationInfo metadata.")
    appInfo.sourceDir = baseFile.absolutePath
    appInfo.publicSourceDir = baseFile.absolutePath

    val appLabel = runCatching {
      pm.getApplicationLabel(appInfo).toString()
    }.getOrElse { baseInfo.packageName }

    val iconBytes = runCatching {
      val drawable = pm.getApplicationIcon(appInfo)
      drawableToPngBytes(drawable)
    }.getOrNull()

    val signerDigests = extractSignerSha256(baseInfo)
    val allAbis = linkedSetOf<String>()
    val allNativeLibs = linkedSetOf<String>()
    val splitEntries = mutableListOf<ApkSplitEntry>()

    for ((file, info) in parsedPairs) {
      val sha256 = sha256File(file)
      val (abis, libs) = scanNativeLibraries(file)
      allAbis.addAll(abis)
      allNativeLibs.addAll(libs)
      val isBase = file == baseFile
      val splitName = if (isBase) null else {
        info?.splitNames?.firstOrNull() ?: file.nameWithoutExtension
      }
      splitEntries += ApkSplitEntry(
        fileName = file.name,
        splitName = splitName,
        sha256 = sha256,
        sizeBytes = file.length(),
        nativeAbis = abis.toList(),
        isBase = isBase,
      )
    }

    val requiredSplits = baseInfo.splitNames?.toList().orEmpty()
    val providedSplitNames = splitEntries.mapNotNull { it.splitName }.toSet()
    val missingRequired = requiredSplits.filter { it !in providedSplitNames }

    val activities = baseInfo.activities?.mapNotNull { it.name }.orEmpty()
    val services = baseInfo.services?.mapNotNull { it.name }.orEmpty()
    val receivers = baseInfo.receivers?.mapNotNull { it.name }.orEmpty()
    val providers = baseInfo.providers?.mapNotNull { it.name }.orEmpty()
    val permissions = baseInfo.requestedPermissions?.toList().orEmpty()
    val launchable = activities.firstOrNull()

    val minSdk = appInfo.minSdkVersion
    val targetSdk = appInfo.targetSdkVersion
    val deviceAbis = Build.SUPPORTED_ABIS.toList()
    val abiCompatible = allAbis.isEmpty() || allAbis.any { it in deviceAbis }

    val warnings = mutableListOf<String>()
    if (signerDigests.isEmpty()) {
      warnings += "No signing certificate extracted; verify APK integrity before running."
    }
    if (!abiCompatible) {
      warnings += "APK native ABIs $allAbis do not match device ABIs $deviceAbis."
    }
    if (missingRequired.isNotEmpty()) {
      warnings += "Missing required split APKs: ${missingRequired.joinToString()}."
    }
    if (appInfo.appComponentFactory != null) {
      warnings += "Uses custom AppComponentFactory (${appInfo.appComponentFactory}); compatibility varies."
    }
    if (services.isNotEmpty() || providers.isNotEmpty()) {
      warnings += "Declares ${services.size} Service(s) and ${providers.size} ContentProvider(s) (HOST-MEDIATED / PARTIAL)."
    }

    val compatible = minSdk <= Build.VERSION.SDK_INT && abiCompatible && missingRequired.isEmpty()
    val baseSha = splitEntries.firstOrNull { it.isBase }?.sha256 ?: sha256File(baseFile)

    return ApkInspectionResult(
      packageName = baseInfo.packageName,
      appLabel = appLabel,
      versionName = baseInfo.versionName ?: "0.0",
      versionCode = baseInfo.longVersionCode,
      minSdk = minSdk,
      targetSdk = targetSdk,
      signingCertSha256 = signerDigests,
      primarySignerDigest = signerDigests.firstOrNull() ?: "UNSIGNED",
      detectedAbis = allAbis.toList(),
      nativeLibraries = allNativeLibs.toList(),
      totalSizeBytes = apkFiles.sumOf { it.length() },
      baseApkSha256 = baseSha,
      splits = splitEntries,
      requiredSplitNames = requiredSplits,
      missingRequiredSplits = missingRequired,
      components = ApkComponentSummary(
        applicationClassName = appInfo.className,
        appComponentFactory = appInfo.appComponentFactory,
        launchableActivity = launchable,
        activities = activities,
        services = services,
        receivers = receivers,
        providers = providers,
        requestedPermissions = permissions,
      ),
      compatibleWithAndroid13 = compatible,
      warnings = warnings,
      stagedFiles = apkFiles.map { it.absolutePath },
      iconPngBytes = iconBytes,
    )
  }

  private fun extractSignerSha256(info: PackageInfo): List<String> {
    val signingInfo = info.signingInfo ?: return emptyList()
    val signatures = if (signingInfo.hasMultipleSigners()) {
      signingInfo.apkContentsSigners
    } else {
      signingInfo.signingCertificateHistory
    } ?: return emptyList()
    val digest = MessageDigest.getInstance("SHA-256")
    return signatures.map { sig ->
      digest.reset()
      digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
    }
  }

  private fun scanNativeLibraries(apkFile: File): Pair<Set<String>, Set<String>> {
    val abis = linkedSetOf<String>()
    val libs = linkedSetOf<String>()
    runCatching {
      ZipFile(apkFile).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
          val entry = entries.nextElement()
          val name = entry.name
          if (name.startsWith("lib/") && name.endsWith(".so") && !entry.isDirectory) {
            val parts = name.split("/")
            if (parts.size >= 3) {
              abis += parts[1]
              libs += "${parts[1]}/${parts.last()}"
            }
          }
        }
      }
    }
    return abis to libs
  }

  fun sha256File(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buf = ByteArray(16 * 1024)
      while (true) {
        val read = input.read(buf)
        if (read <= 0) break
        md.update(buf, 0, read)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }

  private fun drawableToPngBytes(drawable: Drawable): ByteArray? {
    val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
      drawable.bitmap
    } else {
      val w = drawable.intrinsicWidth.coerceAtLeast(96)
      val h = drawable.intrinsicHeight.coerceAtLeast(96)
      Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
      }
    }
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    return out.toByteArray()
  }
}
