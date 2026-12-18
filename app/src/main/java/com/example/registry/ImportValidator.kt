package com.example.registry

import java.security.MessageDigest

data class SingleApkScan(
  val displayName: String,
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
  val activityLaunchModes: Map<String, Int> = emptyMap(),
  val applicationThemeResId: Int = 0,
  val activityThemes: Map<String, Int> = emptyMap(),
  val declaredServices: List<VirtualServiceEntry> = emptyList(),
  val declaredReceivers: List<VirtualReceiverEntry> = emptyList(),
  val declaredProviders: List<VirtualProviderEntry> = emptyList(),
  val signerDigests: List<String>,
  val abis: List<String>,
  val splitName: String?,
  val isSplitRequired: Boolean,
  val requiredSplitTypes: List<String>,
  val splitTypes: List<String>,
  val usesSplits: List<String>,
  val requestedPermissions: List<String>,
  val apkSha256: String,
  val sizeBytes: Long,
  val stagedFilePath: String,
  val configForSplit: String? = null,
  val isFeatureSplit: Boolean = false,
  val verification: ApkVerificationInfo? = null,
) {
  fun resolvedVerification(): ApkVerificationInfo =
    verification
      ?: ApkVerificationInfo(
        isVerified = signerDigests.isNotEmpty() &&
          signerDigests.none { it == "UNSIGNED_OR_UNREADABLE" || it == "UNREADABLE_SPLIT_SIGNER" },
        schemesVerified = if (signerDigests.isNotEmpty()) listOf("v2") else emptyList(),
        signerSha256s = signerDigests,
        signerCertsDerBase64 = emptyList(),
        lineageNodes = emptyList(),
        lineageSummary = "None",
        errors = emptyList(),
        warnings = emptyList(),
      )
}

data class ValidationEvaluation(
  val virtualPackageId: String,
  val baseScan: SingleApkScan,
  val splitScans: List<SingleApkScan>,
  val combinedAbis: List<String>,
  val conflictStatus: ImportConflictStatus,
  val warnings: List<String>,
  val blockingReasons: List<String>,
  val diagnosticReport: DiagnosticReport,
)

object ImportValidator {

