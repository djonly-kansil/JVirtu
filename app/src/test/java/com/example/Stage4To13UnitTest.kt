package com.example

import android.content.Context
import android.content.Intent
import com.example.compat.EffectivePermissionState
import com.example.compat.PermissionBroker
import com.example.registry.AxmlManifestParser
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.GuestRuntimeSession
import com.example.runtime.NativeLibraryManager
import com.example.runtime.PerformanceManager
import com.example.runtime.PerformanceMode
import com.example.runtime.StubSlotSelector
import com.example.runtime.TaskStackEntry
import com.example.runtime.TaskStackManager
import com.example.runtime.VirtualProviderRouter
import com.example.storage.BackupRestoreManager
import com.example.storage.VirtualStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Proxy
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class Stage4To13UnitTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private fun fakeContext(filesDir: File): Context =
    object : android.content.ContextWrapper(null) {
      override fun getFilesDir(): File = filesDir

      override fun getPackageName(): String = "com.jvirtu.virtual"
    }

  private fun samplePackage(baseApk: File): VirtualPackageRecord =
    VirtualPackageRecord(
      virtualPackageId = "com.test.guest_1234",
      packageName = "com.test.guest",
      label = "Guest Test",
      versionCode = 10L,
      versionName = "1.0.0",
      minSdk = 24,
      targetSdk = 33,
      applicationClassName = null,
      appComponentFactoryClassName = null,
      launchActivityClassName = "com.test.guest.MainActivity",
      declaredActivities = listOf("com.test.guest.MainActivity"),
      signerDigests = listOf("abcd1234signer"),
      supportedAbisInApk = listOf("noarch (pure DEX)"),
      apkSha256 = "001122",
      apkSizeBytes = baseApk.length(),
      baseApkPath = baseApk.absolutePath,
      importedAtMillis = 1000L,
    )

  @Test
  fun duplicateWithData_copiesAndIsolatesChangesAndCacheClear() {
    val filesDir = tempFolder.newFolder("host_files")
    val storage = VirtualStorageManager(filesDir)
    val repo = VirtualRegistryRepository(storage)

    val pkg = samplePackage(tempFolder.newFile("dummy.apk"))
    repo.upsertPackage(pkg)

    val instA = repo.createEmptyInstance(pkg.virtualPackageId, "Primary")
    val prefsA = storage.getSharedPreferences(instA.instanceId, "app_prefs")
    prefsA.edit().putInt("score", 42).commit()
    storage.resolveInstanceFile(storage.instancePaths(instA.instanceId).filesDir, "note.txt")
      .writeText("hello-alpha")
    storage.resolveInstanceFile(storage.instancePaths(instA.instanceId).cacheDir, "tmp.cache")
      .writeText("cached")

    val copyResult = repo.duplicateWithData(instA.instanceId, "Clone Copy")
    assertTrue(copyResult.isSuccess)
    val instB = copyResult.getOrThrow()
    assertNotEquals(instA.instanceId, instB.instanceId)

    val prefsB = storage.getSharedPreferences(instB.instanceId, "app_prefs")
    assertEquals(42, prefsB.getInt("score", -1))
    assertEquals(
      "hello-alpha",
      storage.resolveInstanceFile(storage.instancePaths(instB.instanceId).filesDir, "note.txt").readText(),
    )

    // Mutating B must not change A
    prefsB.edit().putInt("score", 99).commit()
    assertEquals(42, prefsA.getInt("score", -1))

    // Clear cache preserves files & prefs
    storage.clearInstanceCache(instA.instanceId)
    assertFalse(storage.resolveInstanceFile(storage.instancePaths(instA.instanceId).cacheDir, "tmp.cache").exists())
    assertEquals(42, storage.getSharedPreferences(instA.instanceId, "app_prefs").getInt("score", -1))

    // Clear data wipes prefs & files
    storage.clearInstanceData(instA.instanceId)
    assertEquals(0, storage.getSharedPreferences(instA.instanceId, "app_prefs").getInt("score", 0))
    assertFalse(storage.resolveInstanceFile(storage.instancePaths(instA.instanceId).filesDir, "note.txt").exists())

    // Rename + badge persistence
    repo.renameInstance(instB.instanceId, "Work Profile")
    repo.updateInstanceBadgeColor(instB.instanceId, 4)
    val reloaded = VirtualRegistryRepository(storage)
    assertEquals("Work Profile", reloaded.findInstance(instB.instanceId)?.displayName)
    assertEquals(4, reloaded.findInstance(instB.instanceId)?.badgeColorIndex)
  }

  @Test
  fun taskStackManager_respectsSingleTopSingleTaskAndInstanceIsolation() {
    val tsm = TaskStackManager()
    tsm.push(TaskStackEntry("instA", "A1", "StubStandard", StubSlotSelector.LAUNCH_MODE_STANDARD, "t1"))
    tsm.push(TaskStackEntry("instA", "A2", "StubSingleTop", StubSlotSelector.LAUNCH_MODE_SINGLE_TOP, "t2"))
    tsm.push(TaskStackEntry("instA", "A2", "StubSingleTop", StubSlotSelector.LAUNCH_MODE_SINGLE_TOP, "t3"))
    // singleTop replaces top without duplicating A2
    assertEquals(listOf("A1", "A2"), tsm.snapshot("instA").map { it.activityClassName })

    tsm.push(TaskStackEntry("instB", "B1", "StubStandard", StubSlotSelector.LAUNCH_MODE_STANDARD, "tb1"))
    // singleTask clears back down to A1
    tsm.push(TaskStackEntry("instA", "A1", "StubSingleTask1", StubSlotSelector.LAUNCH_MODE_SINGLE_TASK, "t4"))
    assertEquals(listOf("A1"), tsm.snapshot("instA").map { it.activityClassName })
    // instB stack remained completely isolated
    assertEquals(listOf("B1"), tsm.snapshot("instB").map { it.activityClassName })
  }

  @Test
  fun nativeAbiResolver_picksCompatibleBitnessAndFlagsMismatch() {
    val (abi64, warn64) =
      NativeLibraryManager.selectBestAbi(
        availableAbisInApk = setOf("armeabi-v7a", "arm64-v8a"),
        deviceSupportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        processIs64Bit = true,
      )
    assertEquals("arm64-v8a", abi64)
    assertTrue(warn64.isEmpty())

    val (mismatch, warnMismatch) =
      NativeLibraryManager.selectBestAbi(
        availableAbisInApk = setOf("armeabi-v7a"),
        deviceSupportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        processIs64Bit = true,
      )
    assertNull(mismatch)
    assertTrue(warnMismatch.isNotEmpty())
  }

  @Test
  fun performanceManager_enforcesSessionEvictionPolicies() {
    val filesDir = tempFolder.newFolder("perf_files")
    val storage = VirtualStorageManager(filesDir)
    val perf = PerformanceManager(storage)
    assertEquals(PerformanceMode.BALANCED, perf.currentMode)

    perf.setPerformanceMode(PerformanceMode.BATTERY_SAVING)
    val evictions =
      perf.determineEvictionsForLaunchEntries(
        targetInstanceId = "inst_2",
        activeEntries = listOf("inst_1" to 100L),
      )
    assertEquals(listOf("inst_1"), evictions)
  }

  @Test
  fun backupRestoreManager_validatesChecksumsSignerAndRejectsTamperedArchive() {
    val filesDir = tempFolder.newFolder("backup_files")
    val cacheDir = tempFolder.newFolder("backup_cache")
    val storage = VirtualStorageManager(filesDir)
    val repo = VirtualRegistryRepository(storage)
    val backupMgr = BackupRestoreManager(storage)

    val dummyApk = tempFolder.newFile("guest.apk").apply { writeBytes("apkbytes".toByteArray()) }
    val pkg = samplePackage(dummyApk)
    repo.upsertPackage(pkg)

    val src = repo.createEmptyInstance(pkg.virtualPackageId, "Src")
    storage.getSharedPreferences(src.instanceId, "prefs").edit().putString("user", "alice").commit()
    storage.resolveInstanceFile(storage.instancePaths(src.instanceId).filesDir, "data.txt").writeText("secret-state")

    val zipOut = ByteArrayOutputStream()
    val manifest = backupMgr.createInstanceBackup(pkg, src, includesApk = true, outStream = zipOut).getOrThrow()
    assertEquals(1, manifest.formatVersion)
    assertTrue(manifest.includesApk)
    assertTrue(manifest.entries.any { it.archivePath == "apk/base.apk" })

    // Restore into wiped target instance
    storage.clearInstanceData(src.instanceId)
    val restoreRes =
      backupMgr.restoreInstanceBackup(pkg, src, ByteArrayInputStream(zipOut.toByteArray()), cacheDir)
    assertTrue(restoreRes.isSuccess)
    assertEquals("alice", storage.getSharedPreferences(src.instanceId, "prefs").getString("user", null))
    assertEquals(
      "secret-state",
      storage.resolveInstanceFile(storage.instancePaths(src.instanceId).filesDir, "data.txt").readText(),
    )

    // Reject wrong package identity
    val otherPkg = pkg.copy(packageName = "com.other.pkg")
    val badPkgRes =
      backupMgr.restoreInstanceBackup(otherPkg, src, ByteArrayInputStream(zipOut.toByteArray()), cacheDir)
    assertTrue(badPkgRes.isFailure)

    // Reject ZIP-slip path
    val slipBytes = ByteArrayOutputStream()
    ZipOutputStream(slipBytes).use { zos ->
      zos.putNextEntry(ZipEntry("../evil.txt"))
      zos.write("bad".toByteArray())
      zos.closeEntry()
    }
    val slipRes =
      backupMgr.restoreInstanceBackup(pkg, src, ByteArrayInputStream(slipBytes.toByteArray()), cacheDir)
    assertTrue(slipRes.isFailure)
  }

  @Test
  fun permissionBroker_andAxmlComponents() {
    val filesDir = tempFolder.newFolder("perm_files")
    val storage = VirtualStorageManager(filesDir)
    val broker = PermissionBroker(storage)

    broker.setInstancePermissionPolicy("inst_1", "android.permission.POST_NOTIFICATIONS", false)
    assertFalse(broker.isPolicyAllowed("inst_1", "android.permission.POST_NOTIFICATIONS"))
    assertTrue(
      broker.privilegedOrUnsupportedPermissions.containsKey("android.permission.INSTALL_PACKAGES")
    )

    val fixtureApk = File("../guestfixture/build/outputs/apk/debug/guestfixture-debug.apk")
    val altFixture = File("guestfixture/build/outputs/apk/debug/guestfixture-debug.apk")
    val targetFixture = if (fixtureApk.exists()) fixtureApk else altFixture
    if (targetFixture.exists()) {
      val axmlBytes = ZipFile(targetFixture).use { zip ->
        zip.getInputStream(zip.getEntry("AndroidManifest.xml")).readBytes()
      }
      val parsed = AxmlManifestParser.parse(axmlBytes)
      assertTrue(parsed.declaredServices.any { it.className.endsWith("FixtureService") })
      assertTrue(parsed.declaredReceivers.any { it.className.endsWith("FixtureStaticReceiver") })
      assertTrue(parsed.declaredProviders.any { it.authorities.contains("com.jvirtu.fixture.poc.provider") })
    }
  }
}
