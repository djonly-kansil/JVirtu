package com.example

import android.app.Notification
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.InstalledHostApp
import com.example.core.model.VirtualSurfaceMode
import com.example.core.runtime.FloatingWindowLaunchSurface
import com.example.core.runtime.HostContainerLaunchSurface
import com.example.core.runtime.SeparateTaskLaunchSurface
import com.example.core.runtime.StubActivityP1
import com.example.core.runtime.VirtualAppRuntime
import com.example.core.runtime.VirtualContextWrapper
import com.example.core.runtime.VirtualLaunchRequest
import com.example.core.runtime.VirtualLaunchSurface
import com.example.core.runtime.hooks.VirtualAccountStore
import com.example.core.runtime.hooks.VirtualNotificationHook
import com.example.core.runtime.hooks.VirtualNotificationStore
import com.example.core.runtime.hooks.VirtualResourceLoader
import com.example.core.runtime.hooks.VirtualRuntimeProfile
import com.example.core.virtual.HostAppScanner
import com.example.core.virtual.VirtualConfigCodec
import com.example.core.virtual.VirtualEnvironmentManager
import com.example.core.virtual.VirtualPaths
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VirtualStage6LifecycleAndNotificationsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    interface FakeINotificationManager {
        fun enqueueNotificationWithTag(
            pkg: String,
            opPkg: String,
            tag: String?,
            id: Int,
            notification: Notification,
            userId: Int,
        )

        fun cancelNotificationWithTag(
            pkg: String,
            tag: String?,
            id: Int,
            userId: Int,
        )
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
            virtualUid = 10030 + slot,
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

    @Test
    fun `VirtualResourceLoader resolves Resources and VirtualContextWrapper serves injected theme`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("res_int"), tempFolder.newFolder("res_ext"))

        val loaded = VirtualResourceLoader.loadForPackage(
            baseContext = context,
            packageName = context.packageName,
            apkPath = context.applicationInfo.sourceDir.orEmpty(),
            appInfo = context.applicationInfo,
            isolatedClassLoader = context.classLoader,
            dataDirPath = paths.userAppDataDir(0, context.packageName).absolutePath,
        )
        assertNotNull(loaded)

        val wrapper = VirtualContextWrapper(
            base = context,
            virtualPackageName = "com.cloned.chat",
            internalCeDir = paths.userAppDataDir(0, "com.cloned.chat"),
            internalDeDir = paths.userDeAppDataDir(0, "com.cloned.chat"),
            externalSlotDir = paths.externalAppDataDir(0, "com.cloned.chat"),
            isolatedClassLoader = context.classLoader,
            virtualResources = loaded?.resources,
        )
        assertEquals(loaded?.resources, wrapper.resources)
        assertEquals(loaded?.assetManager, wrapper.assets)
        assertNotNull(wrapper.theme)
    }

    @Test
    fun `VirtualNotificationHook isolates IDs, badges titles per slot, and handles cancellation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("notif_int"), tempFolder.newFolder("notif_ext"))
        val store = VirtualNotificationStore(paths.notificationListIni)

        val profile0 = buildProfile(paths, slot = 0)
        val profile1 = buildProfile(paths, slot = 1)
        var activeProfile = profile0

        var lastPkg: String? = null
        var lastId = -1
        var lastTag: String? = null
        var lastTitle: String? = null
        var lastUserId = -1

        val proxy = VirtualNotificationHook.createNotificationManagerProxy(
            original = object : FakeINotificationManager {
                override fun enqueueNotificationWithTag(
                    pkg: String,
                    opPkg: String,
                    tag: String?,
                    id: Int,
                    notification: Notification,
                    userId: Int,
                ) {
                    lastPkg = pkg
                    lastId = id
                    lastTag = tag
                    lastTitle = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                    lastUserId = userId
                }

                override fun cancelNotificationWithTag(pkg: String, tag: String?, id: Int, userId: Int) {
                    lastPkg = pkg
                    lastId = id
                    lastTag = tag
                    lastUserId = userId
                }
            },
            interfaces = arrayOf(FakeINotificationManager::class.java),
            context = context,
            store = store,
            profileProvider = { activeProfile },
        ) as FakeINotificationManager

        val notif0 = Notification().apply {
            extras.putCharSequence(Notification.EXTRA_TITLE, "New Message")
        }
        proxy.enqueueNotificationWithTag("com.cloned.chat", "com.cloned.chat", "inbox", 101, notif0, 0)
        val slot0Id = lastId
        assertEquals("com.jvirtu.virtual", lastPkg)
        assertEquals("[Virtual 0] New Message", lastTitle)
        assertTrue(lastTag?.startsWith("jv_u0_") == true)

        activeProfile = profile1
        val notif1 = Notification().apply {
            extras.putCharSequence(Notification.EXTRA_TITLE, "New Message")
        }
        proxy.enqueueNotificationWithTag("com.cloned.chat", "com.cloned.chat", "inbox", 101, notif1, 1)
        val slot1Id = lastId
        assertEquals("com.jvirtu.virtual", lastPkg)
        assertEquals(0, lastUserId)
        assertEquals("[Virtual 1] New Message", lastTitle)
        assertNotEquals(slot0Id, slot1Id)

        // Canceling in slot 1 removes only slot 1 record
        proxy.cancelNotificationWithTag("com.cloned.chat", "inbox", 101, 1)
        assertEquals(slot1Id, lastId)
        assertEquals(1, store.listForSlot(0).size)
        assertEquals(0, store.listForSlot(1).size)
    }

    @Test
    fun `VirtualLaunchSurface creates distinct Intent flags and freeform LaunchBounds`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val req = VirtualLaunchRequest(
            userId = 1,
            packageName = "com.cloned.chat",
            appName = "Chat",
            virtualUid = 10031,
            stubIndex = 1,
            internalDataPath = "/tmp/ce",
            internalDeDataPath = "/tmp/de",
            externalDataPath = "/tmp/ext",
            surfaceMode = VirtualSurfaceMode.FLOATING_WINDOW,
        )

        val hostIntent = HostContainerLaunchSurface.createLaunchIntent(context, StubActivityP1::class.java, req)
        assertTrue((hostIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)
        assertNull(HostContainerLaunchSurface.createLaunchOptions(context))

        val sepIntent = SeparateTaskLaunchSurface.createLaunchIntent(context, StubActivityP1::class.java, req)
        assertTrue((sepIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((sepIntent.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK) != 0)

        val floatSurface = VirtualLaunchSurface.forMode(VirtualSurfaceMode.FLOATING_WINDOW)
        val floatIntent = floatSurface.createLaunchIntent(context, StubActivityP1::class.java, req)
        assertTrue((floatIntent.flags and Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT) != 0)
        assertNotNull(FloatingWindowLaunchSurface.createLaunchOptions(context))
    }

    @Test
    fun `clearCloneData resets files while preserving clone and deleteSpace removes secondary slots only`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val paths = VirtualPaths(tempFolder.newFolder("mgr_int"), tempFolder.newFolder("mgr_ext"))
            val env = VirtualEnvironmentManager(paths, HostAppScanner(context))
            env.bootstrap()

            val space1 = env.createSpace("Kerja")
            val sampleApp = InstalledHostApp(
                packageName = "com.sample.notes",
                appName = "Notes",
                versionName = "2.1",
                versionCode = 21L,
                apkPath = "/data/app/notes.apk",
                nativeLibDir = null,
                supportedAbis = listOf("arm64-v8a"),
                isSystemApp = false,
                isGmsOrGsf = false,
                signatureSha256 = "abcd",
            )
            val clone0 = env.cloneAppToSpace(sampleApp, 0)
            val clone1 = env.cloneAppToSpace(sampleApp, space1.userId)

            val ceFile0 = File(clone0.internalDataPath, "files/draft.txt").apply {
                parentFile?.mkdirs()
                writeText("keep-slot-0")
            }
            val ceFile1 = File(clone1.internalDataPath, "files/draft.txt").apply {
                parentFile?.mkdirs()
                writeText("wipe-slot-1")
            }
            val extFile1 = File(clone1.externalDataPath, "files/cache.bin").apply {
                parentFile?.mkdirs()
                writeText("wipe-ext-1")
            }

            // Clear clone data in slot 1: files gone, clone binding stays
            env.clearCloneData(space1.userId, sampleApp.packageName)
            assertFalse(ceFile1.exists())
            assertFalse(extFile1.exists())
            assertTrue(ceFile0.exists())
            assertTrue(env.loadClones().any { it.userId == space1.userId && it.packageName == sampleApp.packageName })

            // Add account & notification in slot 1, then verify deleteSpace cleans everything in slot 1 only
            val accStore = VirtualAccountStore(paths.syncAccountsXml)
            accStore.addAccountExplicitly(0, "main@gmail.com", "com.google")
            accStore.addAccountExplicitly(space1.userId, "work@gmail.com", "com.google")

            val notifStore = VirtualNotificationStore(paths.notificationListIni)
            notifStore.recordPosted(0, sampleApp.packageName, 1, null, "ch", "Slot0")
            notifStore.recordPosted(space1.userId, sampleApp.packageName, 1, null, "ch", "Slot1")

            assertFalse(env.deleteSpace(0))
            assertTrue(env.deleteSpace(space1.userId))

            assertFalse(paths.userDir(space1.userId).exists())
            assertFalse(paths.externalSlotDir(space1.userId).exists())
            assertEquals(listOf(0), VirtualConfigCodec.readUserListXml(paths.userListXml).map { it.userId })
            assertEquals(0, accStore.getAccounts(space1.userId).size)
            assertEquals(1, accStore.getAccounts(0).size)
            assertEquals(0, notifStore.listForSlot(space1.userId).size)
            assertEquals(1, notifStore.listForSlot(0).size)
        }

    @Test
    fun `VirtualAppRuntime initializes Stage 6 session metadata`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowProcess.setPid(7100)
        val paths = VirtualPaths(tempFolder.newFolder("rt6_int"), tempFolder.newFolder("rt6_ext"))
        val request = VirtualLaunchRequest(
            userId = 0,
            packageName = context.packageName,
            appName = "JVirtu",
            virtualUid = 10001,
            stubIndex = 0,
            internalDataPath = paths.userAppDataDir(0, context.packageName).absolutePath,
            internalDeDataPath = paths.userDeAppDataDir(0, context.packageName).absolutePath,
            externalDataPath = paths.externalAppDataDir(0, context.packageName).absolutePath,
            surfaceMode = VirtualSurfaceMode.SEPARATE_TASK_WINDOW,
        )

        val session = VirtualAppRuntime.initializeInStubProcess(context, request)
        assertEquals("[Virtual 0]", session.notificationBadgePrefix)
        assertTrue(session.resourceLoaderReady)
        assertTrue(session.hookSnapshot.resourceLoaderReady)
    }
}
