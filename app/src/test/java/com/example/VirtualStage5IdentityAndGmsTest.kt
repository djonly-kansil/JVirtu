package com.example

import android.accounts.Account
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.VirtualSurfaceMode
import com.example.core.runtime.VirtualAppRuntime
import com.example.core.runtime.VirtualLaunchRequest
import com.example.core.runtime.hooks.VirtualAccountManagerHook
import com.example.core.runtime.hooks.VirtualAccountStore
import com.example.core.runtime.hooks.VirtualBinderHookManager
import com.example.core.runtime.hooks.VirtualContentProviderBridge
import com.example.core.runtime.hooks.VirtualRuntimeProfile
import com.example.core.runtime.hooks.VirtualSignatureSpoofer
import com.example.core.virtual.VirtualConfigCodec
import com.example.core.virtual.VirtualPaths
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
class VirtualStage5IdentityAndGmsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    interface FakeIAccountManager {
        fun getAccounts(accountType: String?, opPackageName: String): Array<Account>
        fun addAccountExplicitly(account: Account, password: String?, userdata: Bundle?): Boolean
        fun removeAccountExplicitly(account: Account): Boolean
        fun getPassword(account: Account): String?
        fun setPassword(account: Account, password: String?)
        fun getUserData(account: Account, key: String): String?
        fun setUserData(account: Account, key: String, value: String?)
        fun peekAuthToken(account: Account, authTokenType: String): String?
        fun setAuthToken(account: Account, authTokenType: String, authToken: String?)
        fun invalidateAuthToken(accountType: String, authToken: String)
    }

    interface FakeIContentProvider {
        fun query(
            callingPkg: String,
            uri: Uri,
            projection: Array<String>?,
            queryArgs: Bundle?,
            cancellationSignal: Any?,
        ): Cursor?

        fun call(
            callingPkg: String,
            authority: String,
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle?

        fun insert(callingPkg: String, uri: Uri, initialValues: ContentValues?, extras: Bundle?): Uri?
    }

    interface FakeIPackageManager {
        fun getPackageInfo(packageName: String, flags: Long, userId: Int): PackageInfo?
        fun checkSignatures(pkg1: String, pkg2: String): Int
    }

    @After
    fun tearDown() {
        VirtualAppRuntime.clearSession()
    }

    private fun buildProfile(paths: VirtualPaths, slot: Int): VirtualRuntimeProfile {
        val identity = VirtualConfigCodec.readDeviceIdentityIni(
            file = paths.userDeviceIdentityIni(slot),
            userId = slot,
            fallbackWifiMac = "02:aa:bb:cc:dd:0$slot",
        )
        return VirtualRuntimeProfile(
            hostPackageName = "com.jvirtu.virtual",
            virtualPackageName = "com.cloned.gmsclient",
            userId = slot,
            virtualUid = 10025 + slot,
            stubIndex = slot,
            internalCePath = paths.userAppDataDir(slot, "com.cloned.gmsclient").absolutePath,
            internalDePath = paths.userDeAppDataDir(slot, "com.cloned.gmsclient").absolutePath,
            externalSlotPath = paths.externalAppDataDir(slot, "com.cloned.gmsclient").absolutePath,
            gmsInternalCePath = paths.userAppDataDir(slot, VirtualPaths.GMS_PACKAGE).absolutePath,
            gmsInternalDePath = paths.userDeAppDataDir(slot, VirtualPaths.GMS_PACKAGE).absolutePath,
            gsfInternalCePath = paths.userAppDataDir(slot, VirtualPaths.GSF_PACKAGE).absolutePath,
            gsfInternalDePath = paths.userDeAppDataDir(slot, VirtualPaths.GSF_PACKAGE).absolutePath,
            isolatedClassLoader = javaClass.classLoader!!,
            surfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
            deviceIdentity = identity,
        )
    }

    @Test
    fun `deterministic per-slot device identity persists and differs across slots`() {
        val intRoot = tempFolder.newFolder("id_int")
        val extRoot = tempFolder.newFolder("id_ext")
        val paths = VirtualPaths(intRoot, extRoot)

        val slot0First = VirtualConfigCodec.readDeviceIdentityIni(
            file = paths.userDeviceIdentityIni(0),
            userId = 0,
            fallbackWifiMac = "02:11:22:33:44:00",
        )
        val slot0Reloaded = VirtualConfigCodec.readDeviceIdentityIni(
            file = paths.userDeviceIdentityIni(0),
            userId = 0,
            fallbackWifiMac = "02:11:22:33:44:00",
        )
        val slot1 = VirtualConfigCodec.readDeviceIdentityIni(
            file = paths.userDeviceIdentityIni(1),
            userId = 1,
            fallbackWifiMac = "02:11:22:33:44:01",
        )

        assertEquals(slot0First.androidId, slot0Reloaded.androidId)
        assertEquals(slot0First.gsfDecimalId, slot0Reloaded.gsfDecimalId)
        assertEquals(slot0First.bluetoothMacAddress, slot0Reloaded.bluetoothMacAddress)
        assertEquals(slot0First.serialNumber, slot0Reloaded.serialNumber)

        assertNotEquals(slot0First.androidId, slot1.androidId)
        assertNotEquals(slot0First.gsfDecimalId, slot1.gsfDecimalId)
        assertNotEquals(slot0First.bluetoothMacAddress, slot1.bluetoothMacAddress)
        assertNotEquals(slot0First.serialNumber, slot1.serialNumber)
        assertNotEquals(slot0First.advertisingId, slot1.advertisingId)

        // Ensure GSF gservices.ini path lives strictly inside internal virtual root
        val gsfIni = paths.userGservicesIni(0)
        assertTrue(gsfIni.absolutePath.startsWith(intRoot.absolutePath))
        assertFalse(gsfIni.absolutePath.startsWith(extRoot.absolutePath))
    }

    @Test
    fun `VirtualAccountManagerHook isolates accounts, tokens, and userData strictly per slot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("acc_int"), tempFolder.newFolder("acc_ext"))
        val store = VirtualAccountStore(paths.syncAccountsXml)

        val profile0 = buildProfile(paths, slot = 0)
        val profile1 = buildProfile(paths, slot = 1)
        var activeProfile = profile0

        val stubOriginal = object : FakeIAccountManager {
            override fun getAccounts(accountType: String?, opPackageName: String) = emptyArray<Account>()
            override fun addAccountExplicitly(account: Account, password: String?, userdata: Bundle?) = false
            override fun removeAccountExplicitly(account: Account) = false
            override fun getPassword(account: Account): String? = null
            override fun setPassword(account: Account, password: String?) = Unit
            override fun getUserData(account: Account, key: String): String? = null
            override fun setUserData(account: Account, key: String, value: String?) = Unit
            override fun peekAuthToken(account: Account, authTokenType: String): String? = null
            override fun setAuthToken(account: Account, authTokenType: String, authToken: String?) = Unit
            override fun invalidateAuthToken(accountType: String, authToken: String) = Unit
        }

        val proxy = VirtualAccountManagerHook.createAccountManagerProxy(
            original = stubOriginal,
            interfaces = arrayOf(FakeIAccountManager::class.java),
            context = context,
            store = store,
            profileProvider = { activeProfile },
        ) as FakeIAccountManager

        val googleAcc0 = Account("alice@gmail.com", "com.google")
        assertTrue(
            proxy.addAccountExplicitly(
                googleAcc0,
                "secret0",
                Bundle().apply { putString("gaia_id", "10001") },
            ),
        )
        proxy.setAuthToken(googleAcc0, "oauth2:email", "tok_slot0")
        assertEquals(1, proxy.getAccounts("com.google", "com.cloned.gmsclient").size)
        assertEquals("tok_slot0", proxy.peekAuthToken(googleAcc0, "oauth2:email"))
        assertEquals("10001", proxy.getUserData(googleAcc0, "gaia_id"))

        // Switch to Slot 1: Slot 0 account must be completely invisible
        activeProfile = profile1
        assertEquals(0, proxy.getAccounts("com.google", "com.cloned.gmsclient").size)

        val googleAcc1 = Account("bob@gmail.com", "com.google")
        assertTrue(proxy.addAccountExplicitly(googleAcc1, "secret1", null))
        proxy.setAuthToken(googleAcc1, "oauth2:email", "tok_slot1")
        assertEquals(1, proxy.getAccounts(null, "com.cloned.gmsclient").size)

        // Verify persistence from disk via fresh VirtualAccountStore
        val reloadedStore = VirtualAccountStore(paths.syncAccountsXml)
        assertEquals("alice@gmail.com", reloadedStore.getAccounts(0).single().name)
        assertEquals("bob@gmail.com", reloadedStore.getAccounts(1).single().name)

        // Invalidate token in Slot 1 does not affect Slot 0
        proxy.invalidateAuthToken("com.google", "tok_slot0")
        assertEquals("tok_slot0", reloadedStore.peekAuthToken(0, "alice@gmail.com", "com.google", "oauth2:email"))
    }

    @Test
    fun `VirtualContentProviderBridge spoofs Settings ANDROID_ID and isolates Gservices per slot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("cp_int"), tempFolder.newFolder("cp_ext"))
        val profile0 = buildProfile(paths, slot = 0)
        val profile1 = buildProfile(paths, slot = 1)
        val gsfFile0 = paths.userGservicesIni(0)
        val gsfFile1 = paths.userGservicesIni(1)

        val dummyOriginalProvider = object : FakeIContentProvider {
            override fun query(
                callingPkg: String,
                uri: Uri,
                projection: Array<String>?,
                queryArgs: Bundle?,
                cancellationSignal: Any?,
            ): Cursor? = null

            override fun call(
                callingPkg: String,
                authority: String,
                method: String,
                arg: String?,
                extras: Bundle?,
            ): Bundle? = null

            override fun insert(callingPkg: String, uri: Uri, initialValues: ContentValues?, extras: Bundle?): Uri? = null
        }

        val cp0 = VirtualContentProviderBridge.createContentProviderProxy(
            original = dummyOriginalProvider,
            interfaces = arrayOf(FakeIContentProvider::class.java),
            authority = VirtualContentProviderBridge.AUTHORITY_SETTINGS,
            context = context,
            profile = profile0,
            gservicesFile = gsfFile0,
        ) as FakeIContentProvider

        val cp1 = VirtualContentProviderBridge.createContentProviderProxy(
            original = dummyOriginalProvider,
            interfaces = arrayOf(FakeIContentProvider::class.java),
            authority = VirtualContentProviderBridge.AUTHORITY_GSERVICES,
            context = context,
            profile = profile1,
            gservicesFile = gsfFile1,
        ) as FakeIContentProvider

        val secureId0 = cp0.call(
            callingPkg = "com.cloned.gmsclient",
            authority = "settings",
            method = "GET_secure",
            arg = "android_id",
            extras = null,
        )?.getString("value")
        assertEquals(profile0.deviceIdentity?.androidId, secureId0)

        val cursor0 = cp0.query(
            callingPkg = "com.cloned.gmsclient",
            uri = Uri.parse("content://settings/secure/android_id"),
            projection = arrayOf("value"),
            queryArgs = null,
            cancellationSignal = null,
        )!!
        assertTrue(cursor0.moveToFirst())
        assertEquals(profile0.deviceIdentity?.androidId, cursor0.getString(0))
        cursor0.close()

        // GSF Gservices query & isolated insert in Slot 1
        val gsfCursor1 = cp1.query(
            callingPkg = "com.cloned.gmsclient",
            uri = Uri.parse("content://com.google.android.gsf.gservices"),
            projection = null,
            queryArgs = Bundle().apply {
                putStringArray("android:query-arg-sql-selection-args", arrayOf("android_id"))
            },
            cancellationSignal = null,
        )!!
        assertTrue(gsfCursor1.moveToFirst())
        assertEquals("android_id", gsfCursor1.getString(0))
        assertEquals(profile1.deviceIdentity?.gsfDecimalId, gsfCursor1.getString(1))
        gsfCursor1.close()

        cp1.insert(
            callingPkg = "com.cloned.gmsclient",
            uri = Uri.parse("content://com.google.android.gsf.gservices"),
            initialValues = ContentValues().apply {
                put("name", "checkin_interval")
                put("value", "43200")
            },
            extras = null,
        )
        assertEquals("43200", VirtualConfigCodec.readGservicesIni(gsfFile1)["checkin_interval"])
        assertNull(VirtualConfigCodec.readGservicesIni(gsfFile0)["checkin_interval"])
    }

    @Test
    fun `VirtualSignatureSpoofer injects host signatures and VirtualAppRuntime wires Stage 5 hooks`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val paths = VirtualPaths(tempFolder.newFolder("rt5_int"), tempFolder.newFolder("rt5_ext"))
        val profile = buildProfile(paths, slot = 2)
        VirtualBinderHookManager.activeProfile = profile

        val hostCert = Signature("30820123")
        val fakeOtherCert = Signature("deadbeef")
        VirtualSignatureSpoofer.registerSignatures("com.cloned.gmsclient", arrayOf(hostCert))
        VirtualSignatureSpoofer.registerSignatures(VirtualPaths.GMS_PACKAGE, arrayOf(hostCert))
        VirtualSignatureSpoofer.registerSignatures("com.other.unrelated", arrayOf(fakeOtherCert))

        val pmProxy = VirtualBinderHookManager.createPackageManagerProxy(
            original = object : FakeIPackageManager {
                override fun getPackageInfo(packageName: String, flags: Long, userId: Int): PackageInfo? {
                    return PackageInfo().apply {
                        this.packageName = packageName
                        @Suppress("DEPRECATION")
                        this.signatures = arrayOf(Signature("0000"))
                    }
                }

                override fun checkSignatures(pkg1: String, pkg2: String): Int =
                    PackageManager.SIGNATURE_NO_MATCH
            },
            interfaces = arrayOf(FakeIPackageManager::class.java),
            context = context,
        ) as FakeIPackageManager

        val pkgInfo = pmProxy.getPackageInfo("com.cloned.gmsclient", PackageManager.GET_SIGNATURES.toLong(), 2)!!
        @Suppress("DEPRECATION")
        assertEquals(hostCert, pkgInfo.signatures?.firstOrNull())
        assertEquals(
            PackageManager.SIGNATURE_MATCH,
            pmProxy.checkSignatures("com.cloned.gmsclient", VirtualPaths.GMS_PACKAGE),
        )
        assertEquals(
            PackageManager.SIGNATURE_NO_MATCH,
            pmProxy.checkSignatures("com.cloned.gmsclient", "com.other.unrelated"),
        )

        // End-to-end runtime initialization
        ShadowProcess.setPid(6200)
        val request = VirtualLaunchRequest(
            userId = 2,
            packageName = "com.cloned.gmsclient",
            appName = "GMS Client",
            virtualUid = 10027,
            stubIndex = 2,
            internalDataPath = paths.userAppDataDir(2, "com.cloned.gmsclient").absolutePath,
            internalDeDataPath = paths.userDeAppDataDir(2, "com.cloned.gmsclient").absolutePath,
            externalDataPath = paths.externalAppDataDir(2, "com.cloned.gmsclient").absolutePath,
        )
        val session = VirtualAppRuntime.initializeInStubProcess(context, request)
        assertNotNull(session.deviceIdentity)
        assertTrue(session.hookSnapshot.contentProviderBridgeActive)
        assertEquals(2, session.deviceIdentity?.userId)
    }
}
