package com.example.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class SlotStorageLayout(
    val virtualSlot: Int,
    val packageKey: String,
    val externalSlotDir: File,
    val internalDataDir: File,
    val filesDir: File,
    val cacheDir: File,
    val codeCacheDir: File,
    val noBackupDir: File,
    val databasesDir: File,
    val sharedPrefsDir: File,
    val obbDir: File,
    val splitsDir: File,
    val nativeLibRootDir: File
)

object VirtualFsManager {

    private const val DIR_VIRTUAL = "virtual"
    private const val DIR_VIRTUAL_EXEC = "virtual_exec"
    private const val DIR_VIRTUAL_DATA = "virtual_data"
    private const val DIR_SDCARD = "sdcard"
    private const val DIR_ANDROID = "Android"
    private const val DIR_OBB = "obb"
    private const val DIR_CACHE = "cache"
    private const val DIR_FILES = "files"
    private const val DIR_DATABASES = "databases"
    private const val DIR_SHARED_PREFS = "shared_prefs"
    private const val DIR_CODE_CACHE = "code_cache"
    private const val DIR_NO_BACKUP = "no_backup"
    private const val DIR_SPLITS = "splits"
    private const val DIR_LIB = "lib"

    fun getRootDir(context: Context): File {
        val extFiles = context.getExternalFilesDir(null)?.apply { mkdirs() }
        context.externalCacheDir?.mkdirs()

        if (extFiles != null) {
            val extAppRoot = extFiles.parentFile
            if (extAppRoot != null) {
                val directVirtual = File(extAppRoot, DIR_VIRTUAL)
                if (directVirtual.exists() && directVirtual.isDirectory) {
                    return extAppRoot
                }
                if (directVirtual.mkdirs()) {
                    val probe = File(directVirtual, ".jvirtu_probe")
                    val canWriteDirect = runCatching {
                        probe.writeText("ok")
                        probe.delete()
                        true
                    }.getOrDefault(false)
                    if (canWriteDirect) {
                        return extAppRoot
                    }
                }
            }
            return extFiles
        }
        return context.filesDir
    }

    fun ensureExternalDataDirsInitialized(context: Context): File {
        val root = getRootDir(context)
        getVirtualBaseDir(context).mkdirs()
        getObbBaseDir(context).mkdirs()
        File(context.filesDir, DIR_VIRTUAL_DATA).mkdirs()
        File(context.filesDir, DIR_VIRTUAL_EXEC).mkdirs()
        return root
    }

    fun getVirtualBaseDir(context: Context): File = File(getRootDir(context), DIR_VIRTUAL)

    fun getObbBaseDir(context: Context): File {
        val sdcard = File(getRootDir(context), DIR_SDCARD)
        val androidDir = File(sdcard, DIR_ANDROID)
        return File(androidDir, DIR_OBB)
    }

    fun getPackageSlotDir(context: Context, virtualSlot: Int, packageKey: String): File {
        val slotDir = File(getVirtualBaseDir(context), virtualSlot.toString())
        return File(slotDir, sanitizeSegment(packageKey))
    }

    fun getSlotLayout(context: Context, virtualSlot: Int, packageKey: String): SlotStorageLayout {
        val safePkg = sanitizeSegment(packageKey)
        val extDir = getPackageSlotDir(context, virtualSlot, safePkg)
        val intDataDir = File(File(File(context.filesDir, DIR_VIRTUAL_DATA), virtualSlot.toString()), safePkg)
        val execBase = File(File(File(context.filesDir, DIR_VIRTUAL_EXEC), virtualSlot.toString()), safePkg)
        return SlotStorageLayout(
            virtualSlot = virtualSlot,
            packageKey = safePkg,
            externalSlotDir = extDir,
            internalDataDir = intDataDir,
            filesDir = File(intDataDir, DIR_FILES),
            cacheDir = File(intDataDir, DIR_CACHE),
            codeCacheDir = File(intDataDir, DIR_CODE_CACHE),
            noBackupDir = File(intDataDir, DIR_NO_BACKUP),
            databasesDir = File(intDataDir, DIR_DATABASES),
            sharedPrefsDir = File(intDataDir, DIR_SHARED_PREFS),
            obbDir = File(getObbBaseDir(context), safePkg),
            splitsDir = File(execBase, DIR_SPLITS),
            nativeLibRootDir = File(execBase, DIR_LIB)
        )
    }

    fun getDisplayPath(context: Context, virtualSlot: Int, packageKey: String): String {
        val pkgDir = getPackageSlotDir(context, virtualSlot, packageKey)
        val path = pkgDir.absolutePath
        val androidDataIdx = path.indexOf("/Android/data/")
        return if (androidDataIdx >= 0) path.substring(androidDataIdx) else path
    }

    suspend fun provisionCloneDirectories(
        context: Context,
        virtualSlot: Int,
        packageKey: String,
        displayName: String
    ): File = withContext(Dispatchers.IO) {
        val layout = getSlotLayout(context, virtualSlot, packageKey)
        layout.externalSlotDir.mkdirs()
        File(layout.externalSlotDir, DIR_CACHE).mkdirs()
        File(layout.externalSlotDir, DIR_FILES).mkdirs()

        layout.internalDataDir.mkdirs()
        layout.filesDir.mkdirs()
        layout.cacheDir.mkdirs()
        layout.codeCacheDir.mkdirs()
        layout.noBackupDir.mkdirs()
        layout.databasesDir.mkdirs()
        layout.sharedPrefsDir.mkdirs()
        layout.obbDir.mkdirs()
        layout.splitsDir.mkdirs()
        layout.nativeLibRootDir.mkdirs()

        val slotMeta = File(layout.filesDir, ".jvirtu_slot.meta")
        if (!slotMeta.exists()) {
            runCatching {
                slotMeta.writeText(
                    "slot=$virtualSlot\npackage=${layout.packageKey}\nalias=$displayName\ncreated=${System.currentTimeMillis()}\n"
                )
            }
        }
        val extMeta = File(File(layout.externalSlotDir, DIR_FILES), ".jvirtu_slot.meta")
        if (!extMeta.exists()) {
            runCatching {
                extMeta.writeText(
                    "slot=$virtualSlot\npackage=${layout.packageKey}\nalias=$displayName\n"
                )
            }
        }
        layout.externalSlotDir
    }