  fun deriveVirtualPackageId(packageName: String): String {
    val sanitized = packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    val hash =
      MessageDigest.getInstance("SHA-256")
        .digest(packageName.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(8)
    return "${sanitized}_$hash"
  }

  fun evaluateImport(
    scans: List<SingleApkScan>,
    existingPackage: VirtualPackageRecord?,
    deviceSdkInt: Int,
    deviceSupportedAbis: List<String>,
    processIs64Bit: Boolean = true,
    containerFormat: String = "APK",
    skippedSplits: List<String> = emptyList(),
  ): ValidationEvaluation {
    require(scans.isNotEmpty()) { "No APK files selected" }

    val baseCandidates = scans.filter { it.splitName.isNullOrBlank() }
    val splitCandidates = scans.filter { !it.splitName.isNullOrBlank() }
    val baseScan = baseCandidates.firstOrNull() ?: scans.first()
    val baseVerif = baseScan.resolvedVerification()

    val warnings = mutableListOf<String>()
    val blocking = mutableListOf<String>()
    val entries = mutableListOf<ApkDiagnosticEntry>()
    var forcedBlockingStatus: ImportConflictStatus? = null
    var hasMixedSigners = false

    if (baseCandidates.isEmpty()) {
      blocking += "Missing base APK: all selected files are split APKs."
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    } else if (baseCandidates.size > 1) {
      blocking += "Multiple base APKs selected (${baseCandidates.size}). Select 1 base APK plus optional splits."
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    }

    // Evaluate base APK entry
    val baseEntryStatus: DiagnosticStatus
    val baseReason: DiagnosticReasonCode
    val baseDetail: String
    val baseSolution: String
    if (baseCandidates.isEmpty()) {
      baseEntryStatus = DiagnosticStatus.REJECTED
      baseReason = DiagnosticReasonCode.MISSING_BASE_APK
      baseDetail = "No base APK present in selection."
      baseSolution = "Include the base APK together with its split APKs or container archive."
    } else if (!baseVerif.isVerified) {
      baseEntryStatus = DiagnosticStatus.REJECTED
      baseReason = DiagnosticReasonCode.INTEGRITY_FAILED
      baseDetail =
        "Base APK signature verification failed: " +
          (baseVerif.errors.firstOrNull() ?: "No valid v1/v2/v3/v3.1 signature")
      baseSolution = "Re-download the original unmodified base APK; corrupted or tampered APKs cannot be installed."
      blocking += baseDetail
      forcedBlockingStatus = ImportConflictStatus.SIGNATURE_MISMATCH
    } else if (baseCandidates.size > 1) {
      baseEntryStatus = DiagnosticStatus.REJECTED
      baseReason = DiagnosticReasonCode.MULTIPLE_BASE_APKS
      baseDetail = "Multiple base APKs (${baseCandidates.size}) found in a single import."
      baseSolution = "Select only one base APK along with its splits."
    } else {
      baseEntryStatus = DiagnosticStatus.VERIFIED
      baseReason = DiagnosticReasonCode.OK
      baseDetail = "Verified base APK (${baseVerif.schemesVerified.joinToString("/").ifEmpty { "signed" }})."
      baseSolution = "None"
    }

    if (baseCandidates.isNotEmpty()) {
      entries +=
        ApkDiagnosticEntry(
          fileName = baseScan.displayName,
          role = ApkRole.BASE,
          splitName = null,
          configForSplit = null,
          fileSha256 = baseScan.apkSha256,
          sizeBytes = baseScan.sizeBytes,
          signatureSchemes = baseVerif.schemesVerified,
          signerSha256s = baseVerif.signerSha256s,
          lineageSummary = baseVerif.lineageSummary,
          status = baseEntryStatus,
          reasonCode = baseReason,
          detail = baseDetail,
          solution = baseSolution,
          verifierErrors = baseVerif.errors,
          verifierWarnings = baseVerif.warnings,
        )
    }

    val seenSplitNames = hashSetOf<String>()
    val providedSplitNames = splitCandidates.mapNotNull { it.splitName }.toSet()

    splitCandidates.forEach { split ->
      val splitVerif = split.resolvedVerification()
      val splitName = split.splitName.orEmpty()
      val isDuplicate = !seenSplitNames.add(splitName)

      var entryStatus = DiagnosticStatus.VERIFIED
      var reasonCode = DiagnosticReasonCode.OK
      var detail = "Verified split '$splitName'."
      var solution = "None"

      if (!splitVerif.isVerified) {
        entryStatus = DiagnosticStatus.REJECTED
        reasonCode = DiagnosticReasonCode.INTEGRITY_FAILED
        detail =
          "Split '$splitName' signature integrity failed: " +
            (splitVerif.errors.firstOrNull() ?: "Invalid or tampered signature")
        solution = "Replace '$splitName' with an intact, unmodified split APK from the same release."
        blocking += detail
        forcedBlockingStatus = ImportConflictStatus.SIGNATURE_MISMATCH
      } else if (split.packageName != baseScan.packageName) {
        entryStatus = DiagnosticStatus.REJECTED
        reasonCode = DiagnosticReasonCode.PACKAGE_MISMATCH
        detail =
          "Split '$splitName' belongs to '${split.packageName}', expected '${baseScan.packageName}'."
        solution = "Remove '${split.displayName}' or import splits from '${baseScan.packageName}'."
        blocking += detail
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      } else if (
        split.versionCode > 0 && baseScan.versionCode > 0 && split.versionCode != baseScan.versionCode
      ) {
        entryStatus = DiagnosticStatus.REJECTED
        reasonCode = DiagnosticReasonCode.VERSION_MISMATCH
        detail =
          "Split '$splitName' versionCode (${split.versionCode}) differs from base (${baseScan.versionCode})."
        solution = "Use split APKs from versionCode ${baseScan.versionCode}."
        blocking += detail
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      } else if (isDuplicate) {
        entryStatus = DiagnosticStatus.REJECTED
        reasonCode = DiagnosticReasonCode.UNDECLARED_SPLIT
        detail = "Duplicate split name '$splitName' in import set."
        solution = "Keep only one APK for split '$splitName'."
        blocking += detail
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      } else if (isUndeclaredSplit(baseScan, split, providedSplitNames)) {
        entryStatus = DiagnosticStatus.REJECTED
        reasonCode = DiagnosticReasonCode.UNDECLARED_SPLIT
        detail =
          if (!split.configForSplit.isNullOrBlank()) {
            "Split '$splitName' targets configForSplit='${split.configForSplit}', which is not present or declared by base."
          } else {
            "Feature split '$splitName' is not declared in base APK <uses-split>."
          }
        solution = "Include the declared feature split or remove the foreign split APK."
        blocking += detail
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      } else if (baseVerif.isVerified) {
        val (matched, viaLineage) =
          ApkSignatureVerifier.signersMatchOrShareLineage(baseVerif, splitVerif)
        if (matched) {
          if (viaLineage) {
            entryStatus = DiagnosticStatus.VERIFIED
            reasonCode = DiagnosticReasonCode.LINEAGE_MATCH
            detail = "Signer matches base via verified key-rotation lineage."
          } else {
            entryStatus = DiagnosticStatus.VERIFIED
            reasonCode = DiagnosticReasonCode.OK
            detail = "Signer matches base (${splitVerif.schemesVerified.joinToString("/").ifEmpty { "signed" }})."
          }
        } else {
          hasMixedSigners = true
          entryStatus = DiagnosticStatus.MIXED_SIGNERS
          reasonCode = DiagnosticReasonCode.SIGNER_MISMATCH
          val splitDigest = splitVerif.signerSha256s.firstOrNull()?.take(16) ?: "none"
          val baseDigest = baseVerif.signerSha256s.firstOrNull()?.take(16) ?: "none"
          detail =
            "Split '$splitName' passed integrity (${splitVerif.schemesVerified.joinToString("/")}) but signer ($splitDigest...) differs from base ($baseDigest...)."
          solution =
            "Verify the source of '${split.displayName}'. Only confirm mixed-signer install if you trust this split set."
        }
      }

      entries +=
        ApkDiagnosticEntry(
          fileName = split.displayName,
          role = ApkRole.SPLIT,
          splitName = splitName,
          configForSplit = split.configForSplit,
          fileSha256 = split.apkSha256,
          sizeBytes = split.sizeBytes,
          signatureSchemes = splitVerif.schemesVerified,
          signerSha256s = splitVerif.signerSha256s,
          lineageSummary = splitVerif.lineageSummary,
          status = entryStatus,
          reasonCode = reasonCode,
          detail = detail,
          solution = solution,
          verifierErrors = splitVerif.errors,
          verifierWarnings = splitVerif.warnings,
        )
    }

    if (baseScan.isSplitRequired && splitCandidates.isEmpty()) {
      val msg = "Base APK declares isSplitRequired=true, but no split APKs were provided."
      blocking += msg
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    }

    val missingUsesSplits = baseScan.usesSplits.filterNot { it in providedSplitNames }
    if (missingUsesSplits.isNotEmpty()) {
      val msg = "Missing required split(s) declared in <uses-split>: ${missingUsesSplits.joinToString()}"
      blocking += msg
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    }

    if (baseScan.requiredSplitTypes.isNotEmpty()) {
      val providedTypes = splitCandidates.flatMap { it.splitTypes }.toSet()
      val missingTypes = baseScan.requiredSplitTypes.filterNot { it in providedTypes }
      if (missingTypes.isNotEmpty()) {
        warnings +=
          "Base declares requiredSplitTypes (${missingTypes.joinToString()}); verify all needed config splits are included."
      }
    }

    if (skippedSplits.isNotEmpty()) {
      warnings += "Filtered non-device splits from $containerFormat: ${skippedSplits.joinToString()}"
    }

    if (baseScan.minSdk > deviceSdkInt) {
      blocking +=
        "APK minSdk (${baseScan.minSdk}) exceeds device Android API ($deviceSdkInt)."
      if (forcedBlockingStatus == null) forcedBlockingStatus = ImportConflictStatus.UNSUPPORTED_MIN_SDK
    }

    if (baseScan.targetSdk > deviceSdkInt) {
      warnings +=
        "APK targets API ${baseScan.targetSdk}; running on Android API $deviceSdkInt may skip newer platform behaviors."
    }

    val nativeAbis =
      scans
        .flatMap { it.abis }
        .filter { it != "noarch (pure DEX)" }
        .distinct()
        .sorted()

    val combinedAbis = if (nativeAbis.isEmpty()) listOf("noarch (pure DEX)") else nativeAbis
    if (nativeAbis.isNotEmpty() && nativeAbis.none { it in deviceSupportedAbis }) {
      blocking +=
        "Incompatible native ABIs: APK contains ${nativeAbis.joinToString()}, device supports ${deviceSupportedAbis.joinToString()}."
      if (forcedBlockingStatus == null) forcedBlockingStatus = ImportConflictStatus.ABI_INCOMPATIBLE
    } else if (nativeAbis.isNotEmpty() && processIs64Bit) {
      val has64Bit = nativeAbis.any { it == "arm64-v8a" || it == "x86_64" || it == "riscv64" }
      if (!has64Bit) {
        warnings +=
          "32-bit-only native ABI (${nativeAbis.joinToString()}) on 64-bit host without a 32-bit helper: import is allowed, but native library loading (dlopen) may fail at runtime."
      }
    }

    if (hasMixedSigners) {
      warnings +=
        "MIXED SIGNERS: All APKs passed cryptographic integrity checks, but one or more split signers differ from the base APK. Confirm explicitly only if this split set is trusted."
    }

    val baseSigners = baseVerif.signerSha256s.sorted()
    val conflictStatus =
      if (forcedBlockingStatus != null) {
        forcedBlockingStatus
      } else if (existingPackage != null && !existingSignersMatch(existingPackage, baseVerif)) {
        val existingSigners = existingPackage.signerDigests.sorted()
        blocking +=
          "Signing certificate mismatch against installed virtual package '${existingPackage.packageName}'. " +
            "Existing=${existingSigners.firstOrNull()?.take(16)}..., New=${baseSigners.firstOrNull()?.take(16)}... " +
            "Automatic update blocked to protect existing instance data."
        ImportConflictStatus.SIGNATURE_MISMATCH
      } else if (hasMixedSigners) {
        ImportConflictStatus.MIXED_SIGNERS
      } else if (existingPackage == null) {
        ImportConflictStatus.NEW_INSTALL
      } else if (baseScan.versionCode > existingPackage.versionCode) {
        warnings +=
          "Updating ${existingPackage.versionName} (${existingPackage.versionCode}) -> ${baseScan.versionName} (${baseScan.versionCode}). Existing instances & data will be preserved."
        ImportConflictStatus.VALID_UPDATE
      } else if (
        baseScan.versionCode == existingPackage.versionCode &&
          baseScan.apkSha256 == existingPackage.apkSha256
      ) {
        warnings += "Identical APK version and SHA-256 already imported."
        ImportConflictStatus.IDENTICAL_REIMPORT
      } else if (baseScan.versionCode < existingPackage.versionCode) {
        warnings +=
          "Version downgrade detected: ${existingPackage.versionCode} -> ${baseScan.versionCode}. Confirm if intentional."
        ImportConflictStatus.VERSION_DOWNGRADE
      } else {
        warnings += "Same versionCode (${baseScan.versionCode}) with different APK digest; will refresh APK."
        ImportConflictStatus.VALID_UPDATE
      }

    val overallDiagStatus =
      when {
        blocking.isNotEmpty() || entries.any { it.status == DiagnosticStatus.REJECTED } ->
          DiagnosticStatus.REJECTED
        hasMixedSigners -> DiagnosticStatus.MIXED_SIGNERS
        else -> DiagnosticStatus.VERIFIED
      }

    val report =
      buildDiagnosticReport(
        packageName = baseScan.packageName,
        containerFormat = containerFormat,
        overallStatus = overallDiagStatus,
        baseSignerSha256s = baseVerif.signerSha256s,
        entries = entries,
        warnings = warnings,
        blockingReasons = blocking,
      )

    return ValidationEvaluation(
      virtualPackageId = deriveVirtualPackageId(baseScan.packageName),
      baseScan = baseScan,
      splitScans = splitCandidates,
      combinedAbis = combinedAbis,
      conflictStatus = conflictStatus,
      warnings = warnings,
      blockingReasons = blocking,
      diagnosticReport = report,
    )
  }

  private fun isUndeclaredSplit(
    base: SingleApkScan,
    split: SingleApkScan,
    providedSplitNames: Set<String>,
  ): Boolean {
    val splitName = split.splitName.orEmpty()
    val configTarget = split.configForSplit
    if (!configTarget.isNullOrBlank()) {
      if (configTarget !in providedSplitNames && configTarget !in base.usesSplits) {
        return true
      }
    }
    val looksLikeConfigSplit =
      !split.isFeatureSplit &&
        (split.splitTypes.isNotEmpty() ||
          splitName.startsWith("config.") ||
          splitName.startsWith("split_config.") ||
          splitName.contains(".config."))
    if (!looksLikeConfigSplit && splitName !in base.usesSplits) {
      return true
    }
    return false
  }

  private fun existingSignersMatch(
    existing: VirtualPackageRecord,
    newBaseVerif: ApkVerificationInfo,
  ): Boolean {
    val existingSorted = existing.signerDigests.sorted()
    val newSorted = newBaseVerif.signerSha256s.sorted()
    if (existingSorted == newSorted) return true
    if (existingSorted.size == 1 && newSorted.size == 1) {
      val existingActive = existingSorted.first()
      val newActive = newSorted.first()
      val newChain = newBaseVerif.lineageNodes.map { it.sha256 }
      val oldChain = existing.baseSigningLineage.map { it.sha256 }
      if (existingActive in newChain || newActive in oldChain) return true
    }
    return false
  }

  fun buildDiagnosticReport(
    packageName: String,
    containerFormat: String,
    overallStatus: DiagnosticStatus,
    baseSignerSha256s: List<String>,
    entries: List<ApkDiagnosticEntry>,
    warnings: List<String>,
    blockingReasons: List<String>,
  ): DiagnosticReport {
    val summaryText =
      buildString {
        appendLine("JVirtu APK Inspection & Security Report")
        appendLine("Package: $packageName | Format: $containerFormat | Status: ${overallStatus.name}")
        appendLine("Base Signer SHA-256: ${baseSignerSha256s.joinToString().ifEmpty { "NONE" }}")
        appendLine("---")
        entries.forEach { e ->
          appendLine(
            "[${e.status.name}] ${e.role.name} file=${e.fileName} split=${e.splitName ?: "-"} " +
              "reason=${e.reasonCode.name}"
          )
          appendLine("  fileSha256=${e.fileSha256}")
          appendLine(
            "  schemes=${e.signatureSchemes.joinToString(",").ifEmpty { "NONE" }} | " +
              "signerSha256=${e.signerSha256s.joinToString(",").ifEmpty { "NONE" }}"
          )
          appendLine("  lineage=${e.lineageSummary}")
          appendLine("  detail=${e.detail}")
          if (e.solution != "None") appendLine("  solution=${e.solution}")
          if (e.verifierErrors.isNotEmpty()) appendLine("  errors=${e.verifierErrors.joinToString(" ; ")}")
          if (e.verifierWarnings.isNotEmpty()) appendLine("  warnings=${e.verifierWarnings.joinToString(" ; ")}")
        }
        if (blockingReasons.isNotEmpty()) {
          appendLine("BLOCKED:")
          blockingReasons.forEach { appendLine("  • $it") }
        }
        if (warnings.isNotEmpty()) {
          appendLine("WARNINGS:")
          warnings.forEach { appendLine("  • $it") }
        }
      }

    return DiagnosticReport(
      packageName = packageName,
      containerFormat = containerFormat,
      overallStatus = overallStatus,
      baseSignerSha256s = baseSignerSha256s,
      entries = entries,
      warnings = warnings,
      blockingReasons = blockingReasons,
      summaryText = summaryText,
    )
  }
}
