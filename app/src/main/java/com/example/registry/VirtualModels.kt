package com.example.registry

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
  val signerDigests: List<String>,
  val supportedAbisInApk: List<String>,
  val apkSha256: String,
  val apkSizeBytes: Long,
  val baseApkPath: String,
  val splitNames: List<String> = emptyList(),
  val splitApkPaths: List<String> = emptyList(),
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
  val createdAtMillis: Long,
  val lastLaunchedAtMillis: Long?,
  val status: InstanceStatus = InstanceStatus.STOPPED,
  val lastError: String? = null,
)

enum class ImportConflictStatus {
  NEW_INSTALL,
  VALID_UPDATE,
  IDENTICAL_REIMPORT,
  VERSION_DOWNGRADE,
  SIGNATURE_MISMATCH,
  INVALID_SPLIT_SET,
  UNSUPPORTED_MIN_SDK,
  ABI_INCOMPATIBLE,
}

data class SplitApkPart(
  val displayName: String,
  val splitName: String,
  val apkSha256: String,
  val sizeBytes: Long,
  val abis: List<String>,
  val splitTypes: List<String>,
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
  val signerDigests: List<String>,
  val combinedAbis: List<String>,
  val requestedPermissions: List<String>,
  val baseApkSha256: String,
  val baseApkSizeBytes: Long,
  val baseStagedPath: String,
  val splits: List<SplitApkPart>,
  val conflictStatus: ImportConflictStatus,
  val existingPackage: VirtualPackageRecord?,
  val warnings: List<String>,
  val blockingReasons: List<String>,
  val stagingDirPath: String,
) {
  val canCommit: Boolean
    get() = blockingReasons.isEmpty() && conflictStatus != ImportConflictStatus.SIGNATURE_MISMATCH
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
