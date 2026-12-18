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
  val importedAtMillis: Long,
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
