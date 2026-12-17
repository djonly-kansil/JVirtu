package com.example.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class VirtualPackageNode(
    val virtualSlot: Int,
    val packageKey: String,
    val cacheBytes: Long,
    val filesBytes: Long,
    val cacheFileCount: Int,
    val filesFileCount: Int,
    val pathLabel: String
) {
    val totalBytes: Long get() = cacheBytes + filesBytes
}

data class VirtualSlotNode(
    val slot: Int,
    val packages: List<VirtualPackageNode>
) {
    val totalBytes: Long get() = packages.sumOf { it.totalBytes }
}

data class VirtualObbNode(
    val packageKey: String,
    val totalBytes: Long,
    val fileCount: Int,
    val pathLabel: String
)

data class VirtualTreeSnapshot(
    val rootPath: String,
    val slots: List<VirtualSlotNode>,
    val obbPackages: List<VirtualObbNode>,
    val totalBytes: Long
)

object VirtualFsManager {

    private const val DIR_VIRTUAL = "virtual"
    private const val DIR_SDCARD = "sdcard"
    private const val DIR_ANDROID = "Android"
    private const val DIR_OBB = "obb"
    private const val DIR_CACHE = "cache"
    private const val DIR_FILES = "files"

    fun getRootDir(context: Context): File {
        return context.applicationInfo.dataDir?.let { File(it) } ?: context.filesDir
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
        val cacheJournal = File(cacheDir, ".slot_cache_journal")
        if (!cacheJournal.exists()) {
            runCatching {
                cacheJournal.writeText("v$virtualSlot:$safePkg\n")
            }
        }
        pkgDir
    }

    suspend fun recordCloneSessionTouch(
        context: Context,
        virtualSlot: Int,
        packageKey: String
    ) = withContext(Dispatchers.IO) {
        val pkgDir = getPackageSlotDir(context, virtualSlot, packageKey)
        val cacheDir = File(pkgDir, DIR_CACHE).apply { mkdirs() }
        val filesDir = File(pkgDir, DIR_FILES).apply { mkdirs() }
        runCatching {
            File(cacheDir, "session_${System.currentTimeMillis()}.tmp")
                .writeText("active_slot=$virtualSlot\n")
            File(filesDir, "last_launch.dat")
                .writeText("${System.currentTimeMillis()}\n")
        }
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

    suspend fun scanVirtualTree(context: Context): VirtualTreeSnapshot = withContext(Dispatchers.IO) {
        val virtualBase = getVirtualBaseDir(context)
        val obbBase = getObbBaseDir(context)

        val slotNodes = virtualBase.listFiles()
            ?.filter { it.isDirectory && it.name.toIntOrNull() != null }
            ?.sortedBy { it.name.toInt() }
            ?.map { slotDir ->
                val slotNum = slotDir.name.toInt()
                val pkgNodes = slotDir.listFiles()
                    ?.filter { it.isDirectory }
                    ?.sortedBy { it.name.lowercase() }
                    ?.map { pkgDir ->
                        val cacheDir = File(pkgDir, DIR_CACHE)
                        val filesDir = File(pkgDir, DIR_FILES)
                        VirtualPackageNode(
                            virtualSlot = slotNum,
                            packageKey = pkgDir.name,
                            cacheBytes = directorySize(cacheDir),
                            filesBytes = directorySize(filesDir),
                            cacheFileCount = fileCount(cacheDir),
                            filesFileCount = fileCount(filesDir),
                            pathLabel = "virtual/$slotNum/${pkgDir.name}"
                        )
                    } ?: emptyList()
                VirtualSlotNode(slot = slotNum, packages = pkgNodes)
            } ?: emptyList()

        val obbNodes = obbBase.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name.lowercase() }
            ?.map { obbDir ->
                VirtualObbNode(
                    packageKey = obbDir.name,
                    totalBytes = directorySize(obbDir),
                    fileCount = fileCount(obbDir),
                    pathLabel = "sdcard/Android/obb/${obbDir.name}"
                )
            } ?: emptyList()

        val totalBytes = slotNodes.sumOf { it.totalBytes } + obbNodes.sumOf { it.totalBytes }

        VirtualTreeSnapshot(
            rootPath = "${getRootDir(context).name}/virtual",
            slots = slotNodes,
            obbPackages = obbNodes,
            totalBytes = totalBytes
        )
    }

    private fun sanitizeSegment(raw: String): String {
        return raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    private fun directorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun fileCount(dir: File): Int {
        if (!dir.exists()) return 0
        return dir.walkTopDown().count { it.isFile }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
