package com.example

import com.example.data.ClonedEntryType
import com.example.engine.VirtualFsManager
import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun formatBytes_formatsUnitsCorrectly() {
        assertEquals("512 B", VirtualFsManager.formatBytes(512L))
        assertEquals("2 KB", VirtualFsManager.formatBytes(2048L))
        assertEquals("1.5 MB", VirtualFsManager.formatBytes((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun clonedEntryTypes_matchExpectedModes() {
        assertEquals(3, ClonedEntryType.entries.size)
        assertEquals("INSTALLED_APP", ClonedEntryType.INSTALLED_APP.name)
        assertEquals("IMPORTED_APK", ClonedEntryType.IMPORTED_APK.name)
        assertEquals("SPLIT_BUNDLE", ClonedEntryType.SPLIT_BUNDLE.name)
    }
}
