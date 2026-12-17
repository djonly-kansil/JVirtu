package com.example.data

import android.content.Context
import com.example.engine.ImportedApkMetadata
import com.example.engine.VirtualFsManager
import kotlinx.coroutines.flow.Flow

class CloneRepository(
    private val context: Context,
    private val cloneDao: CloneDao
) {
    val allClones: Flow<List<ClonedAppEntity>> = cloneDao.observeAllClones()

    suspend fun allocateNextSlotForPackage(packageKey: String): Int {
        val usedSlots = cloneDao.getUsedSlotsForPackage(packageKey).toSet()
        var candidate = 0
        while (usedSlots.contains(candidate)) {
            candidate++
        }
        return candidate
    }

    suspend fun createInstalledAppClone(
        packageName: String,
        baseLabel: String,
        versionName: String
    ): ClonedAppEntity {
        val cleanPkg = packageName.trim()
        val slot = allocateNextSlotForPackage(cleanPkg)
        val alias = if (slot == 0) baseLabel.trim() else "${baseLabel.trim()} #${slot + 1}"

        VirtualFsManager.provisionCloneDirectories(
            context = context,
            virtualSlot = slot,
            packageKey = cleanPkg,
            displayName = alias
        )

        val entity = ClonedAppEntity(
            virtualSlot = slot,
            entryType = ClonedEntryType.INSTALLED_APP.name,
            packageKey = cleanPkg,
            displayName = alias,
            versionName = versionName
        )
        val insertedId = cloneDao.insertClone(entity)
        return entity.copy(id = insertedId)
    }

    suspend fun createImportedApkClone(metadata: ImportedApkMetadata): ClonedAppEntity {
        val cleanPkg = metadata.packageName.trim()
        val slot = allocateNextSlotForPackage(cleanPkg)
        val alias = if (slot == 0) metadata.label.trim() else "${metadata.label.trim()} #${slot + 1}"

        VirtualFsManager.provisionCloneDirectories(
            context = context,
            virtualSlot = slot,
            packageKey = cleanPkg,
            displayName = alias
        )
        val stagedApk = VirtualFsManager.stageApkFile(
            context = context,
            virtualSlot = slot,
            packageKey = cleanPkg,
            sourceTempFile = metadata.tempFile
        )

        val entity = ClonedAppEntity(
            virtualSlot = slot,
            entryType = ClonedEntryType.IMPORTED_APK.name,
            packageKey = cleanPkg,
            displayName = alias,
            versionName = metadata.versionName,
            apkPath = stagedApk.absolutePath
        )
        val insertedId = cloneDao.insertClone(entity)
        return entity.copy(id = insertedId)
    }

    suspend fun renameClone(clone: ClonedAppEntity, newAlias: String) {
        val clean = newAlias.trim()
        if (clean.isEmpty()) return
        cloneDao.updateAlias(clone.id, clean)
    }

    suspend fun toggleMuted(clone: ClonedAppEntity): ClonedAppEntity {
        val updated = clone.copy(isNotificationsMuted = !clone.isNotificationsMuted)
        cloneDao.updateClone(updated)
        return updated
    }

    suspend fun recordLaunch(clone: ClonedAppEntity) {
        cloneDao.recordLaunch(clone.id, System.currentTimeMillis())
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
    }

    suspend fun getCloneById(id: Long): ClonedAppEntity? = cloneDao.getCloneById(id)
}
