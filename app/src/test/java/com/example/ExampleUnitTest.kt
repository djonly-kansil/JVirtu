package com.example

import com.example.engine.InstalledAppsHelper
import com.example.engine.VirtualFsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun formatBytes_formatsUnitsCorrectly() {
        assertEquals("512 B", VirtualFsManager.formatBytes(512L))
        assertEquals("2 KB", VirtualFsManager.formatBytes(2048L))
        assertEquals("1.5 MB", VirtualFsManager.formatBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun webAppPresets_containsExpectedMultiAccountPresets() {
        val urls = InstalledAppsHelper.webAppPresets.map { it.url }
        assertTrue(urls.contains("https://web.whatsapp.com"))
        assertTrue(urls.contains("https://m.facebook.com"))
    }
}