    /**
     * Enforces read-only (W^X) file attributes required by Safer Dynamic Code Loading
     * on Android 14+ (API 34+) for DEX/APK and Android 17 (API 37+) for native .so libs.
     */
    fun enforceReadOnlyArtifact(file: File): Boolean {
        if (!file.exists()) return false
        return runCatching {
            file.setWritable(false, false)
            file.setReadable(true, false)
            file.setReadOnly()
        }.getOrDefault(false)
    }

    suspend fun stageApkArtifacts(
        context: Context,
        virtualSlot: Int,
        packageKey: String,
        baseApkSource: File,
        splitApkSources: List<File>,
        extractedLibsByAbi: Map<String, List<File>>
    ): StagedArtifacts = withContext(Dispatchers.IO) {
        val layout = getSlotLayout(context, virtualSlot, packageKey)
        layout.splitsDir.mkdirs()
        layout.nativeLibRootDir.mkdirs()

        val stagedBase = File(layout.splitsDir, "base.apk")
        if (stagedBase.exists()) stagedBase.setWritable(true)
        baseApkSource.copyTo(stagedBase, overwrite = true)
        enforceReadOnlyArtifact(stagedBase)

        val stagedSplits = splitApkSources.mapIndexed { idx, splitSrc ->
            val targetName = splitSrc.name.takeIf { it.endsWith(".apk", ignoreCase = true) }
                ?: "split_$idx.apk"
            val target = File(layout.splitsDir, targetName)
            if (target.exists()) target.setWritable(true)
            splitSrc.copyTo(target, overwrite = true)
            enforceReadOnlyArtifact(target)
            target
        }

        val stagedLibDirs = mutableMapOf<String, File>()
        extractedLibsByAbi.forEach { (abi, libs) ->
            val abiDir = File(layout.nativeLibRootDir, abi).apply { mkdirs() }
            libs.forEach { libFile ->
                val targetLib = File(abiDir, libFile.name)
                if (targetLib.exists()) targetLib.setWritable(true)
                libFile.copyTo(targetLib, overwrite = true)
                enforceReadOnlyArtifact(targetLib)
            }
            stagedLibDirs[abi] = abiDir
        }

        StagedArtifacts(
            baseApk = stagedBase,
            splitApks = stagedSplits,
            libDirsByAbi = stagedLibDirs
        )
    }

    suspend fun clearSlotCache(
        context: Context,
        virtualSlot: Int,
        packageKey: String
    ): Long = withContext(Dispatchers.IO) {
        val layout = getSlotLayout(context, virtualSlot, packageKey)
        var clearedBytes = 0L
        listOf(
            layout.cacheDir,
            layout.codeCacheDir,
            File(layout.externalSlotDir, DIR_CACHE)
        ).forEach { dir ->
            if (dir.exists()) {
                clearedBytes += directorySize(dir)
                dir.listFiles()?.forEach { deleteRecursivelyWritable(it) }
                dir.mkdirs()
            }
        }
        clearedBytes
    }

    suspend fun deleteCloneDirectories(
        context: Context,
        virtualSlot: Int,
        packageKey: String,
        otherClonesStillUsePackage: Boolean
    ) = withContext(Dispatchers.IO) {
        val layout = getSlotLayout(context, virtualSlot, packageKey)
        deleteRecursivelyWritable(layout.externalSlotDir)
        deleteRecursivelyWritable(layout.internalDataDir)
        deleteRecursivelyWritable(layout.splitsDir.parentFile)

        val extSlotDir = File(getVirtualBaseDir(context), virtualSlot.toString())
        if (extSlotDir.exists() && (extSlotDir.listFiles()?.isEmpty() == true)) {
            extSlotDir.delete()
        }
        if (!otherClonesStillUsePackage) {
            deleteRecursivelyWritable(layout.obbDir)
        }
    }

    suspend fun getSlotTotalBytes(
        context: Context,
        virtualSlot: Int,
        packageKey: String
    ): Long = withContext(Dispatchers.IO) {
        val layout = getSlotLayout(context, virtualSlot, packageKey)
        directorySize(layout.externalSlotDir) +
            directorySize(layout.internalDataDir) +
            directorySize(layout.splitsDir.parentFile)
    }

    fun calculateTotalVirtualBytes(context: Context): Long {
        val vExt = directorySize(getVirtualBaseDir(context))
        val vObb = directorySize(getObbBaseDir(context))
        val vIntData = directorySize(File(context.filesDir, DIR_VIRTUAL_DATA))
        val vIntExec = directorySize(File(context.filesDir, DIR_VIRTUAL_EXEC))
        return vExt + vObb + vIntData + vIntExec
    }

    private fun deleteRecursivelyWritable(file: File?) {
        if (file == null || !file.exists()) return
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteRecursivelyWritable(it) }
        }
        file.setWritable(true)
        file.delete()
    }

    private fun sanitizeSegment(raw: String): String {
        return raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}

data class StagedArtifacts(
    val baseApk: File,
    val splitApks: List<File>,
    val libDirsByAbi: Map<String, File>
)
