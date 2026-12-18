package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.model.InstalledHostApp
import com.example.core.virtual.HostAppScanner
import com.example.core.virtual.VirtualEnvironmentManager
import com.example.core.virtual.VirtualPaths
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JVirtuRobolectricTest {

    @Test
    fun `bootstrap and multi-slot cloning maintains internal GMS isolation and per-slot external paths`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scanner = HostAppScanner(context)
        val manager = VirtualEnvironmentManager(context, scanner)

        manager.bootstrap()
        val initialSpaces = manager.loadSpaces()
        assertTrue(initialSpaces.any { it.userId == 0 })
        assertTrue(manager.paths.userListXml.exists())
        assertTrue(manager.paths.packagesIni.exists() || manager.paths.configsIni.exists())

        val secondSpace = manager.createSpace("Virtual 1")
        assertEquals(1, secondSpace.userId)

        val sampleApp = InstalledHostApp(
            packageName = "com.example.clone.target",
            appName = "Target App",
            versionName = "1.2.3",
            versionCode = 123L,
            apkPath = "",
            nativeLibDir = null,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            isSystemApp = false,
            isGmsOrGsf = false,
            signatureSha256 = "deadbeef",
        )

        val clone0 = manager.cloneAppToSpace(sampleApp, userId = 0)
        val clone1 = manager.cloneAppToSpace(sampleApp, userId = 1)

        assertEquals(clone0.virtualUid, clone1.virtualUid)
        assertTrue(File(clone0.internalDataPath).exists())
        assertTrue(File(clone1.internalDataPath).exists())
        assertTrue(File(clone0.externalDataPath).exists())
        assertTrue(File(clone1.externalDataPath).exists())
        assertFalse(clone0.externalDataPath == clone1.externalDataPath)

        val report = manager.computeIsolationReport()
        assertFalse(report.gmsLeakInExternal)
        assertEquals(2, report.totalSpaces)
        assertEquals(2, report.totalClones)

        // Verify GMS/GSF never appears in external slot dirs
        assertFalse(File(manager.paths.externalSlotDir(0), VirtualPaths.GMS_PACKAGE).exists())
        assertFalse(File(manager.paths.externalSlotDir(1), VirtualPaths.GSF_PACKAGE).exists())

        manager.removeCloneFromSpace(0, sampleApp.packageName)
        assertFalse(File(clone0.internalDataPath).exists())
        assertTrue(File(clone1.internalDataPath).exists())
    }
}
