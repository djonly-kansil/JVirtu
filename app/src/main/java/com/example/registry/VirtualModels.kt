package com.example.registry

data class VirtualServiceEntry(
  val className: String,
  val exported: Boolean,
  val foregroundServiceType: String? = null,
)

data class VirtualReceiverEntry(
  val className: String,
  val exported: Boolean,
  val actions: List<String> = emptyList(),
)

data class VirtualProviderEntry(
  val className: String,
  val authorities: List<String>,
  val exported: Boolean,
  val grantUriPermissions: Boolean = false,
  val metaDataXmlResources: Map<String, Int> = emptyMap(),
  val metaDataStrings: Map<String, String> = emptyMap(),
)

data class SigningLineageNode(
  val certDerBase64: String,
  val sha256: String,
  val capabilities: Int = 0x1F,
)

data class VirtualPackageRecord(
  val virtualPackageId: String,
  val packageName: String,
  val label: String,
  val versionCode: Long,
  val versionName: String,
  val minSdk: Int,
  val targetSdk: Int,
  val applicationClassName: String?,
  val appComponentFactoryClassName: String? = null,
  val launchActivityClassName: String?,
  val declaredActivities: List<String>,
  val activityLaunchModes: Map<String, Int> = emptyMap(),
  val applicationThemeResId: Int = 0,
  val activityThemes: Map<String, Int> = emptyMap(),
  val declaredServices: List<VirtualServiceEntry> = emptyList(),
  val declaredReceivers: List<VirtualReceiverEntry> = emptyList(),
  val declaredProviders: List<VirtualProviderEntry> = emptyList(),
  val signerDigests: List<String>,
  val baseSignerCertsDerBase64: List<String> = emptyList(),
  val baseSigningLineage: List<SigningLineageNode> = emptyList(),
  val mixedSigners: Boolean = false,
  val signatureSchemes: List<String> = emptyList(),
  val supportedAbisInApk: List<String>,
  val apkSha256: String,
  val apkSizeBytes: Long,
  val baseApkPath: String,
  val splitNames: List<String> = emptyList(),
  val splitApkPaths: List<String> = emptyList(),
  val splitDependencies: Map<String, String> = emptyMap(),
  val requestedPermissions: List<String> = emptyList(),
  val compatibilityNotes: List<String> = emptyList(),
  val importedAtMillis: Long,
  val updatedAtMillis: Long = importedAtMillis,
)

enum class InstanceStatus {
  STOPPED,
  RUNNING,
  CRASHED,
}

data class VirtualInstanceRecord(
  val instanceId: String,
  val virtualPackageId: String,
  val displayName: String,
  val badgeColorIndex: Int = 0,
  val slotIndex: Int = 0,
  val packageName: String = "",
  val createdAtMillis: Long,
  val lastLaunchedAtMillis: Long?,
  val status: InstanceStatus = InstanceStatus.STOPPED,
  val lastError: String? = null,
)

data class InstanceStorageBreakdown(
  val filesBytes: Long,
  val sharedPrefsBytes: Long,
  val databasesBytes: Long,
  val cacheBytes: Long,
  val otherBytes: Long,
) {
  val totalBytes: Long
    get() = filesBytes + sharedPrefsBytes + databasesBytes + cacheBytes + otherBytes
}

enum class ImportConflictStatus {
  NEW_INSTALL,
  VALID_UPDATE,
  IDENTICAL_REIMPORT,
  VERSION_DOWNGRADE,
  MIXED_SIGNERS,
  SIGNATURE_MISMATCH,
  INVALID_SPLIT_SET,
  UNSUPPORTED_MIN_SDK,
  ABI_INCOMPATIBLE,
}

enum class ApkRole {
  BASE,
  SPLIT,
}

enum class DiagnosticStatus {
  VERIFIED,
  MIXED_SIGNERS,
  REJECTED,
}

