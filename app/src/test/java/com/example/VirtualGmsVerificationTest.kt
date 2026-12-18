package com.example

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.compat.PermissionBroker
import com.example.compat.VirtualGmsEngine
import com.example.compat.VirtualPackageManagerFacade
import com.example.registry.ApkInspector
import com.example.registry.ApkSignatureVerifier
import com.example.registry.DeviceSplitProfile
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.GuestClassLoaderFactory
import com.example.runtime.GuestRuntimeSession
import com.example.runtime.PerformanceManager
import com.example.runtime.VirtualGuestContext
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.VirtualStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VirtualGmsVerificationTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private lateinit var context: Context
  private lateinit var internalRoot: File
  private lateinit var externalRoot: File
  private lateinit var storage: VirtualStorageManager
  private lateinit var repo: VirtualRegistryRepository
  private lateinit var inspector: ApkInspector
  private lateinit var gmsEngine: VirtualGmsEngine
  private lateinit var facade: VirtualPackageManagerFacade

  private val arm64Profile =
    DeviceSplitProfile(
      supportedAbis = listOf("arm64-v8a"),
      processIs64Bit = true,
      densityDpi = 480,
      languageTags = listOf("id"),
    )

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    internalRoot = tempFolder.newFolder("internal")
    externalRoot = tempFolder.newFolder("external")
    storage = VirtualStorageManager(internalRoot, externalRoot)
    repo = VirtualRegistryRepository(storage)
    inspector = ApkInspector(context, storage)
    val perms = PermissionBroker(storage)
    gmsEngine = VirtualGmsEngine(context, storage, repo)
    facade = VirtualPackageManagerFacade(context, repo, perms, gmsEngine)
    VirtualRuntimeManager.initialize(
      context = context,
      storage = storage,
      registry = repo,
      permissions = perms,
      pmFacade = facade,
      perfManager = PerformanceManager(storage),
      gms = gmsEngine,
    )
  }

  @Test
  @Suppress("DEPRECATION")
  fun virtualGmsAndGsf_provisionsDualSpaceTree_andIsolatesPerSlotContext() {
    val gmsSigner = TestApkFixtureBuilder.generateSigner("GoogleGmsTest", 1101L)
    val gsfSigner = TestApkFixtureBuilder.generateSigner("GoogleGsfTest", 1102L)
    val appSigner = TestApkFixtureBuilder.generateSigner("PaidTasksTest", 1103L)

    // Import signed virtual GMS, GSF, and a Guest app (non-spoofed authentic certs)
    val gmsRecord = importSignedApk(VirtualGmsEngine.PKG_GMS, 250100L, gmsSigner)
    val gsfRecord = importSignedApk(VirtualGmsEngine.PKG_GSF, 33L, gsfSigner)
    val guestRecord = importSignedApk("com.google.android.apps.paidtasks", 100L, appSigner)

    val clone0 = repo.createEmptyInstance(guestRecord.virtualPackageId, "Akun 1")
    val clone1 = repo.createEmptyInstance(guestRecord.virtualPackageId, "Akun 2")

    val status = gmsEngine.provisionAllSlotsAndSystem()
    assertTrue(status.enabled)
    assertTrue(status.systemMetadataReady)
    assertTrue(0 in status.provisionedSlots)
    assertTrue(1 in status.provisionedSlots)
    assertEquals("VIRTUAL_IMPORTED_APK", status.gms.sourceMode)
    assertEquals("VIRTUAL_IMPORTED_APK", status.gsf.sourceMode)
    assertEquals(gmsRecord.signerDigests.first(), status.gms.signerSha256)
    assertEquals(gsfRecord.signerDigests.first(), status.gsf.signerSha256)

    // Verify DualSpace-style directory structure inside files/virtual/
    assertTrue(File(internalRoot, "virtual/data/app/com.google.android.gms/package.ini").exists())
    assertTrue(File(internalRoot, "virtual/data/app/com.google.android.gms/signature.ini").exists())
    assertTrue(File(internalRoot, "virtual/data/app/com.google.android.gsf/package.ini").exists())
    assertTrue(File(internalRoot, "virtual/data/system/packages.ini").exists())
    assertTrue(File(internalRoot, "virtual/data/system/uid-list.ini").exists())
    assertTrue(File(internalRoot, "virtual/data/system/users/userlist.xml").exists())
    assertTrue(File(internalRoot, "virtual/data/user/0/com.google.android.gms/app_chimera").exists())
    assertTrue(File(internalRoot, "virtual/data/user/1/com.google.android.gms/app_chimera").exists())
    assertTrue(File(internalRoot, "virtual/data/user_de/0/com.google.android.gms/app_chimera/m").exists())
    assertTrue(File(internalRoot, "virtual/data/user_de/1/com.google.android.gsf/shared_prefs/gservices-direboot-cache.xml").exists())

    val session0 = buildSession("s0", guestRecord, clone0)
    val session1 = buildSession("s1", guestRecord, clone1)
    val guestCtx0 = VirtualGuestContext(context, session0, storage)
    val guestCtx1 = VirtualGuestContext(context, session1, storage)

    // 1. Device-protected storage context maps to virtual/data/user_de/<slot>/<guestPkg>
    val deCtx0 = guestCtx0.createDeviceProtectedStorageContext()
    val deCtx1 = guestCtx1.createDeviceProtectedStorageContext()
    assertTrue(deCtx0.isDeviceProtectedStorage)
    assertFalse(guestCtx0.isDeviceProtectedStorage)
    File(deCtx0.filesDir, "de_marker.txt").writeText("slot0-de")
    File(deCtx1.filesDir, "de_marker.txt").writeText("slot1-de")
    assertNotEquals(deCtx0.filesDir.canonicalPath, deCtx1.filesDir.canonicalPath)
    assertEquals(
      "slot0-de",
      File(internalRoot, "virtual/data/user_de/0/com.google.android.apps.paidtasks/files/de_marker.txt").readText(),
    )
    assertEquals(
      "slot1-de",
      File(internalRoot, "virtual/data/user_de/1/com.google.android.apps.paidtasks/files/de_marker.txt").readText(),
    )

    // 2. Guest calling createPackageContext("com.google.android.gms") gets slot-isolated GMS context
    val gmsCtx0 = guestCtx0.createPackageContext(VirtualGmsEngine.PKG_GMS, Context.CONTEXT_IGNORE_SECURITY)
    val gmsCtx1 = guestCtx1.createPackageContext(VirtualGmsEngine.PKG_GMS, Context.CONTEXT_IGNORE_SECURITY)
    assertEquals(VirtualGmsEngine.PKG_GMS, gmsCtx0.packageName)
    assertEquals(VirtualGmsEngine.PKG_GMS, gmsCtx1.packageName)

    gmsCtx0.getSharedPreferences("phenotype_cache", Context.MODE_PRIVATE).edit().putString("acc", "a@gmail.com").commit()
    gmsCtx1.getSharedPreferences("phenotype_cache", Context.MODE_PRIVATE).edit().putString("acc", "b@gmail.com").commit()
    assertEquals(
      "a@gmail.com",
      gmsCtx0.getSharedPreferences("phenotype_cache", Context.MODE_PRIVATE).getString("acc", null),
    )
    assertEquals(
      "b@gmail.com",
      gmsCtx1.getSharedPreferences("phenotype_cache", Context.MODE_PRIVATE).getString("acc", null),
    )

    val gmsDe0 = gmsCtx0.createDeviceProtectedStorageContext()
    assertTrue(gmsDe0.isDeviceProtectedStorage)
    assertTrue(gmsDe0.dataDir.canonicalPath.contains("user_de${File.separator}0${File.separator}com.google.android.gms"))

    // 3. VirtualGuestPackageManager returns authentic GMS certificate & slot-redirected dataDir
    val pm0 = guestCtx0.packageManager
    val gmsPkgInfo = pm0.getPackageInfo(VirtualGmsEngine.PKG_GMS, PackageManager.GET_SIGNATURES)
    assertNotNull(gmsPkgInfo.signatures)
    assertEquals(
      gmsSigner.sha256,
      ApkSignatureVerifier.sha256Hex(gmsPkgInfo.signatures!![0].toByteArray()),
    )
    val gsfAppInfo1 = guestCtx1.packageManager.getApplicationInfo(VirtualGmsEngine.PKG_GSF, 0)
    assertEquals(
      File(internalRoot, "virtual/data/user/1/com.google.android.gsf").canonicalPath,
      File(gsfAppInfo1.dataDir).canonicalPath,
    )
  }

  private fun importSignedApk(
    pkgName: String,
    versionCode: Long,
    signer: TestApkFixtureBuilder.SignerMaterial,
  ): com.example.registry.VirtualPackageRecord {
    val unsigned =
      TestApkFixtureBuilder.buildUnsignedApk(
        destFile = tempFolder.newFile("${pkgName}_u_${System.nanoTime()}.apk"),
        packageName = pkgName,
        versionCode = versionCode,
      )
    val signed = TestApkFixtureBuilder.signApk(unsigned, tempFolder.newFile("${pkgName}_${System.nanoTime()}.apk"), signer)
    val preview =
      inspector.stageAndInspectLocalApks(
        sourceFiles = listOf(signed),
        existingByPackageName = { repo.findPackageByPackageName(it) },
        deviceProfileOverride = arm64Profile,
        deviceSdkInt = 33,
      ).getOrThrow()
    return inspector.commitImport(preview) { repo.upsertPackage(it) }.getOrThrow()
  }

  private fun buildSession(
    id: String,
    pkg: com.example.registry.VirtualPackageRecord,
    inst: com.example.registry.VirtualInstanceRecord,
  ): GuestRuntimeSession =
    GuestRuntimeSession(
      sessionId = id,
      packageRecord = pkg,
      instanceRecord = inst,
      storagePaths = storage.instancePaths(inst.instanceId),
      guestClassLoader = GuestClassLoaderFactory.resolveBootParent(context),
      guestResources = context.resources,
      guestApplicationInfo = context.applicationInfo,
      resourceStrategy = "TEST",
      selectedNativeAbi = "noarch",
      extractedNativeCount = 0,
    )
}
