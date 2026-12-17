package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ClonedEntryEntity
import com.example.data.ClonedEntryType
import com.example.data.JVirtuDatabase
import com.example.data.SpaceRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var db: JVirtuDatabase
    private lateinit var repository: SpaceRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, JVirtuDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SpaceRepository(db.spaceDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `read app name from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("JVirtu", appName)
    }

    @Test
    fun `seed default spaces and isolate entries per space`() = runTest {
        val primaryId = repository.ensureDefaultSpacesSeeded()
        assertTrue(primaryId > 0)

        val spaces = repository.allSpaces.first()
        assertEquals(2, spaces.size)

        val workSpace = spaces.first { it.name == "Ruang Kerja" }
        repository.addClonedEntry(
            ClonedEntryEntity(
                spaceId = workSpace.id,
                entryType = ClonedEntryType.WEB_CONTAINER.name,
                displayName = "GitHub Kerja",
                targetUrl = "https://github.com",
                badgeLabel = "Kerja"
            )
        )

        val primaryEntries = repository.entriesForSpace(primaryId).first()
        val workEntries = repository.entriesForSpace(workSpace.id).first()
        assertEquals(1, primaryEntries.size)
        assertEquals(3, workEntries.size)

        repository.deleteSpace(workSpace.id)
        val remainingSpaces = repository.allSpaces.first()
        assertEquals(1, remainingSpaces.size)
        assertEquals(0, repository.entriesForSpace(workSpace.id).first().size)
    }
}
