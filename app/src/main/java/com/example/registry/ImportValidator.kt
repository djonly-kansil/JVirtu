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
)

data class ValidationEvaluation(
  val virtualPackageId: String,
  val baseScan: SingleApkScan,
  val splitScans: List<SingleApkScan>,
  val combinedAbis: List<String>,
  val conflictStatus: ImportConflictStatus,
  val warnings: List<String>,
  val blockingReasons: List<String>,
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
  ): ValidationEvaluation {
    require(scans.isNotEmpty()) { "No APK files selected" }

    val baseCandidates = scans.filter { it.splitName.isNullOrBlank() }
    val splitCandidates = scans.filter { !it.splitName.isNullOrBlank() }
    val baseScan = baseCandidates.firstOrNull() ?: scans.first()

    val warnings = mutableListOf<String>()
    val blocking = mutableListOf<String>()
    var forcedBlockingStatus: ImportConflictStatus? = null

    if (baseCandidates.isEmpty()) {
      blocking += "Missing base APK: all selected files are split APKs."
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    } else if (baseCandidates.size > 1) {
      blocking += "Multiple base APKs selected (${baseCandidates.size}). Select 1 base APK plus optional splits."
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    }

    val baseSigners = baseScan.signerDigests.sorted()
    splitCandidates.forEach { split ->
      if (split.packageName != baseScan.packageName) {
        blocking +=
          "Split '${split.splitName}' belongs to '${split.packageName}', expected '${baseScan.packageName}'."
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      }
      if (split.versionCode > 0 && baseScan.versionCode > 0 && split.versionCode != baseScan.versionCode) {
        blocking +=
          "Split '${split.splitName}' versionCode (${split.versionCode}) differs from base (${baseScan.versionCode})."
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      }
      if (split.signerDigests.sorted() != baseSigners) {
        blocking += "Split '${split.splitName}' signing certificate does not match base APK."
        forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
      }
    }

    if (baseScan.isSplitRequired && splitCandidates.isEmpty()) {
      blocking +=
        "Base APK declares isSplitRequired=true, but no split APKs were provided."
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    }

    val providedSplitNames = splitCandidates.mapNotNull { it.splitName }.toSet()
    val missingUsesSplits = baseScan.usesSplits.filterNot { it in providedSplitNames }
    if (missingUsesSplits.isNotEmpty()) {
      blocking += "Missing required split(s): ${missingUsesSplits.joinToString()}"
      forcedBlockingStatus = ImportConflictStatus.INVALID_SPLIT_SET
    }

    if (baseScan.requiredSplitTypes.isNotEmpty()) {
      val providedTypes = splitCandidates.flatMap { it.splitTypes }.toSet()
      val missingTypes = baseScan.requiredSplitTypes.filterNot { it in providedTypes }
      if (missingTypes.isNotEmpty()) {
        warnings += "Base declares requiredSplitTypes (${missingTypes.joinToString()}); verify all needed config splits are included."
      }
    }

    if (baseScan.minSdk > deviceSdkInt) {
      blocking += "APK minSdk (${baseScan.minSdk}) exceeds device Android API ($deviceSdkInt)."
      if (forcedBlockingStatus == null) forcedBlockingStatus = ImportConflictStatus.UNSUPPORTED_MIN_SDK
    }

    if (baseScan.targetSdk > 33 && deviceSdkInt == 33) {
      warnings += "APK targets API ${baseScan.targetSdk}; running on Android 13 (API 33) may skip newer behaviors."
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
    }

    val conflictStatus =
      if (forcedBlockingStatus != null) {
        forcedBlockingStatus
      } else if (existingPackage == null) {
        ImportConflictStatus.NEW_INSTALL
      } else {
        val existingSigners = existingPackage.signerDigests.sorted()
        if (existingSigners != baseSigners) {
          blocking +=
            "Signing certificate mismatch against installed virtual package '${existingPackage.packageName}'. " +
              "Existing=${existingSigners.firstOrNull()?.take(16)}..., New=${baseSigners.firstOrNull()?.take(16)}... " +
              "Automatic update blocked to protect existing instance data."
          ImportConflictStatus.SIGNATURE_MISMATCH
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
      }

    return ValidationEvaluation(
      virtualPackageId = deriveVirtualPackageId(baseScan.packageName),
      baseScan = baseScan,
      splitScans = splitCandidates,
      combinedAbis = combinedAbis,
      conflictStatus = conflictStatus,
      warnings = warnings,
      blockingReasons = blocking,
    )
  }
}
