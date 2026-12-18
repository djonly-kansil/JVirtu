package com.example

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.VirtualSurfaceMode
import com.example.core.runtime.StubActivityP0
import com.example.core.runtime.StubActivityP3
import com.example.core.runtime.StubServiceP3
import com.example.core.runtime.VirtualAppRuntime
import com.example.core.runtime.VirtualLaunchRequest
import com.example.core.runtime.hooks.HiddenApiExemptor
import com.example.core.runtime.hooks.VirtualActivityThreadHook
import com.example.core.runtime.hooks.VirtualBinderHookManager
import com.example.core.runtime.hooks.VirtualComponentIntentRouter
import com.example.core.runtime.hooks.VirtualRuntimeProfile
import com.example.core.virtual.VirtualPaths
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VirtualStage4HooksTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    interface FakeIPackageManager {
        fun getApplicationInfo(packageName: String, flags: Long, userId: Int): ApplicationInfo?
        fun getPackageInfo(packageName: String, flags: Long, userId: Int): PackageInfo?
        fun getPackageUid(packageName: String, flags: Long, userId: Int): Int
    }

    interface FakeIActivityTaskManager {
        fun startActivity(callingPackage: String, intent: Intent): Int
    }

    interface FakeIActivityManager {
        fun startService(callingPackage: String, service: Intent): ComponentName?
    }

    class DummyTargetActivity : Activity()

    @After
    fun tearDown() {
        VirtualAppRuntime.clearSession()
    }

    private fun buildProfile(slot: Int = 3): VirtualRuntimeProfile {
        val paths = VirtualPaths(tempFolder.newFolder("int_$slot"), tempFolder.newFolder("ext_$slot"))
        return VirtualRuntimeProfile(
            hostPackageName = "com.jvirtu.virtual",
            virtualPackageName = "com.cloned.messenger",
            userId = slot,
            virtualUid = 10012,
            stubIndex = slot,
            internalCePath = paths.userAppDataDir(slot, "com.cloned.messenger").absolutePath,
            internalDePath = paths.userDeAppDataDir(slot, "com.cloned.messenger").absolutePath,
            externalSlotPath = paths.externalAppDataDir(slot, "com.cloned.messenger").absolutePath,
            gmsInternalCePath = paths.userAppDataDir(slot, VirtualPaths.GMS_PACKAGE).absolutePath,
            gmsInternalDePath = paths.userDeAppDataDir(slot, VirtualPaths.GMS_PACKAGE).absolutePath,
            gsfInternalCePath = paths.userAppDataDir(slot, VirtualPaths.GSF_PACKAGE).absolutePath,
            gsfInternalDePath = paths.userDeAppDataDir(slot, VirtualPaths.GSF_PACKAGE).absolutePath,
            isolatedClassLoader = javaClass.classLoader!!,
            surfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
        )
    }

    @Test
    fun `HiddenApiExemptor handles dual-layer path safely without throwing on JVM`() {
        val res = HiddenApiExemptor.ensureExemptions()
        // Native JNI library isn't compiled on JVM test runner, so nativeJniHelperOk is false;
        // Java meta-reflection runs safely without throwing.
        assertFalse(res.nativeJniHelperOk)
        assertNotNull(res)
    }

    @Test
    fun `VirtualComponentIntentRouter wraps and unwraps Activity and Service Intents for active stub`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = buildProfile(slot = 3)

        val rawActivity = Intent("com.cloned.messenger.OPEN_CHAT").apply {
            component = ComponentName("com.cloned.messenger", "com.cloned.messenger.ChatActivity")
            putExtra("thread_id", 99)
        }
        val wrappedActivity = VirtualComponentIntentRouter.wrapActivityIntent(context, rawActivity, profile)
        assertEquals(StubActivityP3::class.java.name, wrappedActivity.component?.className)
        // Re-wrapping stub is prevented
        assertEquals(wrappedActivity, VirtualComponentIntentRouter.wrapActivityIntent(context, wrappedActivity, profile))

        val unwrappedActivity = VirtualComponentIntentRouter.unwrapTargetIntent(wrappedActivity)
        assertNotNull(unwrappedActivity)
        assertEquals("com.cloned.messenger.ChatActivity", unwrappedActivity?.component?.className)
        assertEquals(99, unwrappedActivity?.getIntExtra("thread_id", -1))

        val rawService = Intent().apply {
            component = ComponentName("com.cloned.messenger", "com.cloned.messenger.SyncService")
        }
        val wrappedService = VirtualComponentIntentRouter.wrapServiceIntent(context, rawService, profile)
        assertEquals(StubServiceP3::class.java.name, wrappedService.component?.className)
        assertEquals("com.cloned.messenger.SyncService", VirtualComponentIntentRouter.unwrapTargetIntent(wrappedService)?.component?.className)
    }

    @Test
    fun `Binder proxies rewrite PackageInfo paths, GMS internal roots, and Activity or Service Intents`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = buildProfile(slot = 3)
        VirtualBinderHookManager.activeProfile = profile

        val fakePmTarget = object : FakeIPackageManager {
            override fun getApplicationInfo(packageName: String, flags: Long, userId: Int): ApplicationInfo? {
                assertEquals(0, userId) // Normalized from slot 3 -> host user 0
                return ApplicationInfo().apply {
                    this.packageName = packageName
                    this.dataDir = "/data/user/0/$packageName"
                    this.uid = 99999
                }
            }

            override fun getPackageInfo(packageName: String, flags: Long, userId: Int): PackageInfo? {
                assertEquals(0, userId)
                return PackageInfo().apply {
                    this.packageName = packageName
                    this.applicationInfo = getApplicationInfo(packageName, flags, userId)
                }
            }

            override fun getPackageUid(packageName: String, flags: Long, userId: Int): Int = 99999
        }

        val pmProxy = VirtualBinderHookManager.createPackageManagerProxy(
            original = fakePmTarget,
            interfaces = arrayOf(FakeIPackageManager::class.java),
            context = context,
        ) as FakeIPackageManager

        val cloneAppInfo = pmProxy.getApplicationInfo("com.cloned.messenger", 0L, 3)!!
        assertEquals(profile.internalCePath, cloneAppInfo.dataDir)
        assertEquals(profile.internalDePath, cloneAppInfo.deviceProtectedDataDir)
        assertEquals(10012, cloneAppInfo.uid)
        assertEquals("com.jvirtu.virtual:v3", cloneAppInfo.processName)

        val gmsPkgInfo = pmProxy.getPackageInfo(VirtualPaths.GMS_PACKAGE, 0L, 3)!!
        assertEquals(profile.gmsInternalCePath, gmsPkgInfo.applicationInfo?.dataDir)
        assertEquals(profile.gmsInternalDePath, gmsPkgInfo.applicationInfo?.deviceProtectedDataDir)
        assertEquals(10012, pmProxy.getPackageUid("com.cloned.messenger", 0L, 3))

        var capturedCaller: String? = null
        var capturedActivityIntent: Intent? = null
        val atmProxy = VirtualBinderHookManager.createActivityTaskManagerProxy(
            original = object : FakeIActivityTaskManager {
                override fun startActivity(callingPackage: String, intent: Intent): Int {
                    capturedCaller = callingPackage
                    capturedActivityIntent = intent
                    return 0
                }
            },
            interfaces = arrayOf(FakeIActivityTaskManager::class.java),
            context = context,
        ) as FakeIActivityTaskManager

        atmProxy.startActivity(
            callingPackage = "com.cloned.messenger",
            intent = Intent().setComponent(ComponentName("com.cloned.messenger", "com.cloned.messenger.Main")),
        )
        assertEquals("com.jvirtu.virtual", capturedCaller)
        assertEquals(StubActivityP3::class.java.name, capturedActivityIntent?.component?.className)

        var capturedServiceCaller: String? = null
        var capturedServiceIntent: Intent? = null
        val amProxy = VirtualBinderHookManager.createActivityManagerProxy(
            original = object : FakeIActivityManager {
                override fun startService(callingPackage: String, service: Intent): ComponentName? {
                    capturedServiceCaller = callingPackage
                    capturedServiceIntent = service
                    return service.component
                }
            },
            interfaces = arrayOf(FakeIActivityManager::class.java),
            context = context,
        ) as FakeIActivityManager

        amProxy.startService(
            callingPackage = "com.cloned.messenger",
            service = Intent().setComponent(ComponentName("com.cloned.messenger", "com.cloned.messenger.BgService")),
        )
        assertEquals("com.jvirtu.virtual", capturedServiceCaller)
        assertEquals(StubServiceP3::class.java.name, capturedServiceIntent?.component?.className)
    }

    @Test
    fun `VirtualInstrumentation unwraps stubbed Activity Intents and VirtualAppRuntime initializes session`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val profile = buildProfile(slot = 0)

        val stubIntent = VirtualComponentIntentRouter.wrapActivityIntent(
            context = context,
            original = Intent().setComponent(ComponentName("com.cloned.messenger", DummyTargetActivity::class.java.name)),
            profile = profile,
        )
        val instrumentation = VirtualActivityThreadHook.VirtualInstrumentation(
            base = Instrumentation(),
            profileProvider = { profile },
        )
        val created = instrumentation.newActivity(
            ClassLoader.getSystemClassLoader(),
            StubActivityP0::class.java.name,
            stubIntent,
        )
        assertTrue(created is DummyTargetActivity)

        ShadowProcess.setPid(5150)
        val paths = VirtualPaths(tempFolder.newFolder("rt_int"), tempFolder.newFolder("rt_ext"))
        val request = VirtualLaunchRequest(
            userId = 0,
            packageName = "com.cloned.messenger",
            appName = "Messenger",
            virtualUid = 10012,
            stubIndex = 0,
            internalDataPath = paths.userAppDataDir(0, "com.cloned.messenger").absolutePath,
            internalDeDataPath = paths.userDeAppDataDir(0, "com.cloned.messenger").absolutePath,
            externalDataPath = paths.externalAppDataDir(0, "com.cloned.messenger").absolutePath,
        )
        val session = VirtualAppRuntime.initializeInStubProcess(context, request)
        assertEquals(5150, session.pid)
        assertNotNull(session.hookSnapshot)
    }
}
