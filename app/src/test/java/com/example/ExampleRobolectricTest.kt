package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.CloneRepository
import com.example.data.JVirtuDatabase
import com.example.engine.VirtualFsManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: JVirtuDatabase
    private lateinit var repository: CloneRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, JVirtuDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = CloneRepository(context, db.cloneDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `read app name from context`() {
        assertEquals("JVirtu", context.getString(R.string.app_name))
    }

    @Test
    fun `allocate sequential virtual slots for installed app clones`() = runTest {
        val clone1 = repository.createInstalledAppClone(
            packageName = "com.facebook.lite",
            baseLabel = "Facebook Lite",
            versionName = "1.0"
        )
        val clone2 = repository.createInstalledAppClone(
            packageName = "com.facebook.lite",
            baseLabel = "Facebook Lite",
            versionName = "1.0"
        )
        val otherApp = repository.createInstalledAppClone(
            packageName = "com.rarlab.rar",
            baseLabel = "RAR",
            versionName = "7.0"
        )

        assertEquals(0, clone1.virtualSlot)
        assertEquals(1, clone2.virtualSlot)
        assertEquals(0, otherApp.virtualSlot)
        assertEquals("Facebook Lite", clone1.displayName)
        assertEquals("Facebook Lite #2", clone2.displayName)

        assertTrue(VirtualFsManager.getPackageSlotDir(context, 0, "com.facebook.lite").exists())
        assertTrue(VirtualFsManager.getPackageSlotDir(context, 1, "com.facebook.lite").exists())

        repository.deleteClone(clone1)
        assertFalse(VirtualFsManager.getPackageSlotDir(context, 0, "com.facebook.lite").exists())
        assertTrue(VirtualFsManager.getPackageSlotDir(context, 1, "com.facebook.lite").exists())

        val cloneReused = repository.createInstalledAppClone(
            packageName = "com.facebook.lite",
            baseLabel = "Facebook Lite",
            versionName = "1.0"
        )
        assertEquals(0, cloneReused.virtualSlot)
        assertEquals(3, repository.allClones.first().size)
    }
}
