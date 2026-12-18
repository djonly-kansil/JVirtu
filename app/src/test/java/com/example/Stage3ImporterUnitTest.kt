package com.example

import com.example.registry.ImportConflictStatus
import com.example.registry.ImportValidator
import com.example.registry.SingleApkScan
import com.example.registry.VirtualPackageRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage3ImporterUnitTest {

  private fun baseScan(
    packageName: String = "com.example.guest",
    versionCode: Long = 10L,
    signer: String = "aaaa1111",
    minSdk: Int = 24,
    abis: List<String> = listOf("noarch (pure DEX)"),
    splitName: String? = null,
    isSplitRequired: Boolean = false,
    sha256: String = "sha_base_1",
  ) =
    SingleApkScan(
      displayName = if (splitName == null) "base.apk" else "$splitName.apk",
      packageName = packageName,
      label = "Guest App",
      versionCode = versionCode,
      versionName = "1.$versionCode",
      minSdk = minSdk,
      targetSdk = 33,
      applicationClassName = null,
      appComponentFactoryClassName = null,
      launchActivityClassName = "$packageName.MainActivity",
      declaredActivities = listOf("$packageName.MainActivity"),
      signerDigests = listOf(signer),
      abis = abis,
      splitName = splitName,
      isSplitRequired = isSplitRequired,
      requiredSplitTypes = emptyList(),
      splitTypes = emptyList(),
      usesSplits = emptyList(),
      requestedPermissions = emptyList(),
      apkSha256 = sha256,
      sizeBytes = 1024L,
      stagedFilePath = "/tmp/base.apk",
    )

  private fun existingRecord(
    packageName: String = "com.example.guest",
    versionCode: Long = 10L,
    signer: String = "aaaa1111",
    sha256: String = "sha_base_1",
  ) =
    VirtualPackageRecord(
      virtualPackageId = ImportValidator.deriveVirtualPackageId(packageName),
      packageName = packageName,
      label = "Guest App",
      versionCode = versionCode,
      versionName = "1.$versionCode",
      minSdk = 24,
      targetSdk = 33,
      applicationClassName = null,
      launchActivityClassName = "$packageName.MainActivity",
      declaredActivities = listOf("$packageName.MainActivity"),
      signerDigests = listOf(signer),
      supportedAbisInApk = listOf("arm64-v8a"),
      apkSha256 = sha256,
      apkSizeBytes = 1024L,
      baseApkPath = "/data/base.apk",
      importedAtMillis = 100L,
    )

  @Test
  fun validBaseAndSplit_returnsNewInstall() {
    val eval =
      ImportValidator.evaluateImport(
        scans =
          listOf(
            baseScan(abis = listOf("noarch (pure DEX)")),
            baseScan(splitName = "config.arm64_v8a", abis = listOf("arm64-v8a"), sha256 = "sha_split"),
          ),
        existingPackage = null,
        deviceSdkInt = 33,
        deviceSupportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
      )

    assertEquals(ImportConflictStatus.NEW_INSTALL, eval.conflictStatus)
    assertTrue(eval.blockingReasons.isEmpty())
    assertEquals(listOf("arm64-v8a"), eval.combinedAbis)
    assertEquals(1, eval.splitScans.size)
  }

  @Test
  fun updateWithSameSignerAndHigherVersion_isValidUpdate() {
    val eval =
      ImportValidator.evaluateImport(
        scans = listOf(baseScan(versionCode = 12L, sha256 = "sha_v12")),
        existingPackage = existingRecord(versionCode = 10L),
        deviceSdkInt = 33,
        deviceSupportedAbis = listOf("arm64-v8a"),
      )

    assertEquals(ImportConflictStatus.VALID_UPDATE, eval.conflictStatus)
    assertTrue(eval.blockingReasons.isEmpty())
  }

  @Test
  fun updateWithDifferentSigner_isBlockedSignatureMismatch() {
    val eval =
      ImportValidator.evaluateImport(
        scans = listOf(baseScan(versionCode = 12L, signer = "bbbb2222")),
        existingPackage = existingRecord(versionCode = 10L, signer = "aaaa1111"),
        deviceSdkInt = 33,
        deviceSupportedAbis = listOf("arm64-v8a"),
      )

    assertEquals(ImportConflictStatus.SIGNATURE_MISMATCH, eval.conflictStatus)
    assertTrue(eval.blockingReasons.isNotEmpty())
  }

  @Test
  fun missingBaseApk_isBlockedInvalidSplitSet() {
    val eval =
      ImportValidator.evaluateImport(
        scans = listOf(baseScan(splitName = "config.en")),
        existingPackage = null,
        deviceSdkInt = 33,
        deviceSupportedAbis = listOf("arm64-v8a"),
      )

    assertEquals(ImportConflictStatus.INVALID_SPLIT_SET, eval.conflictStatus)
    assertTrue(eval.blockingReasons.any { it.contains("Missing base APK") })
  }

  @Test
  fun incompatibleAbi_isBlocked() {
    val eval =
      ImportValidator.evaluateImport(
        scans = listOf(baseScan(abis = listOf("x86"))),
        existingPackage = null,
        deviceSdkInt = 33,
        deviceSupportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
      )

    assertEquals(ImportConflictStatus.ABI_INCOMPATIBLE, eval.conflictStatus)
    assertTrue(eval.blockingReasons.isNotEmpty())
  }

  @Test
  fun unsupportedMinSdk_isBlocked() {
    val eval =
      ImportValidator.evaluateImport(
        scans = listOf(baseScan(minSdk = 35)),
        existingPackage = null,
        deviceSdkInt = 33,
        deviceSupportedAbis = listOf("arm64-v8a"),
      )

    assertEquals(ImportConflictStatus.UNSUPPORTED_MIN_SDK, eval.conflictStatus)
    assertTrue(eval.blockingReasons.isNotEmpty())
  }
}
