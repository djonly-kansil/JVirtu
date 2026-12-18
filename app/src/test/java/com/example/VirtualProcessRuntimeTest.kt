package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.ClonedAppRecord
import com.example.core.model.ProcessLifecycleState
import com.example.core.model.VirtualSurfaceMode
import com.example.core.runtime.FloatingWindowLaunchSurface
import com.example.core.runtime.HostContainerLaunchSurface
import com.example.core.runtime.SeparateTaskLaunchSurface
import com.example.core.runtime.StubActivityP0
import com.example.core.runtime.VirtualAppRuntime
import com.example.core.runtime.VirtualContextWrapper
import com.example.core.runtime.VirtualLaunchRequest
import com.example.core.runtime.VirtualProcessIpc
import com.example.core.runtime.VirtualProcessManager
import com.example.core.virtual.VirtualPaths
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VirtualProcessRuntimeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `unbounded logical slots schedule across 20 OS stub processes and support Force Stop`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val paths = VirtualPaths(tempFolder.newFolder("internal"), tempFolder.newFolder("external"))
        val manager = VirtualProcessManager(context, paths)
        manager.registerIpc()

        try {
            // Launch 22 logical slots (> 20 OS stub processes) — verifies no artificial limit
            val launchedStubs = mutableListOf<Int>()
            for (slot in 0 until 22) {
                val clone = ClonedAppRecord(
                    packageName = "com.clone.app$slot",
                    userId = slot,
                    virtualUid = 10001 + slot,
                    appName = "App $slot",
                    versionName = "1.0",
                    versionCode = 1L,
                    supportedAbis = listOf("arm64-v8a"),
                    gmsEnabled = true,
                    internalDataPath = paths.userAppDataDir(slot, "com.clone.app$slot").absolutePath,
                    internalDeDataPath = paths.userDeAppDataDir(slot, "com.clone.app$slot").absolutePath,
                    externalDataPath = paths.externalAppDataDir(slot, "com.clone.app$slot").absolutePath,
                    installedAt = 1000L + slot,
                )
                val record = manager.launchClone(clone)
                launchedStubs += record.stubIndex
                assertEquals(VirtualSurfaceMode.HOST_CONTAINER, record.surfaceMode)
                assertEquals(":v${record.stubIndex}", record.processSuffix)
            }

            // Reusing same slot keeps the same assigned stub index
            val reusedStub = manager.allocateStubIndex("21:com.clone.app21")
            assertEquals(launchedStubs.last(), reusedStub)

            // Pool capacity stays <= STUB_POOL_SIZE (20) concurrent OS processes
            assertTrue(manager.processes.value.size <= VirtualProcessManager.STUB_POOL_SIZE)

            // Capacity telemetry reflects unbounded logical slots
            val capacity = manager.queryDeviceCapacity(logicalSpacesCount = 25, logicalClonesCount = 40)
            assertTrue(capacity.unboundedLogicalSlots)
            assertEquals(20, capacity.stubPoolCapacity)
            assertEquals(25, capacity.logicalSpacesCount)

            // Force stop single clone & all clones
            assertTrue(manager.forceStopClone(21, "com.clone.app21"))
            assertFalse(manager.processes.value.containsKey("21:com.clone.app21"))

            val stopped = manager.forceStopAll()
            assertTrue(stopped > 0)
            assertTrue(manager.processes.value.isEmpty())
        } finally {
            manager.unregisterIpc()
        }
    }

    @Test
    fun `VirtualContextWrapper isolates CE, DE, and external slot storage per instance and locks GMS internal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("internal"), tempFolder.newFolder("external"))

        val slot0Ce = paths.userAppDataDir(0, "com.sample.game")
        val slot0De = paths.userDeAppDataDir(0, "com.sample.game")
        val slot0Ext = paths.externalAppDataDir(0, "com.sample.game")

        val slot1Ce = paths.userAppDataDir(1, "com.sample.game")
        val slot1De = paths.userDeAppDataDir(1, "com.sample.game")
        val slot1Ext = paths.externalAppDataDir(1, "com.sample.game")

        val customLoader = ClassLoader.getSystemClassLoader()
        val ctx0 = VirtualContextWrapper(context, "com.sample.game", slot0Ce, slot0De, slot0Ext, customLoader)
        val ctx1 = VirtualContextWrapper(context, "com.sample.game", slot1Ce, slot1De, slot1Ext, customLoader)

        assertEquals("com.sample.game", ctx0.packageName)
        assertNotEquals(ctx0.filesDir.absolutePath, ctx1.filesDir.absolutePath)
        assertNotEquals(ctx0.getExternalFilesDir(null).absolutePath, ctx1.getExternalFilesDir(null).absolutePath)
        assertTrue(ctx0.getDatabasePath("save.db").absolutePath.contains("/user/0/com.sample.game/databases/save.db"))
        assertTrue(ctx1.createDeviceProtectedStorageContext().filesDir.absolutePath.contains("/user_de/1/com.sample.game/files"))

        // GMS wrapper redirects even getExternalFilesDir into internal root
        val gmsCe = paths.userAppDataDir(0, VirtualPaths.GMS_PACKAGE)
        val gmsDe = paths.userDeAppDataDir(0, VirtualPaths.GMS_PACKAGE)
        val gmsCtx = VirtualContextWrapper(context, VirtualPaths.GMS_PACKAGE, gmsCe, gmsDe, File(gmsCe, "ext_guard"), customLoader)
        assertTrue(gmsCtx.getExternalFilesDir(null).absolutePath.startsWith(gmsCe.absolutePath))
    }

    @Test
    fun `decoupled VirtualLaunchSurface encodes launch requests and VirtualAppRuntime updates IPC state`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("internal"), tempFolder.newFolder("external"))
        val manager = VirtualProcessManager(context, paths)
        manager.registerIpc()

        try {
            val request = VirtualLaunchRequest(
                userId = 2,
                packageName = "com.example.target",
                appName = "Target App",
                virtualUid = 10008,
                stubIndex = 0,
                internalDataPath = paths.userAppDataDir(2, "com.example.target").absolutePath,
                internalDeDataPath = paths.userDeAppDataDir(2, "com.example.target").absolutePath,
                externalDataPath = paths.externalAppDataDir(2, "com.example.target").absolutePath,
                surfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
            )

            val hostIntent = HostContainerLaunchSurface.createLaunchIntent(context, StubActivityP0::class.java, request)
            val separateIntent = SeparateTaskLaunchSurface.createLaunchIntent(context, StubActivityP0::class.java, request)
            val floatingIntent = FloatingWindowLaunchSurface.createLaunchIntent(context, StubActivityP0::class.java, request)

            assertNotNull(VirtualLaunchRequest.fromIntent(hostIntent))
            assertEquals(VirtualSurfaceMode.HOST_CONTAINER, VirtualLaunchRequest.fromIntent(hostIntent)?.surfaceMode)
            assertTrue((separateIntent.flags and android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK) != 0)
            assertTrue((floatingIntent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT) != 0)

            ShadowProcess.setPid(4242)
            val session = VirtualAppRuntime.initializeInStubProcess(context, request)
            assertEquals(4242, session.pid)
            assertTrue(session.virtualFilesPath.contains("/2/com.example.target/files"))
            assertTrue(session.virtualExternalPath.contains("/2/com.example.target/files"))

            VirtualProcessIpc.broadcastProcessState(
                context = context,
                request = request,
                pid = session.pid,
                state = ProcessLifecycleState.RUNNING,
                classLoaderReady = session.classLoaderReady,
                targetMainActivity = session.targetMainActivity,
                nativeHooksCount = session.nativeStatus.hookedSymbolsCount,
                hooksInstalled = session.nativeStatus.hooksInstalled,
                message = session.classProbeStatus,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val tracked = manager.processes.value["2:com.example.target"]
            assertNotNull(tracked)
            assertEquals(ProcessLifecycleState.RUNNING, tracked?.state)
            assertEquals(session.pid, tracked?.pid)
        } finally {
            VirtualAppRuntime.clearSession()
            manager.unregisterIpc()
        }
    }
}
