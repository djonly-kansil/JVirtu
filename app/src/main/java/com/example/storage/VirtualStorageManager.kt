package com.example.storage

import android.content.Context
import com.example.registry.InstanceStorageBreakdown
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class InstanceStoragePaths(
  val rootDir: File,
  val dataDir: File,
  val filesDir: File,
  val cacheDir: File,
  val codeCacheDir: File,
  val noBackupDir: File,
  val sharedPrefsDir: File,
  val databasesDir: File,
  val configDir: File,
)

class VirtualStorageManager(rootFilesDir: File) {
  constructor(context: Context) : this(context.filesDir)

  private val virtualRoot = File(rootFilesDir, "virtual").apply { mkdirs() }
  private val guestsRoot = File(virtualRoot, "guests").apply { mkdirs() }
  private val instancesRoot = File(virtualRoot, "instances").apply { mkdirs() }
  private val registryRoot = File(virtualRoot, "registry").apply { mkdirs() }
  private val prefsCache = ConcurrentHashMap<String, VirtualSharedPreferences>()

  fun registryDir(): File = registryRoot

  fun guestsDir(): File = guestsRoot

  fun guestPackageRoot(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, sanitizeSegment(virtualPackageId)).apply { mkdirs() }

  fun guestApkDir(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, "${sanitizeSegment(virtualPackageId)}/apk").apply { mkdirs() }

  fun guestSplitsDir(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, "${sanitizeSegment(virtualPackageId)}/apk/splits").apply { mkdirs() }

  fun guestNativeDir(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, "${sanitizeSegment(virtualPackageId)}/lib").apply { mkdirs() }

  fun cleanupStaleGuestTransactions() {
    guestsRoot.listFiles()?.forEach { pkgRoot ->
      if (!pkgRoot.isDirectory) return@forEach
      val liveApk = File(pkgRoot, "apk")
      val backups = pkgRoot.listFiles { f -> f.isDirectory && f.name.startsWith("apk_backup_") } ?: emptyArray()
      val stagings = pkgRoot.listFiles { f -> f.isDirectory && f.name.startsWith("apk_staging_") } ?: emptyArray()
      if (!liveApk.exists() && backups.isNotEmpty()) {
        backups.first().renameTo(liveApk)
      }
      backups.forEach { dir ->
        dir.walkTopDown().forEach { it.setWritable(true) }
        dir.deleteRecursively()
      }
      stagings.forEach { dir ->
        dir.walkTopDown().forEach { it.setWritable(true) }
        dir.deleteRecursively()
      }
    }
  }

  fun deleteVirtualPackageStorage(virtualPackageId: String) {
    val pkgRoot = resolveChildSafe(guestsRoot, sanitizeSegment(virtualPackageId))
    if (pkgRoot.exists()) {
      pkgRoot.walkTopDown().forEach { it.setWritable(true) }
      pkgRoot.deleteRecursively()
    }
  }

  fun instancePaths(instanceId: String): InstanceStoragePaths {
    val safeId = sanitizeSegment(instanceId)
    val root = resolveChildSafe(instancesRoot, safeId).apply { mkdirs() }
    val data = resolveChildSafe(root, "data").apply { mkdirs() }
    val files = resolveChildSafe(root, "files").apply { mkdirs() }
    val cache = resolveChildSafe(root, "cache").apply { mkdirs() }
    val codeCache = resolveChildSafe(root, "code_cache").apply { mkdirs() }
    val noBackup = resolveChildSafe(root, "no_backup").apply { mkdirs() }
    val sharedPrefs = resolveChildSafe(root, "shared_prefs").apply { mkdirs() }
    val databases = resolveChildSafe(root, "databases").apply { mkdirs() }
    val config = resolveChildSafe(root, "config").apply { mkdirs() }
    return InstanceStoragePaths(
      rootDir = root,
      dataDir = data,
      filesDir = files,
      cacheDir = cache,
      codeCacheDir = codeCache,
      noBackupDir = noBackup,
      sharedPrefsDir = sharedPrefs,
      databasesDir = databases,
      configDir = config,
    )
  }

  fun getSharedPreferences(instanceId: String, name: String): VirtualSharedPreferences {
    val safeName = sanitizeSegment(name)
    val paths = instancePaths(instanceId)
    val file = resolveChildSafe(paths.sharedPrefsDir, "$safeName.xml")
    return prefsCache.getOrPut(file.canonicalPath) { VirtualSharedPreferences(file) }
  }

  fun resolveInstanceFile(baseDir: File, fileName: String): File {
    val clean = sanitizeSegment(fileName)
    return resolveChildSafe(baseDir, clean)
  }

  fun clearInstanceCache(instanceId: String) {
    val paths = instancePaths(instanceId)
    listOf(paths.cacheDir, paths.codeCacheDir).forEach { dir ->
      dir.deleteRecursively()
      dir.mkdirs()
    }
  }

