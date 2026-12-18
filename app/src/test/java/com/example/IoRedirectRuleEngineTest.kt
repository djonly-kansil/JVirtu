package com.example

import com.example.core.model.ClonedAppRecord
import com.example.core.model.RedirectCategory
import com.example.core.virtual.IoRedirectRuleEngine
import com.example.core.virtual.NativeIoBridge
import com.example.core.virtual.VirtualPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IoRedirectRuleEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `slot rules isolate GMS internally, separate clone external storage, and prevent boundary or loop bugs`() {
        val internal = tempFolder.newFolder("internal")
        val external = tempFolder.newFolder("external")
        val paths = VirtualPaths(internal, external)

        val clone = ClonedAppRecord(
            packageName = "com.demo.app",
            userId = 1,
            virtualUid = 10003,
            appName = "Demo",
            versionName = "1.0",
            versionCode = 1L,
            supportedAbis = listOf("arm64-v8a"),
            gmsEnabled = true,
            internalDataPath = paths.userAppDataDir(1, "com.demo.app").absolutePath,
            internalDeDataPath = paths.userDeAppDataDir(1, "com.demo.app").absolutePath,
            externalDataPath = paths.externalAppDataDir(1, "com.demo.app").absolutePath,
            installedAt = 100L,
        )

        val protectedPrefixes = IoRedirectRuleEngine.protectedVirtualPrefixes(paths)
        val rules = IoRedirectRuleEngine.buildRulesForSlot(paths, userId = 1, clonesInSlot = listOf(clone))

        // GMS internal CE redirection
        val (gmsOut, gmsRule) = IoRedirectRuleEngine.translateKotlin(
            "/data/user/0/${VirtualPaths.GMS_PACKAGE}/databases/phenotype.db",
            protectedPrefixes,
            rules,
        )
        assertTrue(gmsOut.endsWith("/virtual/data/user/1/com.google.android.gms/databases/phenotype.db"))
        assertEquals(RedirectCategory.INTERNAL_GMS_GSF, gmsRule?.category)

        // GMS must NEVER have an external rule
        val (gmsExtOut, gmsExtRule) = IoRedirectRuleEngine.translateKotlin(
            "/sdcard/Android/data/${VirtualPaths.GMS_PACKAGE}/files/test",
            protectedPrefixes,
            rules,
        )
        assertNull(gmsExtRule)
        assertEquals("/sdcard/Android/data/${VirtualPaths.GMS_PACKAGE}/files/test", gmsExtOut)

        // Cloned app external isolation per slot
        val (cloneExtOut, cloneExtRule) = IoRedirectRuleEngine.translateKotlin(
            "/sdcard/Android/data/com.demo.app/files/save.dat",
            protectedPrefixes,
            rules,
        )
        assertTrue(cloneExtOut.endsWith("/1/com.demo.app/files/save.dat"))
        assertEquals(RedirectCategory.EXTERNAL_CLONE_SLOT, cloneExtRule?.category)

        // Boundary check: com.demo.app2 must NOT match com.demo.app
        val (otherPkgOut, otherPkgRule) = IoRedirectRuleEngine.translateKotlin(
            "/data/data/com.demo.app2/shared_prefs/a.xml",
            protectedPrefixes,
            rules,
        )
        assertNull(otherPkgRule)
        assertEquals("/data/data/com.demo.app2/shared_prefs/a.xml", otherPkgOut)

        // Anti-recursion guard: virtual paths remain untouched
        val virtualAlready = "${paths.virtualRoot.absolutePath}/data/user/1/com.demo.app/files/x"
        val (guardOut, guardRule) = IoRedirectRuleEngine.translateKotlin(
            virtualAlready,
            protectedPrefixes,
            rules,
        )
        assertNull(guardRule)
        assertEquals(virtualAlready, guardOut)

        // NativeIoBridge fallback works cleanly on JVM
        NativeIoBridge.syncRules(1, protectedPrefixes, rules)
        val bridgeResult = NativeIoBridge.translatePath("/data/data/com.demo.app/files/a.txt")
        assertTrue(bridgeResult.wasRedirected)
        assertFalse(bridgeResult.executedByNative)
        assertTrue(bridgeResult.translatedPath.endsWith("/virtual/data/user/1/com.demo.app/files/a.txt"))
    }
}
