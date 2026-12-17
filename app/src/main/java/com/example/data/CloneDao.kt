package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CloneDao {
    @Query("SELECT * FROM cloned_apps ORDER BY createdAt ASC, id ASC")
    fun observeAllClones(): Flow<List<ClonedAppEntity>>

    @Query("SELECT * FROM cloned_apps WHERE id = :id LIMIT 1")
    suspend fun getCloneById(id: Long): ClonedAppEntity?

    @Query("SELECT virtualSlot FROM cloned_apps WHERE packageKey = :packageKey ORDER BY virtualSlot ASC")
    suspend fun getUsedSlotsForPackage(packageKey: String): List<Int>

    @Query("SELECT COUNT(*) FROM cloned_apps WHERE packageKey = :packageKey")
    suspend fun getCloneCountForPackage(packageKey: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertClone(clone: ClonedAppEntity): Long

    @Update
    suspend fun updateClone(clone: ClonedAppEntity)

    @Query("UPDATE cloned_apps SET displayName = :newName WHERE id = :cloneId")
    suspend fun updateAlias(cloneId: Long, newName: String)

    @Query("UPDATE cloned_apps SET launchCount = launchCount + 1, lastLaunchedAt = :timestamp WHERE id = :cloneId")
    suspend fun recordLaunch(cloneId: Long, timestamp: Long)

    @Query("DELETE FROM cloned_apps WHERE id = :cloneId")
    suspend fun deleteCloneById(cloneId: Long)

    @Query("SELECT * FROM diagnostic_reports ORDER BY executedAt DESC, id DESC")
    fun observeAllReports(): Flow<List<DiagnosticReportEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReport(report: DiagnosticReportEntity): Long

    @Query("DELETE FROM diagnostic_reports WHERE cloneId = :cloneId")
    suspend fun deleteReportsForClone(cloneId: Long)

    @Query("DELETE FROM diagnostic_reports")
    suspend fun clearAllReports()
}
