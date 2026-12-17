package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ClonedEntryType {
    INSTALLED_APP,
    IMPORTED_APK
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
    val isNotificationsMuted: Boolean = false,
    val launchCount: Int = 0,
    val lastLaunchedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)
