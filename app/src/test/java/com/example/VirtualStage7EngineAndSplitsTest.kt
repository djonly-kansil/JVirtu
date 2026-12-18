package com.example

import android.app.job.JobInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.VirtualSurfaceMode
import com.example.core.runtime.VirtualAppRuntime
import com.example.core.runtime.VirtualContextWrapper
import com.example.core.runtime.VirtualLaunchRequest
import com.example.core.runtime.hooks.VirtualAlarmManagerHook
import com.example.core.runtime.hooks.VirtualBroadcastRouter
import com.example.core.runtime.hooks.VirtualJobSchedulerHook
import com.example.core.runtime.hooks.VirtualJobStore
import com.example.core.runtime.hooks.VirtualRuntimeProfile
import com.example.core.virtual.HostAppScanner
import com.example.core.virtual.VirtualApkInstaller
import com.example.core.virtual.VirtualConfigCodec
import com.example.core.virtual.VirtualEnvironmentManager
import com.example.core.virtual.VirtualPaths
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VirtualStage7EngineAndSplitsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    interface FakeIJobScheduler {
        fun schedule(jobId: Int, pkg: String): Int
        fun cancel(jobId: Int)
        fun cancelAll()
        fun getAllPendingJobs(): List<JobInfo>
    }

    interface FakeIAlarmManager {
        fun set(callingPackage: String, triggerAtMillis: Long, listenerTag: String?)
    }

    @After
    fun tearDown() {
        VirtualAppRuntime.clearSession()
    }

    private fun buildProfile(paths: VirtualPaths, slot: Int): VirtualRuntimeProfile {
        return VirtualRuntimeProfile(
            hostPackageName = "com.jvirtu.virtual",
            virtualPackageName = "com.cloned.chat",
            userId = slot,
            virtualUid = 10040 + slot,
            stubIndex = slot,
            internalCePath = paths.userAppDataDir(slot, "com.cloned.chat").absolutePath,
            internalDePath = paths.userDeAppDataDir(slot, "com.cloned.chat").absolutePath,
            externalSlotPath = paths.externalAppDataDir(slot, "com.cloned.chat").absolutePath,
            gmsInternalCePath = paths.userAppDataDir(slot, VirtualPaths.GMS_PACKAGE).absolutePath,
            gmsInternalDePath = paths.userDeAppDataDir(slot, VirtualPaths.GMS_PACKAGE).absolutePath,
            gsfInternalCePath = paths.userAppDataDir(slot, VirtualPaths.GSF_PACKAGE).absolutePath,
            gsfInternalDePath = paths.userDeAppDataDir(slot, VirtualPaths.GSF_PACKAGE).absolutePath,
            isolatedClassLoader = javaClass.classLoader!!,
            surfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
        )
    }

    private fun writeZipEntries(file: File, entries: Map<String, ByteArray>) {
        file.parentFile?.mkdirs()
        ZipOutputStream(file.outputStream()).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }

    @Test
    fun `VirtualApkInstaller installs Split APK bundle, extracts native libs, and persists splitApkPaths`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val paths = VirtualPaths(tempFolder.newFolder("apk_int"), tempFolder.newFolder("apk_ext"))
            val scanner = HostAppScanner(context)
            val env = VirtualEnvironmentManager(paths, scanner)
            env.bootstrap()

            val staging = tempFolder.newFolder("bundle_src")
            val baseApk = File(staging, "base.apk")
            writeZipEntries(
                baseApk,
                mapOf("AndroidManifest.xml" to "dummy-manifest".toByteArray()),
            )
            val splitArm64Apk = File(staging, "split_config.arm64_v8a.apk")
            writeZipEntries(
                splitArm64Apk,
                mapOf(
                    "lib/arm64-v8a/libengine.so" to byteArrayOf(1, 2, 3, 4),
                    "lib/armeabi-v7a/libcompat.so" to byteArrayOf(5, 6),
                ),
            )
            val apksBundle = File(staging, "com.sample.splitgame.apks")
            writeZipEntries(
                apksBundle,
                mapOf(
                    "base.apk" to baseApk.readBytes(),
                    "split_config.arm64_v8a.apk" to splitArm64Apk.readBytes(),
                ),
            )

            val installer = VirtualApkInstaller(context, paths, scanner)
            val installed = installer.installFromLocalFiles(listOf(apksBundle))

            assertTrue(File(installed.apkPath).exists())
            assertEquals(1, installed.splitApkPaths.size)
            assertTrue(File(installed.splitApkPaths.first()).exists())
            assertTrue(installed.supportedAbis.contains("arm64-v8a"))
            assertTrue(installed.supportedAbis.contains("armeabi-v7a"))
            assertTrue(File(paths.appLibDir(installed.packageName), "arm64/libengine.so").exists())
            assertTrue(File(paths.appLibDir(installed.packageName), "arm/libcompat.so").exists())

            val clone = env.cloneAppToSpace(installed, 0)
            assertEquals(installed.splitApkPaths, clone.splitApkPaths)

            val reloaded = env.loadClones().first { it.packageName == installed.packageName && it.userId == 0 }
            assertEquals(installed.splitApkPaths, reloaded.splitApkPaths)
        }

    @Test
    fun `VirtualContextWrapper isolates SharedPreferences strictly per slot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("prefs_int"), tempFolder.newFolder("prefs_ext"))

        val ctx0 = VirtualContextWrapper(
            base = context,
            virtualPackageName = "com.cloned.chat",
            internalCeDir = paths.userAppDataDir(0, "com.cloned.chat"),
            internalDeDir = paths.userDeAppDataDir(0, "com.cloned.chat"),
            externalSlotDir = paths.externalAppDataDir(0, "com.cloned.chat"),
            isolatedClassLoader = context.classLoader,
            userId = 0,
        )
        val ctx1 = VirtualContextWrapper(
            base = context,
            virtualPackageName = "com.cloned.chat",
            internalCeDir = paths.userAppDataDir(1, "com.cloned.chat"),
            internalDeDir = paths.userDeAppDataDir(1, "com.cloned.chat"),
            externalSlotDir = paths.externalAppDataDir(1, "com.cloned.chat"),
            isolatedClassLoader = context.classLoader,
            userId = 1,
        )

        ctx0.getSharedPreferences("auth_prefs", Context.MODE_PRIVATE)
            .edit().putString("session_token", "token-slot-0").commit()
        ctx1.getSharedPreferences("auth_prefs", Context.MODE_PRIVATE)
            .edit().putString("session_token", "token-slot-1").commit()

        assertEquals(
            "token-slot-0",
            ctx0.getSharedPreferences("auth_prefs", Context.MODE_PRIVATE).getString("session_token", null),
        )
        assertEquals(
            "token-slot-1",
            ctx1.getSharedPreferences("auth_prefs", Context.MODE_PRIVATE).getString("session_token", null),
        )
    }

    @Test
    fun `VirtualBroadcastRouter prevents clone broadcasts from leaking across slots`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("bc_int"), tempFolder.newFolder("bc_ext"))
        val profile0 = buildProfile(paths, 0)

        var slot0Hits = 0
        var slot1Hits = 0

        val receiver0 = VirtualBroadcastRouter.wrapReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    slot0Hits++
                }
            },
            slotUserId = 0,
        )!!
        val receiver1 = VirtualBroadcastRouter.wrapReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    slot1Hits++
                }
            },
            slotUserId = 1,
        )!!

        val cloneSignal = VirtualBroadcastRouter.sealOutgoingBroadcast(
            Intent("com.cloned.chat.SYNC_DONE").apply { `package` = "com.cloned.chat" },
            profile0,
        )
        assertEquals("com.jvirtu.virtual", cloneSignal.`package`)
        assertTrue(VirtualBroadcastRouter.shouldDeliverBroadcast(cloneSignal, 0))
        assertFalse(VirtualBroadcastRouter.shouldDeliverBroadcast(cloneSignal, 1))

        receiver0.onReceive(context, cloneSignal)
        receiver1.onReceive(context, cloneSignal)
        assertEquals(1, slot0Hits)
        assertEquals(0, slot1Hits)

        // System broadcast without slot seal reaches both slots
        val osTick = Intent(Intent.ACTION_TIME_TICK)
        receiver0.onReceive(context, osTick)
        receiver1.onReceive(context, osTick)
        assertEquals(2, slot0Hits)
        assertEquals(1, slot1Hits)
    }

    @Test
    fun `VirtualJobSchedulerHook and VirtualAlarmManagerHook isolate jobs and alarms per slot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("bg_int"), tempFolder.newFolder("bg_ext"))
        val jobStore = VirtualJobStore(paths.jobListIni)

        val profile0 = buildProfile(paths, 0)
        val profile1 = buildProfile(paths, 1)
        var activeProfile = profile0

        val scheduledRawIds = mutableListOf<Int>()
        val cancelledRawIds = mutableListOf<Int>()

        val jobProxy = VirtualJobSchedulerHook.createJobSchedulerProxy(
            original = object : FakeIJobScheduler {
                override fun schedule(jobId: Int, pkg: String): Int {
                    scheduledRawIds.add(jobId)
                    return 1
                }

                override fun cancel(jobId: Int) {
                    cancelledRawIds.add(jobId)
                }

                override fun cancelAll() = Unit

                override fun getAllPendingJobs(): List<JobInfo> {
                    return scheduledRawIds.map { vid ->
                        JobInfo.Builder(vid, ComponentName(context.packageName, "com.example.SyncService"))
                            .setMinimumLatency(1000L)
                            .build()
                    }
                }
            },
            interfaces = arrayOf(FakeIJobScheduler::class.java),
            context = context,
            store = jobStore,
            profileProvider = { activeProfile },
        ) as FakeIJobScheduler

        jobProxy.schedule(42, "com.cloned.chat")
        activeProfile = profile1
        jobProxy.schedule(42, "com.cloned.chat")

        assertEquals(2, scheduledRawIds.size)
        assertNotEquals(scheduledRawIds[0], scheduledRawIds[1])

        // getAllPendingJobs in slot 1 returns only slot 1's job
        val slot1Jobs = jobProxy.getAllPendingJobs()
        assertEquals(1, slot1Jobs.size)
        assertEquals(scheduledRawIds[1], slot1Jobs.first().id)

        // cancelAll in slot 1 cancels only slot 1's mapped job ID
        jobProxy.cancelAll()
        assertEquals(listOf(scheduledRawIds[1]), cancelledRawIds)
        assertEquals(1, jobStore.listForSlot(0).size)
        assertEquals(0, jobStore.listForSlot(1).size)

        // AlarmManager proxy rewrites caller package & namespaces listener tags
        var capturedCaller: String? = null
        var capturedTag: String? = null
        val alarmProxy = VirtualAlarmManagerHook.createAlarmManagerProxy(
            original = object : FakeIAlarmManager {
                override fun set(callingPackage: String, triggerAtMillis: Long, listenerTag: String?) {
                    capturedCaller = callingPackage
                    capturedTag = listenerTag
                }
            },
            interfaces = arrayOf(FakeIAlarmManager::class.java),
            context = context,
            profileProvider = { profile1 },
        ) as FakeIAlarmManager

        alarmProxy.set("com.cloned.chat", 5000L, "heartbeat_sync")
        assertEquals("com.jvirtu.virtual", capturedCaller)
        assertEquals("jv_u1_heartbeat_sync", capturedTag)
    }

    @Test
    fun `VirtualEnvironmentManager renameSpace persists new label across reloads`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("rename_int"), tempFolder.newFolder("rename_ext"))
        val env = VirtualEnvironmentManager(paths, HostAppScanner(context))
        env.bootstrap()

        val created = env.createSpace("Slot Sementara")
        val renamed = env.renameSpace(created.userId, "Akun Game Utama")
        assertNotNull(renamed)
        assertEquals("Akun Game Utama", renamed?.label)

        val reloaded = env.loadSpaces().first { it.userId == created.userId }
        assertEquals("Akun Game Utama", reloaded.label)

        val persistedUsers = VirtualConfigCodec.readUserListXml(paths.userListXml)
        assertEquals("Akun Game Utama", persistedUsers.first { it.userId == created.userId }.label)
    }

    @Test
    fun `VirtualAppRuntime initializes Stage 7 hooks and preserves splitApkPaths in VirtualLaunchRequest`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowProcess.setPid(7450)
        val paths = VirtualPaths(tempFolder.newFolder("rt7_int"), tempFolder.newFolder("rt7_ext"))
        val splitFile = File(tempFolder.newFolder("rt7_splits"), "split_config.arm64_v8a.apk").apply {
            writeZipEntries(this, mapOf("assets/split.txt" to "split-data".toByteArray()))
        }

        val request = VirtualLaunchRequest(
            userId = 2,
            packageName = context.packageName,
            appName = "JVirtu",
            virtualUid = 10050,
            stubIndex = 2,
            internalDataPath = paths.userAppDataDir(2, context.packageName).absolutePath,
            internalDeDataPath = paths.userDeAppDataDir(2, context.packageName).absolutePath,
            externalDataPath = paths.externalAppDataDir(2, context.packageName).absolutePath,
            surfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
            splitApkPaths = listOf(splitFile.absolutePath),
        )
        val roundTrip = VirtualLaunchRequest.fromIntent(request.writeToIntent(Intent()))!!
        assertEquals(request.splitApkPaths, roundTrip.splitApkPaths)

        val session = VirtualAppRuntime.initializeInStubProcess(context, request)
        assertTrue(session.hookSnapshot.broadcastIsolationActive)
        assertTrue(session.resourceLoaderReady)
        assertEquals(listOf(splitFile.absolutePath), VirtualAppRuntime.activeProfile?.splitApkPaths)
        assertEquals("[Virtual 2]", session.notificationBadgePrefix)
        assertNotNull(session.deviceIdentity)
    }
}
