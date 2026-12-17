package com.example.data

import android.content.Context
import com.example.engine.VirtualFsManager
import kotlinx.coroutines.flow.Flow

class CloneRepository(
    private val context: Context,
    private val cloneDao: CloneDao
) {
    val allClones: Flow<List<ClonedAppEntity>> = cloneDao.observeAllClones()
    val recentLogs: Flow<List<IsolationLogEntity>> = cloneDao.observeRecentLogs()

    suspend fun ensureSeeded() {
        if (cloneDao.getCloneCount() > 0) return

        createClone(
            entryType = ClonedEntryType.WEB_CONTAINER,
            packageKey = "web.whatsapp.com",
            baseLabel = "WhatsApp Web",
            targetUrl = "https://web.whatsapp.com"
        )
        createClone(
            entryType = ClonedEntryType.WEB_CONTAINER,
            packageKey = "web.whatsapp.com",
            baseLabel = "WhatsApp Web",
            targetUrl = "https://web.whatsapp.com"
        )
    }

    suspend fun allocateNextSlotForPackage(packageKey: String): Int {
        val usedSlots = cloneDao.getUsedSlotsForPackage(packageKey).toSet()
        var candidate = 0
        while (usedSlots.contains(candidate)) {
            candidate++
        }
        return candidate
    }

    suspend fun createClone(
        entryType: ClonedEntryType,
        packageKey: String,
        baseLabel: String,
        targetUrl: String? = null,
        customAlias: String? = null
    ): ClonedAppEntity {
        val cleanKey = packageKey.trim()
        val slot = allocateNextSlotForPackage(cleanKey)
        val alias = customAlias?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (slot == 0) baseLabel.trim() else "${baseLabel.trim()} #${slot + 1}"
        val profileName = buildWebKitProfileName(slot, cleanKey)

        VirtualFsManager.provisionCloneDirectories(
            context = context,
            virtualSlot = slot,
            packageKey = cleanKey,
            displayName = alias
        )

        val entity = ClonedAppEntity(
            virtualSlot = slot,
            entryType = entryType.name,
            packageKey = cleanKey,
            displayName = alias,
            targetUrl = targetUrl,
            webkitProfileName = profileName
        )
        val insertedId = cloneDao.insertClone(entity)
        val saved = entity.copy(id = insertedId)

        cloneDao.insertLog(
            IsolationLogEntity(
                virtualSlot = slot,
                packageKey = cleanKey,
                cloneName = alias,
                eventType = "CLONE_CREATED",
                message = "Klon '$alias' dialokasikan ke virtual/$slot/$cleanKey."
            )
        )
        return saved
    }

    suspend fun renameClone(clone: ClonedAppEntity, newAlias: String) {
        val clean = newAlias.trim()
        if (clean.isEmpty()) return
        cloneDao.updateAlias(clone.id, clean)
        cloneDao.insertLog(
            IsolationLogEntity(
                virtualSlot = clone.virtualSlot,
                packageKey = clone.packageKey,
                cloneName = clean,
                eventType = "ALIAS_UPDATED",
                message = "Alias virtual/${clone.virtualSlot}/${clone.packageKey} diubah menjadi '$clean'."
            )
        )
    }

    suspend fun toggleMuted(clone: ClonedAppEntity): ClonedAppEntity {
        val updated = clone.copy(isNotificationsMuted = !clone.isNotificationsMuted)
        cloneDao.updateClone(updated)
        cloneDao.insertLog(
            IsolationLogEntity(
                virtualSlot = updated.virtualSlot,
                packageKey = updated.packageKey,
                cloneName = updated.displayName,
                eventType = if (updated.isNotificationsMuted) "NOTIF_MUTED" else "NOTIF_UNMUTED",
                message = if (updated.isNotificationsMuted) {
                    "Notifikasi ${updated.displayName} (v${updated.virtualSlot}) disenyapkan."
                } else {
                    "Notifikasi ${updated.displayName} (v${updated.virtualSlot}) diaktifkan."
                }
            )
        )
        return updated
    }

    suspend fun recordLaunch(clone: ClonedAppEntity) {
        val now = System.currentTimeMillis()
        cloneDao.recordLaunch(clone.id, now)
        VirtualFsManager.recordCloneSessionTouch(context, clone.virtualSlot, clone.packageKey)
        cloneDao.insertLog(
            IsolationLogEntity(
                virtualSlot = clone.virtualSlot,
                packageKey = clone.packageKey,
                cloneName = clone.displayName,
                eventType = if (clone.entryType == ClonedEntryType.WEB_CONTAINER.name) "WEB_LAUNCHED" else "APP_LAUNCHED",
                message = "Membuka ${clone.displayName} pada virtual/${clone.virtualSlot}/${clone.packageKey}.",
                timestamp = now
            )
        )
    }

    suspend fun deleteClone(clone: ClonedAppEntity) {
        cloneDao.deleteCloneById(clone.id)
        val remainingForPkg = cloneDao.getCloneCountForPackage(clone.packageKey)
        VirtualFsManager.deleteCloneDirectories(
            context = context,
            virtualSlot = clone.virtualSlot,
            packageKey = clone.packageKey,
            otherClonesStillUsePackage = remainingForPkg > 0
        )
        cloneDao.insertLog(
            IsolationLogEntity(
                virtualSlot = clone.virtualSlot,
                packageKey = clone.packageKey,
                cloneName = clone.displayName,
                eventType = "CLONE_DELETED",
                message = "Menghapus klon '${clone.displayName}' beserta virtual/${clone.virtualSlot}/${clone.packageKey}."
            )
        )
    }

    suspend fun logEvent(
        virtualSlot: Int,
        packageKey: String,
        cloneName: String,
        eventType: String,
        message: String
    ) {
        cloneDao.insertLog(
            IsolationLogEntity(
                virtualSlot = virtualSlot,
                packageKey = packageKey,
                cloneName = cloneName,
                eventType = eventType,
                message = message
            )
        )
    }

    suspend fun getCloneById(id: Long): ClonedAppEntity? = cloneDao.getCloneById(id)

    private fun buildWebKitProfileName(slot: Int, packageKey: String): String {
        val safe = packageKey.lowercase().replace(Regex("[^a-z0-9]"), "_")
        return "jvirtu_v${slot}_$safe"
    }
}
