package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ClonedEntryType {
    NATIVE_APP,
    WEB_CONTAINER
}

@Entity(tableName = "cloned_apps")
data class ClonedAppEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val virtualSlot: Int,
    val entryType: String,
    val packageKey: String,
    val displayName: String,
    val targetUrl: String? = null,
    val webkitProfileName: String,
    val isNotificationsMuted: Boolean = false,
    val launchCount: Int = 0,
    val lastLaunchedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "isolation_logs")
data class IsolationLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val virtualSlot: Int,
    val packageKey: String,
    val cloneName: String,
    val eventType: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)
