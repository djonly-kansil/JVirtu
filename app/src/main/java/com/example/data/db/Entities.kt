package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "virtual_packages")
data class VirtualPackageEntity(
  @PrimaryKey val virtualPackageId: String,
  val packageName: String,
  val label: String,
  val versionName: String,
  val versionCode: Long,
  val minSdk: Int,
  val targetSdk: Int,
  val signerSha256: String,
  val baseApkPath: String,
  val baseApkSha256: String,
  val splitApkPathsJson: String,
  val supportedAbisJson: String,
  val nativeLibsJson: String,
  val applicationClassName: String?,
  val launchableActivity: String?,
  val activitiesJson: String,
  val servicesJson: String,
  val receiversJson: String,
  val providersJson: String,
  val requestedPermissionsJson: String,
  val iconPath: String?,
  val totalApkBytes: Long,
  val importedAtMillis: Long,
  val updatedAtMillis: Long,
  val parseStatus: String,
  val compatibilitySummary: String,
)

@Entity(
  tableName = "virtual_instances",
  foreignKeys = [
    ForeignKey(
      entity = VirtualPackageEntity::class,
      parentColumns = ["virtualPackageId"],
      childColumns = ["virtualPackageId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index("virtualPackageId")],
)
data class VirtualInstanceEntity(
  @PrimaryKey val instanceId: String,
  val virtualPackageId: String,
  val displayName: String,
  val customIconColorHex: String?,
  val createdAtMillis: Long,
  val lastLaunchedAtMillis: Long?,
  val runtimeState: String,
  val preferredProcessSlot: String,
  val dataDirPath: String,
  val storageBytes: Long,
  val lastBackupAtMillis: Long?,
  val lastCrashMessage: String?,
)

@Entity(
  tableName = "logical_permission_policies",
  primaryKeys = ["instanceId", "permissionName"],
  foreignKeys = [
    ForeignKey(
      entity = VirtualInstanceEntity::class,
      parentColumns = ["instanceId"],
      childColumns = ["instanceId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index("instanceId")],
)
data class LogicalPermissionPolicyEntity(
  val instanceId: String,
  val permissionName: String,
  val allowedByInstancePolicy: Boolean,
  val updatedAtMillis: Long,
)

@Entity(
  tableName = "runtime_logs",
  indices = [Index("instanceId"), Index("timestampMillis")],
)
data class RuntimeLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val timestampMillis: Long,
  val virtualPackageId: String,
  val instanceId: String,
  val sessionId: String,
  val componentClass: String,
  val lifecycleEvent: String,
  val level: String,
  val message: String,
  val stackTrace: String?,
)
