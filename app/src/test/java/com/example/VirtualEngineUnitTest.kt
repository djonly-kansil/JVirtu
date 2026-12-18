package com.example

import com.example.core.virtual.PersistedCloneBinding
import com.example.core.virtual.PersistedPackageMeta
import com.example.core.virtual.PersistedUserEntry
import com.example.core.virtual.VirtualConfigCodec
import com.example.core.virtual.VirtualPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VirtualEngineUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `external path mapper rejects protected GMS and GSF packages`() {
        val paths = VirtualPaths(
            internalAppDataDir = tempFolder.newFolder("internal"),
            externalAppVirtualRoot = tempFolder.newFolder("external"),
        )

        assertThrows(IllegalArgumentException::class.java) {
            paths.externalAppDataDir(0, VirtualPaths.GMS_PACKAGE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            paths.externalAppDataDir(1, VirtualPaths.GSF_PACKAGE)
        }

        val clonedExt0 = paths.externalAppDataDir(0, "com.example.target")
        val clonedExt1 = paths.externalAppDataDir(1, "com.example.target")
        assertTrue(clonedExt0.absolutePath.endsWith("0/com.example.target"))
        assertTrue(clonedExt1.absolutePath.endsWith("1/com.example.target"))
        assertFalse(clonedExt0.absolutePath == clonedExt1.absolutePath)
    }

    @Test
    fun `userlist xml and packages ini round-trip accurately`() {
        val paths = VirtualPaths(
            internalAppDataDir = tempFolder.newFolder("internal_codec"),
            externalAppVirtualRoot = tempFolder.newFolder("external_codec"),
        )

        val users = listOf(
            PersistedUserEntry(0, "Virtual 0", 1000L, gmsSynced = true, gsfSynced = true),
            PersistedUserEntry(1, "Virtual 1", 2000L, gmsSynced = true, gsfSynced = false),
        )
        VirtualConfigCodec.writeUserListXml(paths.userListXml, users)
        val loadedUsers = VirtualConfigCodec.readUserListXml(paths.userListXml)
        assertEquals(2, loadedUsers.size)
        assertEquals("Virtual 1", loadedUsers[1].label)
        assertTrue(loadedUsers[0].gmsSynced)
        assertFalse(loadedUsers[1].gsfSynced)

        val bindings = listOf(
            PersistedCloneBinding(0, "com.demo.app", 10001, 5000L, gmsEnabled = true),
            PersistedCloneBinding(1, "com.demo.app", 10001, 6000L, gmsEnabled = true),
        )
        VirtualConfigCodec.writePackagesRegistryIni(paths.packagesIni, bindings)
        val loadedBindings = VirtualConfigCodec.readPackagesRegistryIni(paths.packagesIni)
        assertEquals(2, loadedBindings.size)
        assertEquals(10001, loadedBindings[0].virtualUid)
        assertEquals(1, loadedBindings[1].userId)

        val meta = PersistedPackageMeta(
            packageName = "com.demo.app",
            appName = "Demo App",
            versionName = "2.1.0",
            versionCode = 21L,
            apkPath = "/data/app/demo/base.apk",
            nativeLibDir = "/data/app/demo/lib/arm64",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            isGoogleCore = false,
            signatureSha256 = "abcd1234",
            updatedAt = 9000L,
        )
        VirtualConfigCodec.writePackageIni(paths.appPackageIni("com.demo.app"), meta)
        val loadedMeta = VirtualConfigCodec.readPackageIni(paths.appPackageIni("com.demo.app"))
        assertEquals("Demo App", loadedMeta?.appName)
        assertEquals(listOf("arm64-v8a", "armeabi-v7a"), loadedMeta?.supportedAbis)

        val uidMap = mutableMapOf("com.google.android.gms" to 10001)
        VirtualConfigCodec.writeUidListIni(paths.uidListIni, paths.uidListBakIni, uidMap)
        uidMap["com.demo.app"] = 10002
        VirtualConfigCodec.writeUidListIni(paths.uidListIni, paths.uidListBakIni, uidMap)
        assertTrue(File(paths.uidListBakIni.absolutePath).exists())
        assertEquals(10002, VirtualConfigCodec.readUidListIni(paths.uidListIni)["com.demo.app"])
    }
}
