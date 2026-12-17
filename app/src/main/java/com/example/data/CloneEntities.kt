package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ClonedEntryType {
    INSTALLED_APP,
    IMPORTED_APK,
    SPLIT_BUNDLE
}

enum class CompatibilityTier {
    SELF_HOST_COMPATIBLE,
    PUBLIC_API_LIMITED,
    BLOCKED_GMS_OR_ABI
}

enum class DiagnosticOutcome {
    PASSED,
    FAILED,
    NOT_TESTED
}

@Entity(tableName = "cloned_apps")
data class ClonedAppEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val virtualSlot: Int,
    val entryType: String,
    val packageKey: String,
    val displayName: String,
    val versionName: String = "",
    val apkPath: String? = null,
    val splitApkPaths: String = "",
    val detectedAbis: String = "",
    val activeAbi: String = "",
    val signingSha256: String = "",
    val targetSdk: Int = 0,
    val minSdk: Int = 0,
    val hasGmsDependency: Boolean = false,
    val missingHostPermissions: String = "",
    val componentSummary: String = "",
    val assignedProcSlot: Int = 0,
    val compatibilityTier: String = CompatibilityTier.PUBLIC_API_LIMITED.name,
    val isNotificationsMuted: Boolean = false,
    val launchCount: Int = 0,
    val lastLaunchedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "diagnostic_reports")
data class DiagnosticReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cloneId: Long,
    val virtualSlot: Int,
    val processName: String,
    val testKey: String,
    val title: String,
    val outcome: String,
    val detail: String,
    val executedAt: Long = System.currentTimeMillis()
)
