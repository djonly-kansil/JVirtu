package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SpaceDao {
    @Query("SELECT * FROM space_profiles ORDER BY id ASC")
    fun observeAllSpaces(): Flow<List<SpaceProfileEntity>>

    @Query("SELECT COUNT(*) FROM space_profiles")
    suspend fun getSpaceCount(): Int

    @Query("SELECT * FROM space_profiles WHERE id = :spaceId LIMIT 1")
    suspend fun getSpaceById(spaceId: Long): SpaceProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpace(space: SpaceProfileEntity): Long

    @Update
    suspend fun updateSpace(space: SpaceProfileEntity)

    @Query("DELETE FROM space_profiles WHERE id = :spaceId")
    suspend fun deleteSpaceById(spaceId: Long)

    @Query("SELECT * FROM cloned_entries ORDER BY lastLaunchedAt DESC, createdAt DESC")
    fun observeAllEntries(): Flow<List<ClonedEntryEntity>>

    @Query("SELECT * FROM cloned_entries WHERE spaceId = :spaceId ORDER BY lastLaunchedAt DESC, createdAt DESC")
    fun observeEntriesForSpace(spaceId: Long): Flow<List<ClonedEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: ClonedEntryEntity): Long

    @Query("UPDATE cloned_entries SET launchCount = launchCount + 1, lastLaunchedAt = :timestamp WHERE id = :entryId")
    suspend fun recordEntryLaunch(entryId: Long, timestamp: Long)

    @Query("DELETE FROM cloned_entries WHERE id = :entryId")
    suspend fun deleteEntryById(entryId: Long)

    @Query("SELECT * FROM isolation_logs ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 40): Flow<List<IsolationLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: IsolationLogEntity): Long
}
