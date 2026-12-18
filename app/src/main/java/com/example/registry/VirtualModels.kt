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
  val declaredServices: List<VirtualServiceEntry> = emptyList(),
  val declaredReceivers: List<VirtualReceiverEntry> = emptyList(),
  val declaredProviders: List<VirtualProviderEntry> = emptyList(),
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
  val badgeColorIndex: Int = 0,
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
  val activityLaunchModes: Map<String, Int>,
  val declaredServices: List<VirtualServiceEntry>,
  val declaredReceivers: List<VirtualReceiverEntry>,
  val declaredProviders: List<VirtualProviderEntry>,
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
