package com.example.data

import kotlinx.coroutines.flow.Flow

class SpaceRepository(private val spaceDao: SpaceDao) {
    val allSpaces: Flow<List<SpaceProfileEntity>> = spaceDao.observeAllSpaces()
    val allEntries: Flow<List<ClonedEntryEntity>> = spaceDao.observeAllEntries()
    val recentLogs: Flow<List<IsolationLogEntity>> = spaceDao.observeRecentLogs()

    fun entriesForSpace(spaceId: Long): Flow<List<ClonedEntryEntity>> =
        spaceDao.observeEntriesForSpace(spaceId)

    suspend fun ensureDefaultSpacesSeeded(): Long {
        if (spaceDao.getSpaceCount() > 0) {
            return -1L
        }
        val now = System.currentTimeMillis()
        val primaryId = spaceDao.insertSpace(
            SpaceProfileEntity(
                name = "Ruang Utama",
                accentColorHex = 0xFF00D1FFL,
                iconKey = "layers",
                webkitProfileName = "jvirtu_space_primary",
                isNotificationsMuted = false,
                isHibernated = false,
                createdAt = now
            )
        )
        val workId = spaceDao.insertSpace(
            SpaceProfileEntity(
                name = "Ruang Kerja",
                accentColorHex = 0xFF4F7BFFL,
                iconKey = "work",
                webkitProfileName = "jvirtu_space_work",
                isNotificationsMuted = false,
                isHibernated = false,
                createdAt = now + 1
            )
        )
        spaceDao.insertEntry(
            ClonedEntryEntity(
                spaceId = primaryId,
                entryType = ClonedEntryType.WEB_CONTAINER.name,
                displayName = "WhatsApp Pribadi",
                targetUrl = "https://web.whatsapp.com",
                badgeLabel = "Utama",
                createdAt = now
            )
        )
        spaceDao.insertEntry(
            ClonedEntryEntity(
                spaceId = workId,
                entryType = ClonedEntryType.WEB_CONTAINER.name,
                displayName = "WhatsApp Kerja",
                targetUrl = "https://web.whatsapp.com",
                badgeLabel = "Kerja",
                createdAt = now + 1
            )
        )
        spaceDao.insertEntry(
            ClonedEntryEntity(
                spaceId = workId,
                entryType = ClonedEntryType.WEB_CONTAINER.name,
                displayName = "Telegram Kantor",
                targetUrl = "https://web.telegram.org",
                badgeLabel = "Kerja",
                createdAt = now + 2
            )
        )
        spaceDao.insertLog(
            IsolationLogEntity(
                spaceId = primaryId,
                spaceName = "Ruang Utama",
                eventType = "SPACE_READY",
                message = "Profil isolasi Ruang Utama & Ruang Kerja siap digunakan.",
                timestamp = now
            )
        )
        return primaryId
    }

    suspend fun createSpace(
        name: String,
        accentColorHex: Long,
        iconKey: String
    ): Long {
        val uniqueSuffix = System.currentTimeMillis().toString(36)
        val spaceId = spaceDao.insertSpace(
            SpaceProfileEntity(
                name = name.trim(),
                accentColorHex = accentColorHex,
                iconKey = iconKey,
                webkitProfileName = "jvirtu_space_$uniqueSuffix"
            )
        )
        spaceDao.insertLog(
            IsolationLogEntity(
                spaceId = spaceId,
                spaceName = name.trim(),
                eventType = "SPACE_CREATED",
                message = "Ruang terisolasi '${name.trim()}' dibuat dengan profil WebKit terpisah."
            )
        )
        return spaceId
    }

    suspend fun updateSpace(space: SpaceProfileEntity) {
        spaceDao.updateSpace(space)
    }

    suspend fun deleteSpace(spaceId: Long) {
        spaceDao.deleteSpaceById(spaceId)
    }

    suspend fun addClonedEntry(entry: ClonedEntryEntity): Long {
        return spaceDao.insertEntry(entry)
    }

    suspend fun removeClonedEntry(entryId: Long) {
        spaceDao.deleteEntryById(entryId)
    }

    suspend fun markLaunched(entry: ClonedEntryEntity, spaceName: String) {
        val now = System.currentTimeMillis()
        spaceDao.recordEntryLaunch(entry.id, now)
        val eventType = if (entry.entryType == ClonedEntryType.WEB_CONTAINER.name) {
            "WEB_LAUNCHED"
        } else {
            "APP_LAUNCHED"
        }
        spaceDao.insertLog(
            IsolationLogEntity(
                spaceId = entry.spaceId,
                spaceName = spaceName,
                eventType = eventType,
                message = "Membuka ${entry.displayName} di ruang $spaceName.",
                timestamp = now
            )
        )
    }

    suspend fun logIsolationEvent(
        spaceId: Long,
        spaceName: String,
        eventType: String,
        message: String
    ) {
        spaceDao.insertLog(
            IsolationLogEntity(
                spaceId = spaceId,
                spaceName = spaceName,
                eventType = eventType,
                message = message
            )
        )
    }
}
