package com.example.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object VirtualFsManager {

    private const val DIR_VIRTUAL = "virtual"
    private const val DIR_SDCARD = "sdcard"
    private const val DIR_ANDROID = "Android"
    private const val DIR_OBB = "obb"
    private const val DIR_CACHE = "cache"
    private const val DIR_FILES = "files"

    /**
     * Resolves the writable root for JVirtu under /storage/emulated/0/Android/data/com.jvirtu.virtual/.
     * Ensures external files/ and cache/ directories are initialized on first call.
     */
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
        val safePkg = sanitizeSegment(packageKey)
        val pkgDir = getPackageSlotDir(context, virtualSlot, safePkg)
        val cacheDir = File(pkgDir, DIR_CACHE)
        val filesDir = File(pkgDir, DIR_FILES)
        val obbDir = File(getObbBaseDir(context), safePkg)

        cacheDir.mkdirs()
        filesDir.mkdirs()
        obbDir.mkdirs()

        val slotMeta = File(filesDir, ".jvirtu_slot.meta")
        if (!slotMeta.exists()) {
            runCatching {
                slotMeta.writeText(
                    "slot=$virtualSlot\npackage=$safePkg\nalias=$displayName\ncreated=${System.currentTimeMillis()}\n"
                )
            }
        }
        pkgDir
    }

    suspend fun stageApkFile(
        context: Context,
        virtualSlot: Int,
        packageKey: String,
        sourceTempFile: File
    ): File = withContext(Dispatchers.IO) {
        val safePkg = sanitizeSegment(packageKey)
        val filesDir = File(getPackageSlotDir(context, virtualSlot, safePkg), DIR_FILES).apply { mkdirs() }
        val targetApk = File(filesDir, "base.apk")
        sourceTempFile.copyTo(targetApk, overwrite = true)
        sourceTempFile.delete()
        targetApk
    }

    suspend fun clearSlotCache(
        context: Context,
        virtualSlot: Int,
        packageKey: String
    ): Long = withContext(Dispatchers.IO) {
        val cacheDir = File(getPackageSlotDir(context, virtualSlot, packageKey), DIR_CACHE)
        if (!cacheDir.exists()) return@withContext 0L
        val clearedBytes = directorySize(cacheDir)
        cacheDir.listFiles()?.forEach { child ->
            child.deleteRecursively()
        }
        cacheDir.mkdirs()
        clearedBytes
    }

    suspend fun deleteCloneDirectories(
        context: Context,
        virtualSlot: Int,
        packageKey: String,
        otherClonesStillUsePackage: Boolean
    ) = withContext(Dispatchers.IO) {
        val safePkg = sanitizeSegment(packageKey)
        val pkgDir = getPackageSlotDir(context, virtualSlot, safePkg)
        if (pkgDir.exists()) {
            pkgDir.deleteRecursively()
        }
        val slotDir = File(getVirtualBaseDir(context), virtualSlot.toString())
        if (slotDir.exists() && (slotDir.listFiles()?.isEmpty() == true)) {
            slotDir.delete()
        }
        if (!otherClonesStillUsePackage) {
            val obbDir = File(getObbBaseDir(context), safePkg)
            if (obbDir.exists()) {
                obbDir.deleteRecursively()
            }
        }
    }

    suspend fun getSlotTotalBytes(
        context: Context,
        virtualSlot: Int,
        packageKey: String
    ): Long = withContext(Dispatchers.IO) {
        directorySize(getPackageSlotDir(context, virtualSlot, packageKey))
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
