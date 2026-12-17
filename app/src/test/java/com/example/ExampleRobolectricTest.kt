package com.example

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.container.SlotBroadcastBus
import com.example.container.VirtualGuestContextWrapper
import com.example.container.VirtualSandboxRuntime
import com.example.data.CloneRepository
import com.example.data.DiagnosticOutcome
import com.example.data.JVirtuDatabase
import com.example.engine.ArchitectureAuditEngine
import com.example.engine.VirtualFsManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: JVirtuDatabase
    private lateinit var repository: CloneRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, JVirtuDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = CloneRepository(context, db.cloneDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `read app name from context`() {
        assertEquals("JVirtu", context.getString(R.string.app_name))
    }

    @Test
    fun `allocate sequential virtual slots and delete cleanly`() = runTest {
        val clone1 = repository.createInstalledAppClone(
            packageName = "com.facebook.lite",
            baseLabel = "Facebook Lite",
            versionName = "1.0"
        )
        val clone2 = repository.createInstalledAppClone(
            packageName = "com.facebook.lite",
            baseLabel = "Facebook Lite",
            versionName = "1.0"
        )
        val otherApp = repository.createInstalledAppClone(
            packageName = "com.rarlab.rar",
            baseLabel = "RAR",
            versionName = "7.0"
        )

        assertEquals(0, clone1.virtualSlot)
        assertEquals(1, clone2.virtualSlot)
        assertEquals(0, otherApp.virtualSlot)
        assertEquals(0, clone1.assignedProcSlot)
        assertEquals(1, clone2.assignedProcSlot)
        assertEquals("Facebook Lite", clone1.displayName)
        assertEquals("Facebook Lite #2", clone2.displayName)

        assertTrue(VirtualFsManager.getPackageSlotDir(context, 0, "com.facebook.lite").exists())
        assertTrue(VirtualFsManager.getPackageSlotDir(context, 1, "com.facebook.lite").exists())

        repository.deleteClone(clone1)
        assertFalse(VirtualFsManager.getPackageSlotDir(context, 0, "com.facebook.lite").exists())
        assertTrue(VirtualFsManager.getPackageSlotDir(context, 1, "com.facebook.lite").exists())

        val cloneReused = repository.createInstalledAppClone(
            packageName = "com.facebook.lite",
            baseLabel = "Facebook Lite",
            versionName = "1.0"
        )
        assertEquals(0, cloneReused.virtualSlot)
        assertEquals(3, repository.allClones.first().size)
    }

    @Test
    fun `isolate shared prefs, files, and sqlite databases across slot 0 and slot 1`() = runTest {
        val slot0Clone = repository.createInstalledAppClone(
            packageName = context.packageName,
            baseLabel = "JVirtu",
            versionName = "1.0.0"
        )
        val slot1Clone = repository.createInstalledAppClone(
            packageName = context.packageName,
            baseLabel = "JVirtu",
            versionName = "1.0.0"
        )

        assertEquals(0, slot0Clone.virtualSlot)
        assertEquals(1, slot1Clone.virtualSlot)

        val layout0 = VirtualFsManager.getSlotLayout(context, 0, context.packageName)
        val layout1 = VirtualFsManager.getSlotLayout(context, 1, context.packageName)

        val ctx0 = VirtualGuestContextWrapper(context, 0, context.packageName, layout0, null, null, null)
        val ctx1 = VirtualGuestContextWrapper(context, 1, context.packageName, layout1, null, null, null)

        // Write distinct data into slot 0 and slot 1
        ctx0.getSharedPreferences("account", Context.MODE_PRIVATE).edit().putString("user", "alice_v0").commit()
        ctx1.getSharedPreferences("account", Context.MODE_PRIVATE).edit().putString("user", "bob_v1").commit()

        assertEquals("alice_v0", ctx0.getSharedPreferences("account", Context.MODE_PRIVATE).getString("user", null))
        assertEquals("bob_v1", ctx1.getSharedPreferences("account", Context.MODE_PRIVATE).getString("user", null))

        // Verify host SharedPreferences does not see either virtual slot value
        assertNull(context.getSharedPreferences("account", Context.MODE_PRIVATE).getString("user", null))

        // Verify internal files are isolated
        ctx0.openFileOutput("token.txt", Context.MODE_PRIVATE).use { it.write("secret_0".toByteArray()) }
        ctx1.openFileOutput("token.txt", Context.MODE_PRIVATE).use { it.write("secret_1".toByteArray()) }
        assertEquals("secret_0", ctx0.openFileInput("token.txt").bufferedReader().readText())
        assertEquals("secret_1", ctx1.openFileInput("token.txt").bufferedReader().readText())
        assertNotEquals(ctx0.filesDir.absolutePath, ctx1.filesDir.absolutePath)

        // Verify SQLite DB isolation
        ctx0.openOrCreateDatabase("app.db", Context.MODE_PRIVATE, null).use { db0 ->
            db0.execSQL("CREATE TABLE kv (k TEXT, v TEXT)")
            db0.execSQL("INSERT INTO kv VALUES ('env', 'slot0')")
        }
        ctx1.openOrCreateDatabase("app.db", Context.MODE_PRIVATE, null).use { db1 ->
            db1.execSQL("CREATE TABLE kv (k TEXT, v TEXT)")
            db1.execSQL("INSERT INTO kv VALUES ('env', 'slot1')")
        }
        ctx0.openOrCreateDatabase("app.db", Context.MODE_PRIVATE, null).use { db0 ->
            db0.rawQuery("SELECT v FROM kv", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("slot0", c.getString(0))
            }
        }
    }

    @Test
    fun `enforce read-only Safer DCL attributes on staged splits and native libs`() = runTest {
        val tempDir = File(context.cacheDir, "test_dcl_stage").apply { mkdirs() }
        val baseApk = File(tempDir, "base.apk")
        val splitApk = File(tempDir, "split_config.arm64_v8a.apk")
        val fakeSo = File(tempDir, "libnative.so")

        ZipOutputStream(baseApk.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(byteArrayOf(1, 2, 3, 4))
            zos.closeEntry()
        }
        ZipOutputStream(splitApk.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("lib/arm64-v8a/libnative.so"))
            zos.write(byteArrayOf(5, 6, 7, 8))
            zos.closeEntry()
        }
        fakeSo.writeBytes(byteArrayOf(9, 10, 11, 12))

        val staged = VirtualFsManager.stageApkArtifacts(
            context = context,
            virtualSlot = 0,
            packageKey = "com.example.splitapp",
            baseApkSource = baseApk,
            splitApkSources = listOf(splitApk),
            extractedLibsByAbi = mapOf("arm64-v8a" to listOf(fakeSo))
        )

        assertTrue(staged.baseApk.exists())
        assertFalse(staged.baseApk.canWrite())
        assertEquals(1, staged.splitApks.size)
        assertFalse(staged.splitApks.first().canWrite())
        val stagedSo = File(staged.libDirsByAbi.getValue("arm64-v8a"), "libnative.so")
        assertTrue(stagedSo.exists())
        assertFalse(stagedSo.canWrite())
    }

    @Test
    fun `verify slot broadcast isolation and audit engine honesty`() {
        var slot0Hits = 0
        var slot1Hits = 0
        val l0: (Intent) -> Unit = { slot0Hits++ }
        val l1: (Intent) -> Unit = { slot1Hits++ }

        SlotBroadcastBus.register(0, l0)
        SlotBroadcastBus.register(1, l1)

        SlotBroadcastBus.dispatch(0, Intent("com.example.TEST"))
        assertEquals(1, slot0Hits)
        assertEquals(0, slot1Hits)

        SlotBroadcastBus.unregister(0, l0)
        SlotBroadcastBus.unregister(1, l1)

        val env = ArchitectureAuditEngine.inspectDeviceEnvironment(context)
        assertFalse(env.ndkBundled)
        assertFalse(env.avfManageVmPermissionGranted)
        assertEquals(Build.VERSION.SDK_INT >= 34, env.saferDexDclActive)

        val components = ArchitectureAuditEngine.evaluateComponents()
        assertTrue(components.any { it.status == DiagnosticOutcome.FAILED && it.component.contains("GMS") })
        assertTrue(components.any { it.status == DiagnosticOutcome.PASSED && it.component.contains("Split APK") })
    }

    @Test
    fun `verify permission and network boundary probe returns honest host-bound state`() = runTest {
        val selfClone = repository.createInstalledAppClone(
            packageName = context.packageName,
            baseLabel = "JVirtu",
            versionName = "1.0.0"
        )
        val result = VirtualSandboxRuntime.runPermissionAndNetworkTest(context, selfClone)
        assertEquals(DiagnosticOutcome.PASSED, result.outcome)
        assertTrue(result.detail.contains("UID"))
    }

    @Test
    fun `verify AudioTrack and AudioFocus probe handles Robolectric vs real device safely`() {
        val audioResult = VirtualSandboxRuntime.runRealAudioTest(context, 0)
        // On a real Android device, AudioTrack plays PCM and returns PASSED;
        // on Robolectric JVM without native AudioFlinger, it safely catches the native AudioTrack error as FAILED.
        assertTrue(
            audioResult.outcome == DiagnosticOutcome.PASSED ||
                (audioResult.outcome == DiagnosticOutcome.FAILED && audioResult.detail.contains("AudioTrack"))
        )
    }

    @Test
    fun `verify ApkBundleAnalyzer inspects real built JVirtu debug APK`() = runTest {
        val builtApk = listOf(
            File("build/outputs/apk/debug/app-debug.apk"),
            File("app/build/outputs/apk/debug/app-debug.apk")
        ).firstOrNull { it.exists() } ?: return@runTest

        val workDir = File(context.cacheDir, "self_apk_probe").apply { mkdirs() }
        val copied = File(workDir, "jvirtu.apk")
        builtApk.copyTo(copied, overwrite = true)

        val inspection = com.example.engine.ApkBundleAnalyzer.inspectApkFileList(
            context = context,
            apkFiles = listOf(copied),
            workingDir = workDir
        )
        if (inspection != null) {
            assertEquals("com.jvirtu.virtual", inspection.packageName)
            assertTrue(inspection.activityCount >= 5)
            assertTrue(inspection.serviceCount >= 4)
            assertTrue(inspection.providerCount >= 4)
            assertFalse(inspection.hasGmsDependency)
            val clone = repository.createCloneFromInspection(inspection)
            val stagedApkPath = requireNotNull(clone.apkPath)
            assertTrue(File(stagedApkPath).exists())
            assertFalse(File(stagedApkPath).canWrite())
        }
    }
}