enum class DiagnosticReasonCode {
  OK,
  LINEAGE_MATCH,
  SIGNER_MISMATCH,
  INTEGRITY_FAILED,
  PACKAGE_MISMATCH,
  VERSION_MISMATCH,
  SPLIT_MISSING,
  USES_SPLIT_UNSATISFIED,
  UNDECLARED_SPLIT,
  ABI_INCOMPATIBLE,
  ABI_BITNESS_WARNING,
  MIN_SDK_UNSUPPORTED,
  TARGET_SDK_WARNING,
  DANGEROUS_ZIP,
  MULTIPLE_BASE_APKS,
  MISSING_BASE_APK,
}

data class ApkDiagnosticEntry(
  val fileName: String,
  val role: ApkRole,
  val splitName: String?,
  val configForSplit: String?,
  val fileSha256: String,
  val sizeBytes: Long,
  val signatureSchemes: List<String>,
  val signerSha256s: List<String>,
  val lineageSummary: String,
  val status: DiagnosticStatus,
  val reasonCode: DiagnosticReasonCode,
  val detail: String,
  val solution: String,
  val verifierErrors: List<String> = emptyList(),
  val verifierWarnings: List<String> = emptyList(),
)

data class DiagnosticReport(
  val packageName: String,
  val containerFormat: String,
  val overallStatus: DiagnosticStatus,
  val baseSignerSha256s: List<String>,
  val entries: List<ApkDiagnosticEntry>,
  val warnings: List<String>,
  val blockingReasons: List<String>,
  val summaryText: String,
)

data class SplitApkPart(
  val displayName: String,
  val splitName: String,
  val configForSplit: String? = null,
  val isFeatureSplit: Boolean = false,
  val apkSha256: String,
  val sizeBytes: Long,
  val abis: List<String>,
  val splitTypes: List<String>,
  val signerSha256s: List<String> = emptyList(),
  val signatureSchemes: List<String> = emptyList(),
  val stagedFilePath: String,
)

data class ImportPreview(
  val previewId: String,
  val virtualPackageId: String,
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
  val activityLaunchModes: Map<String, Int>,
  val applicationThemeResId: Int = 0,
  val activityThemes: Map<String, Int> = emptyMap(),
  val declaredServices: List<VirtualServiceEntry>,
  val declaredReceivers: List<VirtualReceiverEntry>,
  val declaredProviders: List<VirtualProviderEntry>,
  val signerDigests: List<String>,
  val baseSignerCertsDerBase64: List<String> = emptyList(),
  val baseSigningLineage: List<SigningLineageNode> = emptyList(),
  val signatureSchemes: List<String> = emptyList(),
  val combinedAbis: List<String>,
  val requestedPermissions: List<String>,
  val baseApkSha256: String,
  val baseApkSizeBytes: Long,
  val baseStagedPath: String,
  val splits: List<SplitApkPart>,
  val skippedSplits: List<String> = emptyList(),
  val containerFormat: String = "APK",
  val conflictStatus: ImportConflictStatus,
  val diagnosticReport: DiagnosticReport,
  val mixedSignersConfirmed: Boolean = false,
  val existingPackage: VirtualPackageRecord?,
  val warnings: List<String>,
  val blockingReasons: List<String>,
  val stagingDirPath: String,
) {
  val isMixedSigners: Boolean
    get() = conflictStatus == ImportConflictStatus.MIXED_SIGNERS ||
      diagnosticReport.overallStatus == DiagnosticStatus.MIXED_SIGNERS

  val canCommit: Boolean
    get() =
      blockingReasons.isEmpty() &&
        conflictStatus != ImportConflictStatus.SIGNATURE_MISMATCH &&
        diagnosticReport.overallStatus != DiagnosticStatus.REJECTED &&
        (!isMixedSigners || mixedSignersConfirmed)
}

data class ImportProgress(
  val stageLabel: String,
  val fraction: Float,
)

data class InstalledAppCandidate(
  val packageName: String,
  val label: String,
  val versionName: String,
  val versionCode: Long,
  val sourceApkPath: String,
  val splitApkPaths: List<String>,
  val isBaseReadable: Boolean,
  val unreadableReason: String?,
)
