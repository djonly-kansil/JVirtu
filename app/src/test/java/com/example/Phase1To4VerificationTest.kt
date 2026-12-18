package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.compat.PermissionBroker
import com.example.compat.VirtualPackageManagerFacade
import com.example.registry.ApkInspector
import com.example.registry.ApkSignatureVerifier
import com.example.registry.ContainerUnpacker
import com.example.registry.DangerousZipException
import com.example.registry.DeviceSplitProfile
import com.example.registry.DiagnosticReasonCode
import com.example.registry.DiagnosticStatus
import com.example.registry.ImportConflictStatus
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.GuestClassLoaderFactory
import com.example.runtime.GuestRuntimeSession
import com.example.runtime.VirtualGuestContext
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.VirtualStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase1To4VerificationTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var storage: VirtualStorageManager
  private lateinit var repo: VirtualRegistryRepository
  private lateinit var inspector: ApkInspector

  private val arm64Profile =
    DeviceSplitProfile(
      supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
      processIs64Bit = true,
      densityDpi = 480,
      languageTags = listOf("id"),
    )

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    val filesRoot = tempFolder.newFolder("virtual_root")
    storage = VirtualStorageManager(filesRoot)
    repo = VirtualRegistryRepository(storage)
    inspector = ApkInspector(context, storage)
    val perms = PermissionBroker(storage)
    val facade = VirtualPackageManagerFacade(context, repo, perms)
    VirtualRuntimeManager.initialize(
      context = context,
      storage = storage,
      registry = repo,
      permissions = perms,
      pmFacade = facade,
      perfManager = com.example.runtime.PerformanceManager(storage),
    )
  }

  @Test
  fun validSplitSet_sameSigner_verifiesAndCommitsCleanly() {
    val signer = TestApkFixtureBuilder.generateSigner("MainVendor", 101L)
    val pkg = "com.test.valid.splits"
    val base = signFixture(pkg, 100L, signer, splitName = null, isSplitRequired = true)
    val sAbi = signFixture(pkg, 100L, signer, splitName = "config.arm64_v8a", abis = listOf("arm64-v8a"))
    val sLang = signFixture(pkg, 100L, signer, splitName = "config.in")
    val sDpi = signFixture(pkg, 100L, signer, splitName = "config.xxhdpi")

    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(base, sAbi, sLang, sDpi),
        existingByPackageName = { repo.findPackageByPackageName(it) },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.VERIFIED, preview.diagnosticReport.overallStatus)
    assertEquals(ImportConflictStatus.NEW_INSTALL, preview.conflictStatus)
    assertTrue(preview.canCommit)
    assertEquals(3, preview.splits.size)

    val committed = inspector.commitImport(preview) { repo.upsertPackage(it) }.getOrThrow()
    assertFalse(committed.mixedSigners)
    assertEquals(listOf("arm64-v8a"), committed.supportedAbisInApk)
    assertTrue(File(committed.baseApkPath).exists())
    assertTrue(committed.splitApkPaths.all { File(it).exists() })
  }

  @Test
  fun missingRequiredSplit_andMissingUsesSplit_areRejectedWithoutOverride() {
    val signer = TestApkFixtureBuilder.generateSigner("Vendor", 102L)
    val pkg = "com.test.missing.split"
    val base =
      signFixture(
        pkg = pkg,
        ver = 20L,
        signer = signer,
        isSplitRequired = true,
        usesSplits = listOf("feature_camera"),
      )

    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(base),
        existingByPackageName = { repo.findPackageByPackageName(it) },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.REJECTED, preview.diagnosticReport.overallStatus)
    assertEquals(ImportConflictStatus.INVALID_SPLIT_SET, preview.conflictStatus)
    assertFalse(preview.canCommit)
    assertTrue(preview.blockingReasons.any { it.contains("isSplitRequired") })
    assertTrue(preview.blockingReasons.any { it.contains("feature_camera") })
  }

  @Test
  fun incompatibleAbi_rejected_while32BitOn64BitWarnsAndAllows() {
    val signer = TestApkFixtureBuilder.generateSigner("Vendor", 103L)
    val x86Only = signFixture("com.test.x86", 1L, signer, abis = listOf("x86"))
    val rejected =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(x86Only),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.REJECTED, rejected.diagnosticReport.overallStatus)
    assertEquals(ImportConflictStatus.ABI_INCOMPATIBLE, rejected.conflictStatus)
    assertFalse(rejected.canCommit)

    val arm32Only = signFixture("com.test.arm32", 1L, signer, abis = listOf("armeabi-v7a"))
    val warned =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(arm32Only),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.VERIFIED, warned.diagnosticReport.overallStatus)
    assertTrue(warned.canCommit)
    assertTrue(warned.warnings.any { it.contains("32-bit-only") })
  }

  @Test
  fun packageAndVersionMismatch_andUndeclaredSplit_areRejected() {
    val signer = TestApkFixtureBuilder.generateSigner("Vendor", 104L)
    val base = signFixture("com.test.app", 10L, signer)
    val wrongPkgSplit = signFixture("com.other.app", 10L, signer, splitName = "config.en")
    val wrongVerSplit = signFixture("com.test.app", 99L, signer, splitName = "config.xxhdpi")
    val undeclaredFeature =
      signFixture("com.test.app", 10L, signer, splitName = "evil_feature", isFeatureSplit = true)

    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(base, wrongPkgSplit, wrongVerSplit, undeclaredFeature),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.REJECTED, preview.diagnosticReport.overallStatus)
    assertFalse(preview.canCommit)
    val codes = preview.diagnosticReport.entries.map { it.reasonCode }
    assertTrue(DiagnosticReasonCode.PACKAGE_MISMATCH in codes)
    assertTrue(DiagnosticReasonCode.VERSION_MISMATCH in codes)
    assertTrue(DiagnosticReasonCode.UNDECLARED_SPLIT in codes)
  }

  @Test
  fun mixedSigners_requiresPerInstallConfirm_andSetsMixedSignersBadgeFlag() {
    val baseSigner = TestApkFixtureBuilder.generateSigner("BaseSigner", 201L)
    val splitSigner = TestApkFixtureBuilder.generateSigner("SplitSigner", 202L)
    val pkg = "com.test.mixed"

    val base = signFixture(pkg, 50L, baseSigner, isSplitRequired = true)
    val split = signFixture(pkg, 50L, splitSigner, splitName = "config.arm64_v8a", abis = listOf("arm64-v8a"))

    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(base, split),
        existingByPackageName = { repo.findPackageByPackageName(it) },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.MIXED_SIGNERS, preview.diagnosticReport.overallStatus)
    assertEquals(ImportConflictStatus.MIXED_SIGNERS, preview.conflictStatus)
    // Blocked until explicit per-install confirmation
    assertFalse(preview.canCommit)
    assertTrue(inspector.commitImport(preview).isFailure)

    // With explicit confirmation -> installs and marks mixedSigners=true
    val confirmed = preview.copy(mixedSignersConfirmed = true)
    assertTrue(confirmed.canCommit)
    val record = inspector.commitImport(confirmed) { repo.upsertPackage(it) }.getOrThrow()
    assertTrue(record.mixedSigners)
    assertEquals(baseSigner.sha256, record.signerDigests.first())
  }

  @Test
  fun tamperedSignatureAfterSigning_isRejectedWithNoOverride() {
    val signer = TestApkFixtureBuilder.generateSigner("Vendor", 301L)
    val signed = signFixture("com.test.tampered", 1L, signer)
    // Flip a byte inside the APK payload after signing
    val bytes = signed.readBytes()
    bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0xFF).toByte()
    signed.writeBytes(bytes)

    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(signed),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.REJECTED, preview.diagnosticReport.overallStatus)
    assertEquals(DiagnosticReasonCode.INTEGRITY_FAILED, preview.diagnosticReport.entries.first().reasonCode)
    assertFalse(preview.canCommit)
    // Even attempting to force mixedSignersConfirmed cannot bypass integrity failure
    assertFalse(preview.copy(mixedSignersConfirmed = true).canCommit)
  }

  @Test
  fun validRotationLineage_matchesOldAndNewSignerAsVerified() {
    val oldSigner = TestApkFixtureBuilder.generateSigner("KeyV1", 401L)
    val newSigner = TestApkFixtureBuilder.generateSigner("KeyV2", 402L)
    val lineage = TestApkFixtureBuilder.buildRotationLineage(oldSigner, newSigner)
    val pkg = "com.test.lineage"

    val baseUnsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        tempFolder.newFile("lin_base_u.apk"),
        pkg,
        70L,
        minSdk = 28,
        isSplitRequired = true,
      )
    val baseSigned =
      TestApkFixtureBuilder.signApk(
        baseUnsigned,
        tempFolder.newFile("lin_base.apk"),
        newSigner,
        v1Enabled = false,
        v2Enabled = true,
        v3Enabled = true,
        lineage = lineage,
        additionalSigners = listOf(oldSigner),
      )

    val splitUnsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        tempFolder.newFile("lin_split_u.apk"),
        pkg,
        70L,
        splitName = "config.arm64_v8a",
        abis = listOf("arm64-v8a"),
      )
    val splitSigned =
      TestApkFixtureBuilder.signApk(
        splitUnsigned,
        tempFolder.newFile("lin_split.apk"),
        oldSigner,
        v1Enabled = false,
        v2Enabled = true,
        v3Enabled = false,
      )

    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(baseSigned, splitSigned),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.VERIFIED, preview.diagnosticReport.overallStatus)
    assertTrue(preview.canCommit)
    assertTrue(
      preview.diagnosticReport.entries.any { it.reasonCode == DiagnosticReasonCode.LINEAGE_MATCH }
    )
    assertTrue(preview.baseSigningLineage.size == 2)
  }

  @Test
  fun v1Only_vs_v2v3Schemes_areVerifiedAccurately() {
    val signer = TestApkFixtureBuilder.generateSigner("SchemeTester", 501L)
    val v1Unsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        tempFolder.newFile("v1_u.apk"),
        "com.test.v1",
        1L,
        minSdk = 24,
        targetSdk = 29,
      )
    val v1Signed =
      TestApkFixtureBuilder.signApk(
        v1Unsigned,
        tempFolder.newFile("v1.apk"),
        signer,
        v1Enabled = true,
        v2Enabled = false,
        v3Enabled = false,
      )
    val v1Verif = ApkSignatureVerifier.verify(v1Signed)
    assertTrue(v1Verif.isVerified)
    assertEquals(listOf("v1"), v1Verif.schemesVerified)

    val v23Unsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        tempFolder.newFile("v23_u.apk"),
        "com.test.v23",
        1L,
        minSdk = 24,
        targetSdk = 33,
      )
    val v23Signed =
      TestApkFixtureBuilder.signApk(
        v23Unsigned,
        tempFolder.newFile("v23.apk"),
        signer,
        v1Enabled = false,
        v2Enabled = true,
        v3Enabled = true,
      )
    val v23Verif = ApkSignatureVerifier.verify(v23Signed)
    assertTrue(v23Verif.isVerified)
    assertEquals(listOf("v2", "v3"), v23Verif.schemesVerified)
  }

  @Test
  fun containerFormats_apks_apkm_xapk_unpackFilterAndIgnoreLyingMetadataHints() {
    val signer = TestApkFixtureBuilder.generateSigner("BundleSigner", 601L)
    val realPkg = "com.test.real.bundle"
    val base = signFixture(realPkg, 300L, signer, isSplitRequired = true)
    val sArm64 = signFixture(realPkg, 300L, signer, splitName = "config.arm64_v8a", abis = listOf("arm64-v8a"))
    val sX86 = signFixture(realPkg, 300L, signer, splitName = "config.x86", abis = listOf("x86"))
    val sIn = signFixture(realPkg, 300L, signer, splitName = "config.in")
    val sFr = signFixture(realPkg, 300L, signer, splitName = "config.fr")
    val sXxhdpi = signFixture(realPkg, 300L, signer, splitName = "config.xxhdpi")
    val sMdpi = signFixture(realPkg, 300L, signer, splitName = "config.mdpi")

    val apksFile = tempFolder.newFile("bundle.apks")
    createBundleZip(
      apksFile,
      mapOf(
        "toc.pb" to "splits/base-master.apk".toByteArray(),
        "splits/base-master.apk" to base.readBytes(),
        "splits/base-arm64_v8a.apk" to sArm64.readBytes(),
        "splits/base-x86.apk" to sX86.readBytes(),
        "splits/base-in.apk" to sIn.readBytes(),
        "splits/base-fr.apk" to sFr.readBytes(),
        "splits/base-xxhdpi.apk" to sXxhdpi.readBytes(),
        "splits/base-mdpi.apk" to sMdpi.readBytes(),
      ),
    )

    val apkmFile = tempFolder.newFile("bundle.apkm")
    createBundleZip(
      apkmFile,
      mapOf(
        "info.json" to """{"pname":"com.fake.lying.hint","versioncode":999}""".toByteArray(),
        "base.apk" to base.readBytes(),
        "split_config.arm64_v8a.apk" to sArm64.readBytes(),
        "split_config.in.apk" to sIn.readBytes(),
        "split_config.xxhdpi.apk" to sXxhdpi.readBytes(),
      ),
    )

    val xapkFile = tempFolder.newFile("bundle.xapk")
    createBundleZip(
      xapkFile,
      mapOf(
        "manifest.json" to """{"package_name":"com.fake.xapk","version_code":"1"}""".toByteArray(),
        "$realPkg.apk" to base.readBytes(),
        "config.arm64_v8a.apk" to sArm64.readBytes(),
        "config.in.apk" to sIn.readBytes(),
        "config.xxhdpi.apk" to sXxhdpi.readBytes(),
      ),
    )

    val apksPreview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(apksFile),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    assertEquals("APKS", apksPreview.containerFormat)
    assertEquals(realPkg, apksPreview.packageName)
    assertEquals(setOf("config.arm64_v8a", "config.in", "config.xxhdpi"), apksPreview.splits.map { it.splitName }.toSet())
    assertTrue(apksPreview.canCommit)

    val apkmPreview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(apkmFile),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    assertEquals("APKM", apkmPreview.containerFormat)
    assertEquals(realPkg, apkmPreview.packageName)
    assertEquals(300L, apkmPreview.versionCode)

    val xapkPreview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(xapkFile),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    assertEquals("XAPK", xapkPreview.containerFormat)
    assertEquals(realPkg, xapkPreview.packageName)
    assertEquals(300L, xapkPreview.versionCode)
  }

  @Test
  fun zipSlipAttack_isRejectedBeforeWritingOutsideStaging() {
    val evilZip = tempFolder.newFile("evil.apks")
    createBundleZip(
      evilZip,
      mapOf("../../escape.apk" to "evil".toByteArray()),
    )

    val res =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(evilZip),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      )
    assertTrue(res.isFailure)
    assertTrue(res.exceptionOrNull() is DangerousZipException)
    assertFalse(File(context.cacheDir, "escape.apk").exists())
  }

  @Test
  fun atomicCommitRollback_preservesPreviousVersionWhenPersistenceFails() {
    val signer = TestApkFixtureBuilder.generateSigner("AtomicSigner", 701L)
    val pkg = "com.test.atomic"
    val v1Apk = signFixture(pkg, 10L, signer)
    val p1 =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(v1Apk),
        existingByPackageName = { repo.findPackageByPackageName(it) },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    val r1 = inspector.commitImport(p1) { repo.upsertPackage(it) }.getOrThrow()
    val originalBytes = File(r1.baseApkPath).readBytes()

    val v2Apk = signFixture(pkg, 20L, signer)
    val p2 =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(v2Apk),
        existingByPackageName = { repo.findPackageByPackageName(it) },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    val failedCommit =
      inspector.commitImport(p2) {
        throw IOException("Simulated process termination during DB commit")
      }
    assertTrue(failedCommit.isFailure)
    // Existing v1 APK and DB record must remain intact
    assertEquals(10L, repo.findPackageByPackageName(pkg)?.versionCode)
    assertTrue(File(r1.baseApkPath).readBytes().contentEquals(originalBytes))

    // Startup cleanup sweeps any stale staging directories
    File(context.cacheDir, "${ApkInspector.STAGING_FOLDER_NAME}/orphan_1").mkdirs()
    inspector.cleanupStaleStaging()
    assertFalse(File(context.cacheDir, ApkInspector.STAGING_FOLDER_NAME).exists())
  }

  @Test
  @Suppress("DEPRECATION")
  fun virtualGuestPackageManager_returnsAuthenticVerifiedCertificate() {
    val signer = TestApkFixtureBuilder.generateSigner("AuthenticApp", 801L)
    val wrongSigner = TestApkFixtureBuilder.generateSigner("OtherApp", 802L)
    val pkg = "com.test.guest.cert"
    val base = signFixture(pkg, 15L, signer)
    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(base),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    val record: VirtualPackageRecord = inspector.commitImport(preview) { repo.upsertPackage(it) }.getOrThrow()

    val inst = repo.createEmptyInstance(record.virtualPackageId, "Clone 1")
    val session =
      GuestRuntimeSession(
        sessionId = "sess_cert",
        packageRecord = record,
        instanceRecord = inst,
        storagePaths = storage.instancePaths(inst.instanceId),
        guestClassLoader = GuestClassLoaderFactory.resolveBootParent(context),
        guestResources = context.resources,
        guestApplicationInfo = context.applicationInfo,
        resourceStrategy = "TEST",
        selectedNativeAbi = "noarch",
        extractedNativeCount = 0,
      )

    val guestCtx = VirtualGuestContext(context, session, storage)
    val guestPm = guestCtx.packageManager

    val infoLegacy = guestPm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
    assertNotNull(infoLegacy.signatures)
    assertEquals(1, infoLegacy.signatures!!.size)
    assertEquals(signer.sha256, ApkSignatureVerifier.sha256Hex(infoLegacy.signatures!![0].toByteArray()))

    val infoModern = guestPm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
    assertNotNull(infoModern.signatures)
    assertEquals(signer.sha256, ApkSignatureVerifier.sha256Hex(infoModern.signatures!![0].toByteArray()))
    infoModern.signingInfo?.let { si ->
      val signers = si.apkContentsSigners
      assertTrue(signers.isNotEmpty())
      assertEquals(signer.sha256, ApkSignatureVerifier.sha256Hex(signers[0].toByteArray()))
    }

    assertEquals(PackageManager.SIGNATURE_MATCH, guestPm.checkSignatures(pkg, pkg))
    assertTrue(
      guestPm.hasSigningCertificate(
        pkg,
        signer.cert.encoded,
        PackageManager.CERT_INPUT_RAW_X509,
      )
    )
    assertFalse(
      guestPm.hasSigningCertificate(
        pkg,
        wrongSigner.cert.encoded,
        PackageManager.CERT_INPUT_RAW_X509,
      )
    )
  }

  @Test
  fun targetSdkAboveDeviceSdk_isWarningOnly_notBlocking() {
    val signer = TestApkFixtureBuilder.generateSigner("TargetTester", 901L)
    val apk = signFixture("com.test.target37", 1L, signer, minSdk = 26, targetSdk = 37)
    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(apk),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()

    assertEquals(DiagnosticStatus.VERIFIED, preview.diagnosticReport.overallStatus)
    assertTrue(preview.canCommit)
    assertTrue(preview.warnings.any { it.contains("targets API 37") })
  }

  @Test
  fun dependencyOrderedSplitClassLoader_andSeparateWindowLaunchFlags() {
    val ordered =
      GuestClassLoaderFactory.orderSplitsByDependency(
        splitNames = listOf("child_ui", "parent_core", "config.arm64_v8a"),
        splitApkPaths = listOf("/tmp/child_ui.apk", "/tmp/parent_core.apk", "/tmp/config.arm64_v8a.apk"),
        splitDependencies = mapOf("child_ui" to "parent_core"),
      )
    val names = ordered.map { it.first }
    assertTrue(names.indexOf("parent_core") < names.indexOf("child_ui"))

    val signer = TestApkFixtureBuilder.generateSigner("WindowTester", 902L)
    val pkg = "com.test.window.launch"
    val apk = signFixture(pkg, 1L, signer)
    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(apk),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    val record = inspector.commitImport(preview) { repo.upsertPackage(it) }.getOrThrow()
    val inst = repo.createEmptyInstance(record.virtualPackageId, "Work Profile")

    val capturedIntents = mutableListOf<Intent>()
    val spyContext =
      object : android.content.ContextWrapper(context) {
        override fun startActivity(intent: Intent) {
          capturedIntents += intent
        }
      }

    val launched = VirtualRuntimeManager.launchInstance(spyContext, record, inst)
    assertTrue("Expected launch to succeed: ${launched.exceptionOrNull()}", launched.isSuccess)
    assertEquals(1, capturedIntents.size)
    val flags = capturedIntents.first().flags
    assertTrue((flags and Intent.FLAG_ACTIVITY_NEW_DOCUMENT) != 0)
    assertTrue((flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK) != 0)
    assertTrue((flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
  }

  @Test
  fun dualSpaceSlotDirectories_isolateExternalAndInternalStorage_andGuestApplicationContextIsApplication() {
    val internalRoot = tempFolder.newFolder("host_internal")
    val externalAppRoot = tempFolder.newFolder("Android_data_com.jvirtu.virtual")
    val slottedStorage = VirtualStorageManager(internalRoot, externalAppRoot)
    val slottedRepo = VirtualRegistryRepository(slottedStorage)

    val signer = TestApkFixtureBuilder.generateSigner("SlotTester", 950L)
    val pkg = "com.facebook.lite"
    val apk = signFixture(pkg, 10L, signer)
    val slottedInspector = ApkInspector(context, slottedStorage)
    val preview =
      slottedInspector.stageAndInspectLocalApks(
        sourceFiles = listOf(apk),
        existingByPackageName = { null },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    val record = slottedInspector.commitImport(preview) { slottedRepo.upsertPackage(it) }.getOrThrow()

    val clone1 = slottedRepo.createEmptyInstance(record.virtualPackageId, "Clone 1")
    val clone2 = slottedRepo.createEmptyInstance(record.virtualPackageId, "Clone 2")

    assertEquals(0, clone1.slotIndex)
    assertEquals(1, clone2.slotIndex)
    assertEquals(pkg, clone1.packageName)
    assertEquals(pkg, clone2.packageName)

    val paths1 = slottedStorage.instancePaths(clone1.instanceId)
    val paths2 = slottedStorage.instancePaths(clone2.instanceId)

    assertTrue(File(internalRoot, "virtual/0/$pkg/files").exists())
    assertTrue(File(internalRoot, "virtual/1/$pkg/files").exists())
    assertTrue(File(externalAppRoot, "virtual/0/$pkg/files").exists())
    assertTrue(File(externalAppRoot, "virtual/0/$pkg/cache").exists())
    assertTrue(File(externalAppRoot, "virtual/1/$pkg/files").exists())
    assertTrue(File(externalAppRoot, "virtual/1/$pkg/cache").exists())
    assertTrue(File(externalAppRoot, "sdcard/Android/obb/$pkg").exists())

    val session1 =
      GuestRuntimeSession(
        sessionId = "sess_slot0",
        packageRecord = record,
        instanceRecord = clone1,
        storagePaths = paths1,
        guestClassLoader = GuestClassLoaderFactory.resolveBootParent(context),
        guestResources = context.resources,
        guestApplicationInfo = context.applicationInfo,
        resourceStrategy = "TEST",
        selectedNativeAbi = "noarch",
        extractedNativeCount = 0,
      )
    val session2 =
      GuestRuntimeSession(
        sessionId = "sess_slot1",
        packageRecord = record,
        instanceRecord = clone2,
        storagePaths = paths2,
        guestClassLoader = GuestClassLoaderFactory.resolveBootParent(context),
        guestResources = context.resources,
        guestApplicationInfo = context.applicationInfo,
        resourceStrategy = "TEST",
        selectedNativeAbi = "noarch",
        extractedNativeCount = 0,
      )

    val guestCtx1 = VirtualGuestContext(context, session1, slottedStorage)
    val guestCtx2 = VirtualGuestContext(context, session2, slottedStorage)

    // External files/cache must go to virtual/0/<pkg> vs virtual/1/<pkg>, never overwriting each other
    File(guestCtx1.getExternalFilesDir(null), "session.txt").writeText("user-zero")
    File(guestCtx2.getExternalFilesDir(null), "session.txt").writeText("user-one")
    assertEquals("user-zero", File(externalAppRoot, "virtual/0/$pkg/files/session.txt").readText())
    assertEquals("user-one", File(externalAppRoot, "virtual/1/$pkg/files/session.txt").readText())
    assertEquals(File(externalAppRoot, "sdcard/Android/obb/$pkg").canonicalFile, guestCtx1.obbDir.canonicalFile)

    // Guest Application instantiated & attached BEFORE ContentProviders / Application.onCreate
    val created1 =
      com.example.runtime.GuestApplicationFactory.instantiateAndAttach(
        guestClassLoader = session1.guestClassLoader,
        guestAppContext = guestCtx1,
        applicationClassName = null,
        appComponentFactoryClassName = null,
        packageId = record.virtualPackageId,
        instanceId = clone1.instanceId,
        sessionId = session1.sessionId,
      )
    session1.guestApplication = created1.application
    assertTrue(guestCtx1.applicationContext is android.app.Application)
    assertEquals(created1.application, guestCtx1.applicationContext)

    // Stub slots differ deterministically between slot 0 and slot 1
    assertEquals(
      com.example.runtime.StubActivitySingleTask1::class.java,
      com.example.runtime.StubSlotSelector.selectStubClass(
        com.example.runtime.StubSlotSelector.LAUNCH_MODE_SINGLE_TASK,
        clone1.slotIndex,
      ),
    )
    assertEquals(
      com.example.runtime.StubActivitySingleTask2::class.java,
      com.example.runtime.StubSlotSelector.selectStubClass(
        com.example.runtime.StubSlotSelector.LAUNCH_MODE_SINGLE_TASK,
        clone2.slotIndex,
      ),
    )
    assertEquals(
      com.example.runtime.StubActivityStandard::class.java,
      com.example.runtime.StubSlotSelector.selectStubClass(
        com.example.runtime.StubSlotSelector.LAUNCH_MODE_STANDARD,
        clone1.slotIndex,
      ),
    )
    assertEquals(
      com.example.runtime.StubActivityStandard2::class.java,
      com.example.runtime.StubSlotSelector.selectStubClass(
        com.example.runtime.StubSlotSelector.LAUNCH_MODE_STANDARD,
        clone2.slotIndex,
      ),
    )
  }

  private fun signFixture(
    pkg: String,
    ver: Long,
    signer: TestApkFixtureBuilder.SignerMaterial,
    minSdk: Int = 24,
    targetSdk: Int = 33,
    splitName: String? = null,
    configForSplit: String? = null,
    isFeatureSplit: Boolean = false,
    isSplitRequired: Boolean = false,
    usesSplits: List<String> = emptyList(),
    abis: List<String> = emptyList(),
  ): File {
    val tag = "${pkg}_${splitName ?: "base"}_${ver}_${System.nanoTime()}"
    val unsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        destFile = tempFolder.newFile("${tag}_u.apk"),
        packageName = pkg,
        versionCode = ver,
        minSdk = minSdk,
        targetSdk = targetSdk,
        splitName = splitName,
        configForSplit = configForSplit,
        isFeatureSplit = isFeatureSplit,
        isSplitRequired = isSplitRequired,
        usesSplits = usesSplits,
        abis = abis,
      )
    return TestApkFixtureBuilder.signApk(unsigned, tempFolder.newFile("$tag.apk"), signer)
  }

  private fun createBundleZip(dest: File, entries: Map<String, ByteArray>) {
    ZipOutputStream(dest.outputStream()).use { zip ->
      entries.forEach { (name, bytes) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
      }
    }
  }
}
