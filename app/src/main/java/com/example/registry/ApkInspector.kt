package com.example.registry

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

class ApkInspector(
  private val context: Context,
  private val storageManager: VirtualStorageManager,
) {

  fun stageAndInspectUris(
    uris: List<Uri>,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit = {},
  ): Result<ImportPreview> = runCatching {
    require(uris.isNotEmpty()) { "No APK files selected" }
    val previewId = "prev_${UUID.randomUUID().toString().take(8)}"
    val stagingDir = File(context.cacheDir, "apk_import_staging/$previewId").apply { mkdirs() }
    try {
      val stagedFiles =
        uris.mapIndexed { idx, uri ->
          val display = queryDisplayName(uri) ?: "selected_${idx + 1}.apk"
          onProgress(
            ImportProgress(
              stageLabel = "Copying $display (${idx + 1}/${uris.size})...",
              fraction = (idx + 0.5f) / (uris.size + 1f),
            )
          )
          val safeName = display.replace(Regex("[^a-zA-Z0-9._-]"), "_")
          val tempFile = File(stagingDir, "${idx}_$safeName")
          context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { out -> input.copyTo(out) }
          } ?: error("Cannot open SAF stream for $display")
          display to tempFile
        }
      buildPreviewFromStagedFiles(previewId, stagingDir, stagedFiles, existingByPackageName, onProgress)
    } catch (t: Throwable) {
      stagingDir.deleteRecursively()
      throw t
    }
  }

  fun stageAndInspectLocalApks(
    sourceFiles: List<File>,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit = {},
  ): Result<ImportPreview> = runCatching {
    require(sourceFiles.isNotEmpty()) { "No APK files provided" }
    val previewId = "prev_${UUID.randomUUID().toString().take(8)}"
    val stagingDir = File(context.cacheDir, "apk_import_staging/$previewId").apply { mkdirs() }
    try {
      val stagedFiles =
        sourceFiles.mapIndexed { idx, src ->
          require(src.exists() && src.canRead()) { "APK is not readable: ${src.absolutePath}" }
          onProgress(
            ImportProgress(
              stageLabel = "Staging ${src.name} (${idx + 1}/${sourceFiles.size})...",
              fraction = (idx + 0.5f) / (sourceFiles.size + 1f),
            )
          )
          val tempFile = File(stagingDir, "${idx}_${src.name}")
          src.copyTo(tempFile, overwrite = true)
          src.name to tempFile
        }
      buildPreviewFromStagedFiles(previewId, stagingDir, stagedFiles, existingByPackageName, onProgress)
    } catch (t: Throwable) {
      stagingDir.deleteRecursively()
      throw t
    }
  }

  private fun buildPreviewFromStagedFiles(
    previewId: String,
    stagingDir: File,
    stagedFiles: List<Pair<String, File>>,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit,
  ): ImportPreview {
    onProgress(ImportProgress("Inspecting APK manifests & signatures...", 0.75f))
    val scans = stagedFiles.map { (display, file) -> inspectSingleApk(display, file) }

    onProgress(ImportProgress("Validating splits, ABIs & conflicts...", 0.9f))
    val primaryPkgName = scans.firstOrNull { it.splitName.isNullOrBlank() }?.packageName ?: scans.first().packageName
    val evaluation =
      ImportValidator.evaluateImport(
        scans = scans,
        existingPackage = existingByPackageName(primaryPkgName),
        deviceSdkInt = Build.VERSION.SDK_INT,
        deviceSupportedAbis = Build.SUPPORTED_ABIS.toList(),
      )

    val base = evaluation.baseScan
    val splitParts =
      evaluation.splitScans.map { s ->
        SplitApkPart(
          displayName = s.displayName,
          splitName = s.splitName.orEmpty(),
          apkSha256 = s.apkSha256,
          sizeBytes = s.sizeBytes,
          abis = s.abis,
          splitTypes = s.splitTypes,
          stagedFilePath = s.stagedFilePath,
        )
      }

    onProgress(ImportProgress("Inspection complete", 1f))
    return ImportPreview(
      previewId = previewId,
      virtualPackageId = evaluation.virtualPackageId,
      packageName = base.packageName,
      label = base.label,
      versionCode = base.versionCode,
      versionName = base.versionName,
      minSdk = base.minSdk,
      targetSdk = base.targetSdk,
      applicationClassName = base.applicationClassName,
      appComponentFactoryClassName = base.appComponentFactoryClassName,
      launchActivityClassName = base.launchActivityClassName,
      declaredActivities = base.declaredActivities,
      activityLaunchModes = base.activityLaunchModes,
      declaredServices = base.declaredServices,
      declaredReceivers = base.declaredReceivers,
      declaredProviders = base.declaredProviders,
      signerDigests = base.signerDigests,
      combinedAbis = evaluation.combinedAbis,
      requestedPermissions = base.requestedPermissions,
      baseApkSha256 = base.apkSha256,
      baseApkSizeBytes = base.sizeBytes,
      baseStagedPath = base.stagedFilePath,
      splits = splitParts,
      conflictStatus = evaluation.conflictStatus,
      existingPackage = existingByPackageName(primaryPkgName),
      warnings = evaluation.warnings,
      blockingReasons = evaluation.blockingReasons,
      stagingDirPath = stagingDir.absolutePath,
    )
  }

  fun commitImport(preview: ImportPreview): Result<VirtualPackageRecord> = runCatching {
    require(preview.canCommit) {
      preview.blockingReasons.firstOrNull() ?: "Import blocked (${preview.conflictStatus.name})"
    }

    val apkDir = storageManager.guestApkDir(preview.virtualPackageId)
    val splitsDir = storageManager.guestSplitsDir(preview.virtualPackageId)
    val stagedBase = File(preview.baseStagedPath)
    require(stagedBase.exists()) { "Staged base APK no longer exists; please re-select files." }

    val targetBase = storageManager.resolveChildSafe(apkDir, "base.apk")
    val backupBase = storageManager.resolveChildSafe(apkDir, "base.apk.bak")
    if (targetBase.exists()) {
      targetBase.setWritable(true)
      targetBase.copyTo(backupBase, overwrite = true)
      targetBase.delete()
    }

    val committedSplitPaths = mutableListOf<String>()
    try {
      stagedBase.copyTo(targetBase, overwrite = true)
      targetBase.setReadOnly()

      // Refresh split APKs directory cleanly
      if (splitsDir.exists()) {
        splitsDir.walkTopDown().forEach { it.setWritable(true) }
        splitsDir.deleteRecursively()
      }
      splitsDir.mkdirs()

      preview.splits.forEach { split ->
        val safeSplitFileName = "${split.splitName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk"
        val destSplit = storageManager.resolveChildSafe(splitsDir, safeSplitFileName)
        File(split.stagedFilePath).copyTo(destSplit, overwrite = true)
        destSplit.setReadOnly()
        committedSplitPaths += destSplit.absolutePath
      }

      backupBase.delete()
    } catch (t: Throwable) {
      // Roll back previous base.apk if staging copy failed mid-way
      if (backupBase.exists()) {
        targetBase.setWritable(true)
        targetBase.delete()
        backupBase.renameTo(targetBase)
        targetBase.setReadOnly()
      }
      throw t
    } finally {
      File(preview.stagingDirPath).deleteRecursively()
    }

    val now = System.currentTimeMillis()
    val notes =
      buildList {
        if (preview.splits.isNotEmpty()) add("Splits: ${preview.splits.size} (${preview.splits.joinToString { it.splitName }})")
        if (preview.warnings.isNotEmpty()) addAll(preview.warnings)
      }

    val record =
      VirtualPackageRecord(
        virtualPackageId = preview.virtualPackageId,
        packageName = preview.packageName,
        label = preview.label,
        versionCode = preview.versionCode,
        versionName = preview.versionName,
        minSdk = preview.minSdk,
        targetSdk = preview.targetSdk,
        applicationClassName = preview.applicationClassName,
        appComponentFactoryClassName = preview.appComponentFactoryClassName,
        launchActivityClassName = preview.launchActivityClassName,
        declaredActivities = preview.declaredActivities,
        activityLaunchModes = preview.activityLaunchModes,
        declaredServices = preview.declaredServices,
        declaredReceivers = preview.declaredReceivers,
        declaredProviders = preview.declaredProviders,
        signerDigests = preview.signerDigests,
        supportedAbisInApk = preview.combinedAbis,
        apkSha256 = preview.baseApkSha256,
        apkSizeBytes = preview.baseApkSizeBytes,
        baseApkPath = targetBase.absolutePath,
        splitNames = preview.splits.map { it.splitName },
        splitApkPaths = committedSplitPaths,
        requestedPermissions = preview.requestedPermissions,
        compatibilityNotes = notes,
        importedAtMillis = preview.existingPackage?.importedAtMillis ?: now,
        updatedAtMillis = now,
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = record.virtualPackageId,
      component = "ApkInspector",
      event = "APK_COMMITTED_${preview.conflictStatus.name}",
      detail =
        "pkg=${record.packageName} ver=${record.versionName}(${record.versionCode}) " +
          "splits=${record.splitNames} abis=${record.supportedAbisInApk}",
    )
    record
  }

  fun discardPreview(preview: ImportPreview) {
    runCatching { File(preview.stagingDirPath).deleteRecursively() }
  }

  fun inspectSingleApk(displayName: String, apkFile: File): SingleApkScan {
    require(apkFile.exists() && apkFile.length() > 0) { "APK file missing or empty: $displayName" }

    var hasDex = false
    var axmlBytes: ByteArray? = null
    val abis = sortedSetOf<String>()

    ZipFile(apkFile).use { zip ->
      val manifestEntry =
        zip.getEntry("AndroidManifest.xml")
          ?: error("Invalid APK ($displayName): missing AndroidManifest.xml")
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

    val axml = AxmlManifestParser.parse(axmlBytes!!)
    val isSplit = !axml.splitName.isNullOrBlank()
    // Note: config splits (ABI/density/language) do not contain classes.dex; only base APKs require DEX.
    if (!isSplit) {
      require(hasDex) { "Invalid base APK ($displayName): no classes.dex found" }
    }

    val pkgInfo = readPackageArchiveInfo(apkFile)
    val packageName =
      pkgInfo?.packageName
        ?: axml.packageName
        ?: error("Missing packageName in $displayName")

    val appInfo =
      pkgInfo?.applicationInfo?.apply {
        sourceDir = apkFile.absolutePath
        publicSourceDir = apkFile.absolutePath
      }

    val label =
      if (!isSplit) {
        runCatching {
          if (appInfo != null) {
            context.packageManager.getResourcesForApplication(appInfo).let { res ->
              if (appInfo.labelRes != 0) res.getString(appInfo.labelRes) else null
            } ?: appInfo.nonLocalizedLabel?.toString()
          } else {
            null
          }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName
      } else {
        axml.splitName ?: displayName
      }

    val versionCode =
      if (pkgInfo != null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
        else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
      } else {
        axml.versionCode ?: 0L
      }

    val activities =
      pkgInfo?.activities?.mapNotNull {
        AxmlManifestParser.resolveClassName(packageName, it.name)
      }?.ifEmpty { axml.activityLaunchModes.keys.toList() }
        ?: axml.activityLaunchModes.keys.toList()

    val launchModes =
      buildMap {
        putAll(axml.activityLaunchModes)
        pkgInfo?.activities?.forEach { info ->
          AxmlManifestParser.resolveClassName(packageName, info.name)?.let { cls ->
            put(cls, info.launchMode)
          }
        }
      }

    val services =
      pkgInfo?.services?.mapNotNull { info ->
        AxmlManifestParser.resolveClassName(packageName, info.name)?.let { cls ->
          VirtualServiceEntry(
            className = cls,
            exported = info.exported,
            foregroundServiceType = null,
          )
        }
      }?.ifEmpty { axml.declaredServices }
        ?: axml.declaredServices

    val receivers =
      axml.declaredReceivers.ifEmpty {
        pkgInfo?.receivers?.mapNotNull { info ->
          AxmlManifestParser.resolveClassName(packageName, info.name)?.let { cls ->
            VirtualReceiverEntry(className = cls, exported = info.exported)
          }
        } ?: emptyList()
      }

    val providers =
      pkgInfo?.providers?.mapNotNull { info ->
        AxmlManifestParser.resolveClassName(packageName, info.name)?.let { cls ->
          val auths =
            info.authority
              ?.split(';')
              ?.map { it.trim() }
              ?.filter { it.isNotEmpty() }
              ?: emptyList()
          VirtualProviderEntry(className = cls, authorities = auths, exported = info.exported)
        }
      }?.ifEmpty { axml.declaredProviders }
        ?: axml.declaredProviders

    val launcher = axml.launchActivityClassName ?: activities.firstOrNull()
    val appClass = AxmlManifestParser.resolveClassName(packageName, appInfo?.className) ?: axml.applicationClassName
    val signerDigests = if (pkgInfo != null) extractSignerDigests(pkgInfo) else listOf("UNREADABLE_SPLIT_SIGNER")

    return SingleApkScan(
      displayName = displayName,
      packageName = packageName,
      label = label,
      versionCode = versionCode,
      versionName = pkgInfo?.versionName ?: axml.versionName ?: "unknown",
      minSdk = appInfo?.minSdkVersion ?: axml.minSdkVersion ?: 1,
      targetSdk = appInfo?.targetSdkVersion ?: axml.targetSdkVersion ?: 1,
      applicationClassName = appClass,
      appComponentFactoryClassName = axml.appComponentFactoryClassName,
      launchActivityClassName = launcher,
      declaredActivities = activities,
      activityLaunchModes = launchModes,
      declaredServices = services,
      declaredReceivers = receivers,
      declaredProviders = providers,
      signerDigests = signerDigests,
      abis = if (abis.isEmpty()) listOf("noarch (pure DEX)") else abis.toList(),
      splitName = axml.splitName,
      isSplitRequired = axml.isSplitRequired,
      requiredSplitTypes = axml.requiredSplitTypes,
      splitTypes = axml.splitTypes,
      usesSplits = axml.usesSplits,
      requestedPermissions = axml.requestedPermissions,
      apkSha256 = sha256File(apkFile),
      sizeBytes = apkFile.length(),
      stagedFilePath = apkFile.absolutePath,
    )
  }

  private fun queryDisplayName(uri: Uri): String? =
    runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
      }
    }.getOrNull()

  private fun readPackageArchiveInfo(apkFile: File): PackageInfo? {
    val flags =
      PackageManager.GET_ACTIVITIES or
        PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or
        PackageManager.GET_PROVIDERS or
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
