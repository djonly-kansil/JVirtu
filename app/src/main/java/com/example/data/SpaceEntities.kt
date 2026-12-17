package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ClonedEntryType {
    NATIVE_APP,
    WEB_CONTAINER
}

@Entity(tableName = "space_profiles")
data class SpaceProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val accentColorHex: Long,
    val iconKey: String,
    val webkitProfileName: String,
    val isNotificationsMuted: Boolean = false,
    val isHibernated: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cloned_entries",
    foreignKeys = [
        ForeignKey(
            entity = SpaceProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["spaceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["spaceId"])]
)
data class ClonedEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val spaceId: Long,
    val entryType: String,
    val displayName: String,
    val packageName: String? = null,
    val targetUrl: String? = null,
    val badgeLabel: String = "",
    val launchCount: Int = 0,
    val lastLaunchedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "isolation_logs",
    foreignKeys = [
        ForeignKey(
            entity = SpaceProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["spaceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["spaceId"])]
)
data class IsolationLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val spaceId: Long,
    val spaceName: String,
    val eventType: String,
    val message: String,
    val timestamp: Long = System.currentTimeMillis()
)
