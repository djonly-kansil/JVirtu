package com.example.registry

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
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
  companion object {
    const val STAGING_FOLDER_NAME = "apk_import_staging"
  }

  fun cleanupStaleStaging() {
    runCatching {
      val root = File(context.cacheDir, STAGING_FOLDER_NAME)
      if (root.exists()) {
        root.walkTopDown().forEach { it.setWritable(true) }
        root.deleteRecursively()
      }
      storageManager.cleanupStaleGuestTransactions()
    }
  }

  fun stageAndInspectUris(
    uris: List<Uri>,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit = {},
    deviceProfileOverride: DeviceSplitProfile? = null,
    deviceSdkInt: Int = Build.VERSION.SDK_INT,
  ): Result<ImportPreview> = runCatching {
    require(uris.isNotEmpty()) { "No APK files selected" }
    val previewId = "prev_${UUID.randomUUID().toString().take(8)}"
    val stagingDir = File(context.cacheDir, "$STAGING_FOLDER_NAME/$previewId").apply { mkdirs() }
    try {
      val copiedInputs =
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
      inspectStagedInputs(
        previewId = previewId,
        stagingDir = stagingDir,
        stagedInputs = copiedInputs,
        existingByPackageName = existingByPackageName,
        onProgress = onProgress,
        deviceProfileOverride = deviceProfileOverride,
        deviceSdkInt = deviceSdkInt,
      )
    } catch (t: Throwable) {
      stagingDir.deleteRecursively()
      throw t
    }
  }

  fun stageAndInspectLocalApks(
    sourceFiles: List<File>,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit = {},
    deviceProfileOverride: DeviceSplitProfile? = null,
    deviceSdkInt: Int = Build.VERSION.SDK_INT,
  ): Result<ImportPreview> = runCatching {
    require(sourceFiles.isNotEmpty()) { "No APK files provided" }
    val previewId = "prev_${UUID.randomUUID().toString().take(8)}"
    val stagingDir = File(context.cacheDir, "$STAGING_FOLDER_NAME/$previewId").apply { mkdirs() }
    try {
      val copiedInputs =
        sourceFiles.mapIndexed { idx, src ->
          require(src.exists() && src.canRead()) { "APK is not readable: ${src.absolutePath}" }
          onProgress(
            ImportProgress(
              stageLabel = "Staging ${src.name} (${idx + 1}/${sourceFiles.size})...",
              fraction = (idx + 0.5f) / (sourceFiles.size + 1f),
            )
          )
          val safeName = src.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
          val tempFile = File(stagingDir, "${idx}_$safeName")
          src.copyTo(tempFile, overwrite = true)
          src.name to tempFile
        }
      inspectStagedInputs(
        previewId = previewId,
        stagingDir = stagingDir,
        stagedInputs = copiedInputs,
        existingByPackageName = existingByPackageName,
        onProgress = onProgress,
        deviceProfileOverride = deviceProfileOverride,
        deviceSdkInt = deviceSdkInt,
      )
    } catch (t: Throwable) {
      stagingDir.deleteRecursively()
      throw t
    }
  }

  private fun inspectStagedInputs(
    previewId: String,
    stagingDir: File,
    stagedInputs: List<Pair<String, File>>,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit,
    deviceProfileOverride: DeviceSplitProfile?,
    deviceSdkInt: Int,
  ): ImportPreview {
    var detectedFormat = "APK"
    val allApks = mutableListOf<Pair<String, File>>()
    var hasContainerArchive = false

    stagedInputs.forEachIndexed { idx, (display, file) ->
      val fmt = ContainerUnpacker.detectFormat(display, file)
      if (fmt != "APK") {
        hasContainerArchive = true
        detectedFormat = fmt
        onProgress(ImportProgress("Unpacking $fmt archive ($display)...", 0.4f))
        val extractDir = File(stagingDir, "container_$idx")
        val unpacked = ContainerUnpacker.extractIfContainer(display, file, extractDir)
        allApks.addAll(unpacked.apkFiles)
        RuntimeLogStore.log(
          level = LogLevel.INFO,
          component = "ContainerUnpacker",
          event = "CONTAINER_UNPACKED",
          detail = "format=$fmt file=$display apks=${unpacked.apkFiles.size} pkgHint=${unpacked.hints.packageNameHint}",
        )
      } else {
        allApks += display to file
      }
    }

    val splitProfile = deviceProfileOverride ?: currentDeviceSplitProfile()
    return buildPreviewFromStagedFiles(
      previewId = previewId,
      stagingDir = stagingDir,
      stagedFiles = allApks,
      containerFormat = detectedFormat,
      filterContainerSplits = hasContainerArchive,
      deviceProfile = splitProfile,
      deviceSdkInt = deviceSdkInt,
      existingByPackageName = existingByPackageName,
      onProgress = onProgress,
    )
  }

  private fun buildPreviewFromStagedFiles(
    previewId: String,
    stagingDir: File,
    stagedFiles: List<Pair<String, File>>,
    containerFormat: String,
    filterContainerSplits: Boolean,
    deviceProfile: DeviceSplitProfile,
    deviceSdkInt: Int,
    existingByPackageName: (String) -> VirtualPackageRecord?,
    onProgress: (ImportProgress) -> Unit,
  ): ImportPreview {
    onProgress(ImportProgress("Verifying APK signatures & manifests...", 0.7f))
    val allScans = stagedFiles.map { (display, file) -> inspectSingleApk(display, file) }

    val splitSelection =
      DeviceSplitSelector.selectForDevice(
        scans = allScans,
        profile = deviceProfile,
        filterContainerSplits = filterContainerSplits,
      )
    val scans = splitSelection.selectedScans

    onProgress(ImportProgress("Evaluating signer policy, splits & ABIs...", 0.9f))
    val primaryPkgName =
      scans.firstOrNull { it.splitName.isNullOrBlank() }?.packageName ?: scans.first().packageName
    val evaluation =
      ImportValidator.evaluateImport(
        scans = scans,
        existingPackage = existingByPackageName(primaryPkgName),
        deviceSdkInt = deviceSdkInt,
        deviceSupportedAbis = deviceProfile.supportedAbis,
        processIs64Bit = deviceProfile.processIs64Bit,
        containerFormat = containerFormat,
        skippedSplits = splitSelection.skippedDescriptions,
      )

    val base = evaluation.baseScan
    val baseVerif = base.resolvedVerification()
    val splitParts =
      evaluation.splitScans.map { s ->
        val sv = s.resolvedVerification()
        SplitApkPart(
          displayName = s.displayName,
          splitName = s.splitName.orEmpty(),
          configForSplit = s.configForSplit,
          isFeatureSplit = s.isFeatureSplit,
          apkSha256 = s.apkSha256,
          sizeBytes = s.sizeBytes,
          abis = s.abis,
          splitTypes = s.splitTypes,
          signerSha256s = sv.signerSha256s,
          signatureSchemes = sv.schemesVerified,
          stagedFilePath = s.stagedFilePath,
        )
      }

    RuntimeLogStore.log(
      level =
        when (evaluation.diagnosticReport.overallStatus) {
          DiagnosticStatus.REJECTED -> LogLevel.ERROR
          DiagnosticStatus.MIXED_SIGNERS -> LogLevel.WARN
          DiagnosticStatus.VERIFIED -> LogLevel.INFO
        },
      packageId = evaluation.virtualPackageId,
      component = "ApkInspector",
      event = "INSPECTION_${evaluation.diagnosticReport.overallStatus.name}",
      detail =
        "pkg=${base.packageName} format=$containerFormat conflict=${evaluation.conflictStatus.name} " +
          "files=${evaluation.diagnosticReport.entries.size}",
    )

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
      applicationThemeResId = base.applicationThemeResId,
      activityThemes = base.activityThemes,
      declaredServices = base.declaredServices,
      declaredReceivers = base.declaredReceivers,
      declaredProviders = base.declaredProviders,
      signerDigests = baseVerif.signerSha256s.ifEmpty { base.signerDigests },
      baseSignerCertsDerBase64 = baseVerif.signerCertsDerBase64,
      baseSigningLineage = baseVerif.lineageNodes,
      signatureSchemes = baseVerif.schemesVerified,
      combinedAbis = evaluation.combinedAbis,
      requestedPermissions = base.requestedPermissions,
      baseApkSha256 = base.apkSha256,
      baseApkSizeBytes = base.sizeBytes,
      baseStagedPath = base.stagedFilePath,
      splits = splitParts,
      skippedSplits = splitSelection.skippedDescriptions,
      containerFormat = containerFormat,
      conflictStatus = evaluation.conflictStatus,
      diagnosticReport = evaluation.diagnosticReport,
      mixedSignersConfirmed = false,
      existingPackage = existingByPackageName(primaryPkgName),
      warnings = evaluation.warnings,
      blockingReasons = evaluation.blockingReasons,
      stagingDirPath = stagingDir.absolutePath,
    )
  }

  /**
   * Commits base + all selected splits + registry DB persistence in a single atomic transaction.
   * Failure at any stage (including persistence callback) rolls back disk changes completely.
   */
  fun commitImport(
    preview: ImportPreview,
    onPersistRecord: (VirtualPackageRecord) -> Unit = {},
  ): Result<VirtualPackageRecord> = runCatching {
    require(preview.canCommit) {
      if (preview.isMixedSigners && !preview.mixedSignersConfirmed) {
        "Explicit mixed-signer confirmation is required for this install."
      } else {
        preview.blockingReasons.firstOrNull() ?: "Import blocked (${preview.conflictStatus.name})"
      }
    }

    val stagedBase = File(preview.baseStagedPath)
    require(stagedBase.exists()) { "Staged base APK no longer exists; please re-select files." }

    val pkgRoot = storageManager.guestPackageRoot(preview.virtualPackageId)
    val txId = UUID.randomUUID().toString().take(8)
    val liveApkDir = File(pkgRoot, "apk")
    val stagingTxDir = File(pkgRoot, "apk_staging_$txId").apply { mkdirs() }
    val backupTxDir = File(pkgRoot, "apk_backup_$txId")

    var swappedToLive = false
    try {
      // 1. Copy base + splits into private transaction staging dir
      val stagedTargetBase = storageManager.resolveChildSafe(stagingTxDir, "base.apk")
      stagedBase.copyTo(stagedTargetBase, overwrite = true)
      stagedTargetBase.setReadOnly()

      val stagedSplitsSubdir = storageManager.resolveChildSafe(stagingTxDir, "splits").apply { mkdirs() }
      val committedSplitPaths = mutableListOf<String>()
      val finalSplitsDir = storageManager.guestSplitsDir(preview.virtualPackageId)

      preview.splits.forEach { split ->
        val stagedSplitSrc = File(split.stagedFilePath)
        require(stagedSplitSrc.exists()) { "Staged split missing: ${split.displayName}" }
        val safeSplitFileName = "${split.splitName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk"
        val txSplitDest = storageManager.resolveChildSafe(stagedSplitsSubdir, safeSplitFileName)
        stagedSplitSrc.copyTo(txSplitDest, overwrite = true)
        txSplitDest.setReadOnly()
        committedSplitPaths += File(finalSplitsDir, safeSplitFileName).absolutePath
      }

      // 2. Move existing live apk dir aside for rollback safety
      if (liveApkDir.exists()) {
        liveApkDir.walkTopDown().forEach { it.setWritable(true) }
        check(liveApkDir.renameTo(backupTxDir)) { "Failed to prepare backup for atomic swap" }
      }

      // 3. Atomically promote transaction staging dir -> live apk dir
      if (!stagingTxDir.renameTo(liveApkDir)) {
        stagingTxDir.copyRecursively(liveApkDir, overwrite = true)
        stagingTxDir.walkTopDown().forEach { it.setWritable(true) }
        stagingTxDir.deleteRecursively()
      }
      swappedToLive = true

      val finalBaseFile = storageManager.resolveChildSafe(liveApkDir, "base.apk")
      finalBaseFile.setReadOnly()
      committedSplitPaths.forEach { File(it).setReadOnly() }

      val now = System.currentTimeMillis()
      val notes =
        buildList {
          if (preview.splits.isNotEmpty()) {
            add("Splits: ${preview.splits.size} (${preview.splits.joinToString { it.splitName }})")
          }
          if (preview.isMixedSigners) {
            add("MIXED_SIGNERS_CONFIRMED: user explicitly approved differing split signer(s)")
          }
          if (preview.warnings.isNotEmpty()) addAll(preview.warnings)
        }

      val splitDeps =
        preview.splits
          .mapNotNull { s -> s.configForSplit?.takeIf { it.isNotBlank() }?.let { s.splitName to it } }
          .toMap()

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
          applicationThemeResId = preview.applicationThemeResId,
          activityThemes = preview.activityThemes,
          declaredServices = preview.declaredServices,
          declaredReceivers = preview.declaredReceivers,
          declaredProviders = preview.declaredProviders,
          signerDigests = preview.signerDigests,
          baseSignerCertsDerBase64 = preview.baseSignerCertsDerBase64,
          baseSigningLineage = preview.baseSigningLineage,
          mixedSigners = preview.isMixedSigners,
          signatureSchemes = preview.signatureSchemes,
          supportedAbisInApk = preview.combinedAbis,
          apkSha256 = preview.baseApkSha256,
          apkSizeBytes = preview.baseApkSizeBytes,
          baseApkPath = finalBaseFile.absolutePath,
          splitNames = preview.splits.map { it.splitName },
          splitApkPaths = committedSplitPaths,
          splitDependencies = splitDeps,
          requestedPermissions = preview.requestedPermissions,
          compatibilityNotes = notes,
          importedAtMillis = preview.existingPackage?.importedAtMillis ?: now,
          updatedAtMillis = now,
        )

      // 4. Persist DB record inside transaction before deleting backup
      onPersistRecord(record)

      if (backupTxDir.exists()) {
        backupTxDir.walkTopDown().forEach { it.setWritable(true) }
        backupTxDir.deleteRecursively()
      }

      RuntimeLogStore.log(
        level = if (record.mixedSigners) LogLevel.WARN else LogLevel.INFO,
        packageId = record.virtualPackageId,
        component = "ApkInspector",
        event = "APK_COMMITTED_${preview.conflictStatus.name}",
        detail =
          "pkg=${record.packageName} ver=${record.versionName}(${record.versionCode}) " +
            "mixedSigners=${record.mixedSigners} splits=${record.splitNames} abis=${record.supportedAbisInApk}",
      )
      record
    } catch (t: Throwable) {
      if (swappedToLive && liveApkDir.exists()) {
        liveApkDir.walkTopDown().forEach { it.setWritable(true) }
        liveApkDir.deleteRecursively()
      }
      if (backupTxDir.exists()) {
        backupTxDir.renameTo(liveApkDir)
        liveApkDir.walkTopDown().filter { it.isFile }.forEach { it.setReadOnly() }
      }
      if (stagingTxDir.exists()) {
        stagingTxDir.walkTopDown().forEach { it.setWritable(true) }
        stagingTxDir.deleteRecursively()
      }
      throw t
    } finally {
      runCatching { File(preview.stagingDirPath).deleteRecursively() }
    }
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
    if (!isSplit) {
      require(hasDex) { "Invalid base APK ($displayName): no classes.dex found" }
    }

    // Independent apksig verification on staged copy (never trust getPackageArchiveInfo for signatures)
    val verification = ApkSignatureVerifier.verify(apkFile)
    val fileSha256 = sha256File(apkFile)

    RuntimeLogStore.log(
      level = if (verification.isVerified) LogLevel.INFO else LogLevel.WARN,
      component = "ApkSignatureVerifier",
      event = if (isSplit) "SPLIT_VERIFIED" else "BASE_VERIFIED",
      detail =
        "file=$displayName split=${axml.splitName ?: "-"} fileSha256=${fileSha256.take(16)}... " +
          "verified=${verification.isVerified} schemes=${verification.schemesVerified} " +
          "signerSha256=${verification.signerSha256s.firstOrNull()?.take(16) ?: "NONE"}... " +
          "lineage=${verification.lineageSummary} " +
          "errors=${verification.errors} warnings=${verification.warnings}",
    )

    val pkgInfo = readPackageArchiveInfoMetadataOnly(apkFile)
    val packageName =
      axml.packageName
        ?: pkgInfo?.packageName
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
      axml.versionCode
        ?: if (pkgInfo != null) {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
          else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        } else {
          0L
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

    val axmlProvidersByClass = axml.declaredProviders.associateBy { it.className }
    val providers =
      buildList {
        val seen = hashSetOf<String>()
        pkgInfo?.providers?.forEach { info ->
          val cls = AxmlManifestParser.resolveClassName(packageName, info.name) ?: return@forEach
          seen += cls
          val axmlProv = axmlProvidersByClass[cls]
          val auths =
            info.authority
              ?.split(';')
              ?.map { it.trim() }
              ?.filter { it.isNotEmpty() }
              ?.ifEmpty { axmlProv?.authorities.orEmpty() }
              ?: axmlProv?.authorities.orEmpty()

          val metaXml = linkedMapOf<String, Int>()
          val metaStr = linkedMapOf<String, String>()
          axmlProv?.let {
            metaXml.putAll(it.metaDataXmlResources)
            metaStr.putAll(it.metaDataStrings)
          }
          info.metaData?.let { bundle ->
            @Suppress("DEPRECATION")
            bundle.keySet().forEach { key ->
              val v = bundle.get(key)
              if (v is Int && v != 0) metaXml.putIfAbsent(key, v)
              else if (v is String) metaStr.putIfAbsent(key, v)
            }
          }

          add(
            VirtualProviderEntry(
              className = cls,
              authorities = auths,
              exported = info.exported,
              grantUriPermissions = info.grantUriPermissions || (axmlProv?.grantUriPermissions == true),
              metaDataXmlResources = metaXml,
              metaDataStrings = metaStr,
            )
          )
        }
        axml.declaredProviders.forEach { axmlProv ->
          if (axmlProv.className !in seen) add(axmlProv)
        }
      }

    val appThemeResId = (appInfo?.theme ?: 0).takeIf { it != 0 } ?: axml.applicationThemeResId
    val activityThemes =
      buildMap {
        putAll(axml.activityThemes)
        pkgInfo?.activities?.forEach { info ->
          val cls = AxmlManifestParser.resolveClassName(packageName, info.name) ?: return@forEach
          if (info.theme != 0) put(cls, info.theme)
        }
      }

    val launcher = axml.launchActivityClassName ?: activities.firstOrNull()
    val appClass =
      AxmlManifestParser.resolveClassName(packageName, appInfo?.className) ?: axml.applicationClassName

    val signerDigests =
      verification.signerSha256s.ifEmpty {
        listOf(if (verification.isVerified) "NO_SIGNER_CERT" else "VERIFICATION_FAILED")
      }

    return SingleApkScan(
      displayName = displayName,
      packageName = packageName,
      label = label,
      versionCode = versionCode,
      versionName = axml.versionName ?: pkgInfo?.versionName ?: "unknown",
      minSdk = axml.minSdkVersion ?: appInfo?.minSdkVersion ?: 1,
      targetSdk = axml.targetSdkVersion ?: appInfo?.targetSdkVersion ?: 1,
      applicationClassName = appClass,
      appComponentFactoryClassName = axml.appComponentFactoryClassName,
      launchActivityClassName = launcher,
      declaredActivities = activities,
      activityLaunchModes = launchModes,
      applicationThemeResId = appThemeResId,
      activityThemes = activityThemes,
      declaredServices = services,
      declaredReceivers = receivers,
      declaredProviders = providers,
      signerDigests = signerDigests,
      abis = if (abis.isEmpty()) listOf("noarch (pure DEX)") else abis.toList(),
      splitName = axml.splitName,
      configForSplit = axml.configForSplit,
      isFeatureSplit = axml.isFeatureSplit,
      isSplitRequired = axml.isSplitRequired,
      requiredSplitTypes = axml.requiredSplitTypes,
      splitTypes = axml.splitTypes,
      usesSplits = axml.usesSplits,
      requestedPermissions = axml.requestedPermissions,
      apkSha256 = fileSha256,
      sizeBytes = apkFile.length(),
      stagedFilePath = apkFile.absolutePath,
      verification = verification,
    )
  }

  private fun currentDeviceSplitProfile(): DeviceSplitProfile {
    val locales =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val list = context.resources.configuration.locales
        (0 until list.size()).map { list.get(it).language }.filter { it.isNotBlank() }
      } else {
        @Suppress("DEPRECATION")
        listOfNotNull(context.resources.configuration.locale?.language?.takeIf { it.isNotBlank() })
      }
    return DeviceSplitProfile(
      supportedAbis = Build.SUPPORTED_ABIS.toList(),
      processIs64Bit = runCatching { Process.is64Bit() }.getOrDefault(true),
      densityDpi = context.resources.displayMetrics.densityDpi,
      languageTags = locales.ifEmpty { listOf("en") },
    )
  }

  private fun queryDisplayName(uri: Uri): String? =
    runCatching {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
      }
    }.getOrNull()

  private fun readPackageArchiveInfoMetadataOnly(apkFile: File): PackageInfo? {
    val flags =
      PackageManager.GET_ACTIVITIES or
        PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or
        PackageManager.GET_PROVIDERS or
        PackageManager.GET_META_DATA
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageArchiveInfo(
          apkFile.absolutePath,
          PackageManager.PackageInfoFlags.of(flags.toLong()),
        )
      } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
      }
    }.getOrNull()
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
