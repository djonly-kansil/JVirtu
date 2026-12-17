package com.example.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VirtualPackageDao {
  @Query("SELECT * FROM virtual_packages ORDER BY updatedAtMillis DESC")
  fun observeAllPackages(): Flow<List<VirtualPackageEntity>>

  @Query("SELECT * FROM virtual_packages WHERE virtualPackageId = :id LIMIT 1")
  suspend fun getById(id: String): VirtualPackageEntity?

  @Query("SELECT * FROM virtual_packages WHERE packageName = :packageName LIMIT 1")
  suspend fun getByPackageName(packageName: String): VirtualPackageEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: VirtualPackageEntity)

  @Query("DELETE FROM virtual_packages WHERE virtualPackageId = :id")
  suspend fun deleteById(id: String)
}

@Dao
interface VirtualInstanceDao {
  @Query("SELECT * FROM virtual_instances ORDER BY createdAtMillis ASC")
  fun observeAllInstances(): Flow<List<VirtualInstanceEntity>>

  @Query("SELECT * FROM virtual_instances WHERE virtualPackageId = :pkgId ORDER BY createdAtMillis ASC")
  fun observeInstancesForPackage(pkgId: String): Flow<List<VirtualInstanceEntity>>

  @Query("SELECT * FROM virtual_instances WHERE virtualPackageId = :pkgId ORDER BY createdAtMillis ASC")
  suspend fun getInstancesForPackage(pkgId: String): List<VirtualInstanceEntity>

  @Query("SELECT * FROM virtual_instances WHERE instanceId = :instanceId LIMIT 1")
  suspend fun getById(instanceId: String): VirtualInstanceEntity?

  @Query("SELECT COUNT(*) FROM virtual_instances WHERE virtualPackageId = :pkgId")
  suspend fun countForPackage(pkgId: String): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: VirtualInstanceEntity)

  @Update
  suspend fun update(entity: VirtualInstanceEntity)

  @Query(
    "UPDATE virtual_instances SET runtimeState = :state, lastCrashMessage = :crashMsg WHERE instanceId = :instanceId",
  )
  suspend fun updateRuntimeState(instanceId: String, state: String, crashMsg: String?)

  @Query(
    "UPDATE virtual_instances SET runtimeState = :state, lastLaunchedAtMillis = :launchedAt, lastCrashMessage = NULL WHERE instanceId = :instanceId",
  )
  suspend fun markLaunched(instanceId: String, state: String, launchedAt: Long)

  @Query("UPDATE virtual_instances SET storageBytes = :bytes WHERE instanceId = :instanceId")
  suspend fun updateStorageBytes(instanceId: String, bytes: Long)

  @Query("UPDATE virtual_instances SET lastBackupAtMillis = :ts WHERE instanceId = :instanceId")
  suspend fun updateLastBackup(instanceId: String, ts: Long)

  @Query("DELETE FROM virtual_instances WHERE instanceId = :instanceId")
  suspend fun deleteById(instanceId: String)
}

@Dao
interface PermissionPolicyDao {
  @Query("SELECT * FROM logical_permission_policies WHERE instanceId = :instanceId")
  fun observeForInstance(instanceId: String): Flow<List<LogicalPermissionPolicyEntity>>

  @Query("SELECT * FROM logical_permission_policies WHERE instanceId = :instanceId")
  suspend fun getForInstance(instanceId: String): List<LogicalPermissionPolicyEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(policy: LogicalPermissionPolicyEntity)
}

@Dao
interface RuntimeLogDao {
  @Query("SELECT * FROM runtime_logs ORDER BY id DESC LIMIT :limit")
  fun observeRecentLogs(limit: Int = 300): Flow<List<RuntimeLogEntity>>

  @Query("SELECT * FROM runtime_logs WHERE instanceId = :instanceId ORDER BY id DESC LIMIT :limit")
  fun observeLogsForInstance(instanceId: String, limit: Int = 200): Flow<List<RuntimeLogEntity>>

  @Query("SELECT * FROM runtime_logs ORDER BY id DESC LIMIT :limit")
  suspend fun getRecentLogs(limit: Int = 500): List<RuntimeLogEntity>

  @Insert
  suspend fun insert(entry: RuntimeLogEntity)

  @Query("DELETE FROM runtime_logs WHERE instanceId = :instanceId")
  suspend fun clearForInstance(instanceId: String)

  @Query("DELETE FROM runtime_logs")
  suspend fun clearAll()
}

@Database(
  entities = [
    VirtualPackageEntity::class,
    VirtualInstanceEntity::class,
    LogicalPermissionPolicyEntity::class,
    RuntimeLogEntity::class,
  ],
  version = 1,
  exportSchema = false,
)
abstract class JVirtuDatabase : RoomDatabase() {
  abstract fun virtualPackageDao(): VirtualPackageDao
  abstract fun virtualInstanceDao(): VirtualInstanceDao
  abstract fun permissionPolicyDao(): PermissionPolicyDao
  abstract fun runtimeLogDao(): RuntimeLogDao

  companion object {
    @Volatile private var instance: JVirtuDatabase? = null

    fun getInstance(context: Context): JVirtuDatabase =
      instance ?: synchronized(this) {
        instance ?: Room.databaseBuilder(
          context.applicationContext,
          JVirtuDatabase::class.java,
          "jvirtu_registry.db",
        ).build().also { instance = it }
      }
  }
}
