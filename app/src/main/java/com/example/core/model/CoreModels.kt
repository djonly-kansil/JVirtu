package com.example.core.model

enum class CompatibilityStatus(val label: String) {
  WORKING("WORKING"),
  PARTIAL("PARTIAL"),
  HOST_MEDIATED("HOST-MEDIATED"),
  EXPERIMENTAL("EXPERIMENTAL"),
  UNSUPPORTED("UNSUPPORTED"),
  NOT_TESTED("NOT TESTED"),
  BLOCKED("BLOCKED"),
}

enum class PerformanceMode(
  val label: String,
  val summary: String,
  val maxActiveInstancesFloor: Int,
  val idleTrimMinutes: Long,
) {
  PERFORMANCE(
    label = "Performance",
    summary = "Retains idle Guest sessions longer when RAM permits.",
    maxActiveInstancesFloor = 3,
    idleTrimMinutes = 30L,
  ),
  BALANCED(
    label = "Balanced",
    summary = "Default mode. Trims idle caches and limits active slots to device RAM.",
    maxActiveInstancesFloor = 2,
    idleTrimMinutes = 10L,
  ),
  BATTERY_SAVING(
    label = "Battery Saving",
    summary = "Stops idle Guest sessions rapidly and avoids background service work.",
    maxActiveInstancesFloor = 1,
    idleTrimMinutes = 2L,
  ),
}

enum class RuntimeProcessSlot(
  val slotId: String,
  val processSuffix: String,
  val label: String,
) {
  HOST_MAIN("host_main", "main", "Host Process (In-Process)"),
  GUEST_0("guest_0", ":guest0", "Isolated Process :guest0"),
  GUEST_1("guest_1", ":guest1", "Isolated Process :guest1"),
}

enum class InstanceRuntimeState(val label: String) {
  STOPPED("STOPPED"),
  RUNNING("RUNNING"),
  CRASHED("CRASHED"),
}

data class DeviceDiagnosticsInfo(
  val manufacturer: String,
  val brand: String,
  val model: String,
  val device: String,
  val product: String,
  val sdkInt: Int,
  val release: String,
  val securityPatch: String,
  val supportedAbis: List<String>,
  val primaryProcessAbi: String,
  val totalRamBytes: Long,
  val availableRamBytes: Long,
  val lowMemory: Boolean,
  val totalStorageBytes: Long,
  val availableStorageBytes: Long,
  val cpuCoreCount: Int,
  val glEsVersion: String,
  val supportsVulkanHardwareLevel: Boolean,
  val ignoringBatteryOptimizations: Boolean,
  val backgroundRestricted: Boolean,
  val hostPermissions: Map<String, Boolean>,
  val suBinaryDetectedInfoOnly: Boolean,
)

data class CompatibilityReportItem(
  val id: String,
  val subsystem: String,
  val status: CompatibilityStatus,
  val mechanism: String,
  val limitation: String,
  val verifiedSource: String,
)

data class ApkComponentSummary(
  val applicationClassName: String?,
  val appComponentFactory: String?,
  val launchableActivity: String?,
  val activities: List<String>,
  val services: List<String>,
  val receivers: List<String>,
  val providers: List<String>,
  val requestedPermissions: List<String>,
)

data class ApkSplitEntry(
  val fileName: String,
  val splitName: String?,
  val sha256: String,
  val sizeBytes: Long,
  val nativeAbis: List<String>,
  val isBase: Boolean,
)

data class ApkInspectionResult(
  val packageName: String,
  val appLabel: String,
  val versionName: String,
  val versionCode: Long,
  val minSdk: Int,
  val targetSdk: Int,
  val signingCertSha256: List<String>,
  val primarySignerDigest: String,
  val detectedAbis: List<String>,
  val nativeLibraries: List<String>,
  val totalSizeBytes: Long,
  val baseApkSha256: String,
  val splits: List<ApkSplitEntry>,
  val requiredSplitNames: List<String>,
  val missingRequiredSplits: List<String>,
  val components: ApkComponentSummary,
  val compatibleWithAndroid13: Boolean,
  val warnings: List<String>,
  val stagedFiles: List<String>,
  val iconPngBytes: ByteArray?,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is ApkInspectionResult) return false
    return packageName == other.packageName &&
      versionCode == other.versionCode &&
      baseApkSha256 == other.baseApkSha256
  }

  override fun hashCode(): Int = 31 * packageName.hashCode() + baseApkSha256.hashCode()
}