  fun clearInstanceData(instanceId: String) {
    val paths = instancePaths(instanceId)
    val prefix = paths.sharedPrefsDir.canonicalPath
    prefsCache.keys.filter { it.startsWith(prefix) }.forEach { prefsCache.remove(it) }
    listOf(
      paths.dataDir,
      paths.filesDir,
      paths.cacheDir,
      paths.codeCacheDir,
      paths.noBackupDir,
      paths.sharedPrefsDir,
      paths.databasesDir,
    ).forEach { dir ->
      dir.deleteRecursively()
      dir.mkdirs()
    }
  }

  fun duplicateInstanceData(sourceInstanceId: String, targetInstanceId: String) {
    val src = instancePaths(sourceInstanceId)
    val dst = instancePaths(targetInstanceId)
    val subDirs = listOf("data", "files", "shared_prefs", "databases", "no_backup", "config")
    val stagedTmp = File(dst.rootDir.parentFile, "${dst.rootDir.name}_dup_tmp").apply {
      deleteRecursively()
      mkdirs()
    }
    try {
      for (sub in subDirs) {
        val srcDir = resolveChildSafe(src.rootDir, sub)
        val tmpSub = resolveChildSafe(stagedTmp, sub).apply { mkdirs() }
        if (srcDir.exists()) {
          srcDir.walkTopDown().forEach { entry ->
            val rel = entry.relativeTo(srcDir).path
            if (rel.isEmpty() || rel == "last_crash.json") return@forEach
            val destFile = resolveChildSafe(tmpSub, rel)
            if (entry.isDirectory) {
              destFile.mkdirs()
            } else {
              destFile.parentFile?.mkdirs()
              entry.copyTo(destFile, overwrite = true)
            }
          }
        }
      }
      // Move staged subdirs cleanly into destination instance
      for (sub in subDirs) {
        val targetSub = resolveChildSafe(dst.rootDir, sub)
        val tmpSub = resolveChildSafe(stagedTmp, sub)
        targetSub.deleteRecursively()
        if (!tmpSub.renameTo(targetSub)) {
          tmpSub.copyRecursively(targetSub, overwrite = true)
        }
      }
      // Ensure cache dirs exist fresh
      dst.cacheDir.mkdirs()
      dst.codeCacheDir.mkdirs()
    } finally {
      stagedTmp.deleteRecursively()
    }
  }

  fun deleteInstanceStorage(instanceId: String) {
    val paths = instancePaths(instanceId)
    val prefix = paths.sharedPrefsDir.canonicalPath
    prefsCache.keys.filter { it.startsWith(prefix) }.forEach { prefsCache.remove(it) }
    paths.rootDir.deleteRecursively()
  }

  fun calculateStorageBreakdown(instanceId: String): InstanceStorageBreakdown {
    val paths = instancePaths(instanceId)
    val filesBytes = dirBytes(paths.filesDir)
    val prefsBytes = dirBytes(paths.sharedPrefsDir)
    val dbBytes = dirBytes(paths.databasesDir)
    val cacheBytes = dirBytes(paths.cacheDir) + dirBytes(paths.codeCacheDir)
    val otherBytes = dirBytes(paths.dataDir) + dirBytes(paths.noBackupDir) + dirBytes(paths.configDir)
    return InstanceStorageBreakdown(
      filesBytes = filesBytes,
      sharedPrefsBytes = prefsBytes,
      databasesBytes = dbBytes,
      cacheBytes = cacheBytes,
      otherBytes = otherBytes,
    )
  }

  fun calculateInstanceBytes(instanceId: String): Long = calculateStorageBreakdown(instanceId).totalBytes

  private fun dirBytes(dir: File): Long {
    if (!dir.exists()) return 0L
    return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
  }

  fun writeAtomicText(target: File, content: String) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, "${target.name}.tmp")
    tmp.writeText(content, Charsets.UTF_8)
    if (target.exists()) target.delete()
    if (!tmp.renameTo(target)) {
      throw IOException("Failed atomic move to ${target.absolutePath}")
    }
  }

  fun resolveChildSafe(parent: File, relativePath: String): File {
    val candidate = File(parent, relativePath)
    val parentCanon = parent.canonicalFile
    val candidateCanon = candidate.canonicalFile
    val parentPath = parentCanon.path
    val candidatePath = candidateCanon.path
    if (candidatePath != parentPath && !candidatePath.startsWith("$parentPath${File.separator}")) {
      throw SecurityException("Path traversal rejected: $relativePath")
    }
    return candidateCanon
  }

  private fun sanitizeSegment(raw: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    require(cleaned.isNotBlank() && cleaned != "." && cleaned != "..") {
      "Invalid storage segment: $raw"
    }
    return cleaned
  }
}
