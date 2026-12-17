package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupRestoreManager
import com.example.backup.RestoreOutcome
import com.example.core.model.InstanceRuntimeState
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.JVirtuDatabase
import com.example.data.db.VirtualInstanceEntity
import com.example.importer.ApkAnalyzer
import com.example.importer.ApkImporter
import com.example.importer.ImportCommitResult
import com.example.runtime.AbiNativeResolver
import com.example.runtime.ResolvedVirtualIntent
import com.example.runtime.VirtualIntentRouter
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.InstanceSharedPreferences
import com.example.storage.VirtualStorageManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VirtualEngineTest {
  private lateinit var context: Application
  private lateinit var db: JVirtuDatabase
  private lateinit var storage: VirtualStorageManager
  private lateinit var analyzer: ApkAnalyzer
  private lateinit var importer: ApkImporter

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, JVirtuDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    storage = VirtualStorageManager(context)
    analyzer = ApkAnalyzer(context)
    importer = ApkImporter(
      context = context,
      storage = storage,
      analyzer = analyzer,
      packageDao = db.virtualPackageDao(),
      instanceDao = db.virtualInstanceDao(),
    )
  }

  @After
  fun tearDown() {
    db.close()
  }

  private fun extractBundledFixtureApk(): File {
    val stage = storage.createStagingSessionDir()
    val out = File(stage, "guest_fixture.apk")
    context.assets.open(ApkImporter.BUNDLED_FIXTURE_ASSET).use { input ->
      out.outputStream().use { output -> input.copyTo(output) }
    }
    return out
  }

  @Test(expected = IllegalArgumentException::class)
  fun `storage rejects path traversal attempts`() {
    storage.resolveSafeChild(storage.instancesRoot, "../../etc/passwd")
  }

  @Test
  fun `multi-instance shared prefs and files remain isolated and survive duplicate`() {
    val layoutA = storage.getInstanceLayout("inst_alpha")
    val layoutB = storage.getInstanceLayout("inst_beta")

    val prefsA = InstanceSharedPreferences(File(layoutA.sharedPrefsDir, "fixture_prefs.xml"))
    val prefsB = InstanceSharedPreferences(File(layoutB.sharedPrefsDir, "fixture_prefs.xml"))

    prefsA.edit().putInt("counter", 7).putString("tag", "alpha").commit()
    prefsB.edit().putInt("counter", 42).putString("tag", "beta").commit()

    File(layoutA.filesDir, "fixture_note.txt").writeText("alpha_data")
    File(layoutB.filesDir, "fixture_note.txt").writeText("beta_data")

    // Re-open fresh XML instances to verify disk persistence & isolation
    val reopenedA = InstanceSharedPreferences(File(layoutA.sharedPrefsDir, "fixture_prefs.xml"))
    val reopenedB = InstanceSharedPreferences(File(layoutB.sharedPrefsDir, "fixture_prefs.xml"))

    assertEquals(7, reopenedA.getInt("counter", -1))
    assertEquals(42, reopenedB.getInt("counter", -1))
    assertEquals("alpha_data", File(layoutA.filesDir, "fixture_note.txt").readText())
    assertEquals("beta_data", File(layoutB.filesDir, "fixture_note.txt").readText())

    // Duplicate A -> C with data
    storage.copyInstanceData("inst_alpha", "inst_gamma")
    val layoutC = storage.getInstanceLayout("inst_gamma")
    val prefsC = InstanceSharedPreferences(File(layoutC.sharedPrefsDir, "fixture_prefs.xml"))
    assertEquals(7, prefsC.getInt("counter", -1))
    assertEquals("alpha_data", File(layoutC.filesDir, "fixture_note.txt").readText())

    // Delete B and verify A remains intact
    storage.deleteInstanceDirectory("inst_beta")
    assertTrue(File(layoutA.filesDir, "fixture_note.txt").exists())
    assertFalse(File(layoutB.filesDir, "fixture_note.txt").exists())
  }

  @Test
  fun `fixture APK inspection and virtual import enforce signer checks without OS install`() = runBlocking {
    val apk = extractBundledFixtureApk()
    val inspection = analyzer.inspectApkFiles(listOf(apk))

    assertEquals("com.jvirtu.fixture.basic", inspection.packageName)
    assertEquals(1L, inspection.versionCode)
    assertTrue(inspection.primarySignerDigest.isNotBlank())
    assertTrue(inspection.components.activities.any { it.endsWith("FixtureMainActivity") })
    assertTrue(inspection.components.activities.any { it.endsWith("FixtureSecondActivity") })
    assertTrue(inspection.components.services.any { it.endsWith("FixtureProbeService") })
    assertTrue(inspection.components.providers.any { it.endsWith("FixtureContentProvider") })

    val result = importer.commitStagedImport(inspection, createDefaultInstance = true)
    assertTrue(result is ImportCommitResult.Success)
    val committed = result as ImportCommitResult.Success
    assertFalse(committed.isUpdate)

    // Verify Guest package is NOT installed in Android OS PackageManager
    val osInstalled = runCatching {
      context.packageManager.getPackageInfo(
        "com.jvirtu.fixture.basic",
        PackageManager.PackageInfoFlags.of(0L),
      )
    }.isSuccess
    assertFalse("Guest APK must never be installed into system PackageManager", osInstalled)

    // Verify signer mismatch blocks update
    val tamperedInspection = inspection.copy(
      primarySignerDigest = "deadbeef00000000",
      stagedFiles = listOf(extractBundledFixtureApk().absolutePath),
    )
    val blocked = importer.commitStagedImport(tamperedInspection, createDefaultInstance = false)
    assertTrue(blocked is ImportCommitResult.Blocked)
  }

  @Test
  fun `intent router namespaces PendingIntent mutability and routes Guest activities`() = runBlocking {
    val apk = extractBundledFixtureApk()
    val inspection = analyzer.inspectApkFiles(listOf(apk))
    val committed = importer.commitStagedImport(inspection, createDefaultInstance = true)
      as ImportCommitResult.Success

    val router = VirtualIntentRouter()
    val guestIntent = Intent().setClassName(
      "com.jvirtu.fixture.basic",
      "com.jvirtu.fixture.basic.FixtureSecondActivity",
    )
    val resolved = router.resolveActivityIntent(
      hostContext = context,
      instanceId = committed.initialInstance!!.instanceId,
      slot = RuntimeProcessSlot.GUEST_0,
      guestPackage = committed.packageEntity,
      guestIntent = guestIntent,
    )

    assertTrue(resolved is ResolvedVirtualIntent.GuestActivity)
    val ga = resolved as ResolvedVirtualIntent.GuestActivity
    assertEquals("com.jvirtu.fixture.basic.FixtureSecondActivity", ga.targetComponentClass)
    assertEquals(
      committed.initialInstance.instanceId,
      ga.stubIntent.getStringExtra(VirtualIntentRouter.EXTRA_INSTANCE_ID),
    )
    val enforcedFlags = router.enforceAndroid13Mutability(0)
    assertNotEquals(0, enforcedFlags and android.app.PendingIntent.FLAG_IMMUTABLE)
  }

  @Test
  fun `backup and restore roundtrip verifies archive and preserves instance data`() = runBlocking {
    val apk = extractBundledFixtureApk()
    val inspection = analyzer.inspectApkFiles(listOf(apk))
    val committed = importer.commitStagedImport(inspection, createDefaultInstance = true)
      as ImportCommitResult.Success
    val inst = committed.initialInstance!!

    // Persist into JVirtuDatabase singleton because BackupRestoreManager reads it
    val singletonDb = JVirtuDatabase.getInstance(context)
    singletonDb.virtualPackageDao().upsert(committed.packageEntity)
    singletonDb.virtualInstanceDao().upsert(inst)

    val layout = storage.getInstanceLayout(inst.instanceId)
    File(layout.filesDir, "fixture_note.txt").writeText("backup_payload_ok")
    InstanceSharedPreferences(File(layout.sharedPrefsDir, "fixture_prefs.xml"))
      .edit().putInt("counter", 99).commit()

    val backupFile = File(context.cacheDir, "test_backup.zip")
    val backupMgr = BackupRestoreManager(context, singletonDb, storage)
    val created = backupMgr.createInstanceBackupZip(
      instanceId = inst.instanceId,
      destinationUri = Uri.fromFile(backupFile),
      includeApk = false,
    )
    assertTrue(created.isSuccess)
    assertTrue(backupFile.exists())

    val restored = backupMgr.restoreInstanceFromZip(Uri.fromFile(backupFile))
    assertTrue(restored is RestoreOutcome.Success)
    val ok = restored as RestoreOutcome.Success
    val restoredLayout = storage.getInstanceLayout(ok.restoredInstance.instanceId)
    assertEquals("backup_payload_ok", File(restoredLayout.filesDir, "fixture_note.txt").readText())
    val restoredPrefs = InstanceSharedPreferences(File(restoredLayout.sharedPrefsDir, "fixture_prefs.xml"))
    assertEquals(99, restoredPrefs.getInt("counter", -1))
  }

  @Test
  fun `native ABI resolver handles noarch APK gracefully`() {
    val apk = extractBundledFixtureApk()
    val resolver = AbiNativeResolver(storage)
    val report = resolver.prepareNativeLibraries("pkg_noarch", listOf(apk))
    assertTrue(report.apkAvailableAbis.isEmpty())
    assertTrue(report.extractedLibraries.isEmpty())
    assertTrue(report.warnings.isEmpty())
  }
}
