package com.example.data

import android.content.Context
import com.example.engine.ApkBundleAnalyzer
import com.example.engine.ApkBundleInspection
import com.example.engine.VirtualFsManager
import kotlinx.coroutines.flow.Flow

class CloneRepository(
    private val context: Context,
    private val cloneDao: CloneDao
) {
    val allClones: Flow<List<ClonedAppEntity>> = cloneDao.observeAllClones()
    val allDiagnosticReports: Flow<List<DiagnosticReportEntity>> = cloneDao.observeAllReports()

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
        val inspection = ApkBundleAnalyzer.inspectInstalledPackage(context, cleanPkg)
        if (inspection != null) {
            return createCloneFromInspection(
                inspection = inspection,
                entryType = ClonedEntryType.INSTALLED_APP,
                preferredAlias = baseLabel
            )
        }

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
            versionName = versionName,
            assignedProcSlot = slot.mod(4),
            compatibilityTier = if (cleanPkg == context.packageName) {
                CompatibilityTier.SELF_HOST_COMPATIBLE.name
            } else {
                CompatibilityTier.PUBLIC_API_LIMITED.name
            }
        )
        val insertedId = cloneDao.insertClone(entity)
        return entity.copy(id = insertedId)
    }

    suspend fun createCloneFromInspection(
        inspection: ApkBundleInspection,
        entryType: ClonedEntryType = if (inspection.isSplitBundle) {
            ClonedEntryType.SPLIT_BUNDLE
        } else {
            ClonedEntryType.IMPORTED_APK
        },
        preferredAlias: String? = null
    ): ClonedAppEntity {
        val cleanPkg = inspection.packageName.trim()
        val slot = allocateNextSlotForPackage(cleanPkg)
        val baseTitle = (preferredAlias ?: inspection.label).trim()
        val alias = if (slot == 0) baseTitle else "$baseTitle #${slot + 1}"

        VirtualFsManager.provisionCloneDirectories(
            context = context,
            virtualSlot = slot,
            packageKey = cleanPkg,
            displayName = alias
        )

        val staged = VirtualFsManager.stageApkArtifacts(
            context = context,
            virtualSlot = slot,
            packageKey = cleanPkg,
            baseApkSource = inspection.baseApkFile,
            splitApkSources = inspection.splitApkFiles,
            extractedLibsByAbi = inspection.extractedLibsByAbi
        )
        inspection.cleanupTempDir?.deleteRecursively()

        val tier = when {
            cleanPkg == context.packageName -> CompatibilityTier.SELF_HOST_COMPATIBLE
            inspection.compatibleAbi.startsWith("incompatible") || inspection.hasGmsDependency ->
                CompatibilityTier.BLOCKED_GMS_OR_ABI
            else -> CompatibilityTier.PUBLIC_API_LIMITED
        }

        val entity = ClonedAppEntity(
            virtualSlot = slot,
            entryType = entryType.name,
            packageKey = cleanPkg,
            displayName = alias,
            versionName = inspection.versionName,
            apkPath = staged.baseApk.absolutePath,
            splitApkPaths = staged.splitApks.joinToString("|") { it.absolutePath },
            detectedAbis = inspection.detectedAbis.joinToString(","),
            activeAbi = inspection.compatibleAbi,
            signingSha256 = inspection.signingSha256,
            targetSdk = inspection.targetSdk,
            minSdk = inspection.minSdk,
            hasGmsDependency = inspection.hasGmsDependency,
            missingHostPermissions = inspection.missingHostPermissions.joinToString(","),
            componentSummary = inspection.componentSummary,
            assignedProcSlot = slot.mod(4),
            compatibilityTier = tier.name
        )
        val insertedId = cloneDao.insertClone(entity)
        return entity.copy(id = insertedId)
    }

    suspend fun saveDiagnosticReport(report: DiagnosticReportEntity): Long {
        return cloneDao.insertReport(report)
    }

    suspend fun clearAllDiagnosticReports() {
        cloneDao.clearAllReports()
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
        cloneDao.deleteReportsForClone(clone.id)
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
