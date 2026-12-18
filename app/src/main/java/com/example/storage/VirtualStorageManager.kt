package com.example.storage

import android.content.Context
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

class VirtualStorageManager(context: Context) {
  private val virtualRoot = File(context.filesDir, "virtual").apply { mkdirs() }
  private val guestsRoot = File(virtualRoot, "guests").apply { mkdirs() }
  private val instancesRoot = File(virtualRoot, "instances").apply { mkdirs() }
  private val registryRoot = File(virtualRoot, "registry").apply { mkdirs() }
  private val prefsCache = ConcurrentHashMap<String, VirtualSharedPreferences>()

  fun registryDir(): File = registryRoot

  fun guestApkDir(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, "${sanitizeSegment(virtualPackageId)}/apk").apply { mkdirs() }

  fun guestSplitsDir(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, "${sanitizeSegment(virtualPackageId)}/apk/splits").apply { mkdirs() }

  fun guestNativeDir(virtualPackageId: String): File =
    resolveChildSafe(guestsRoot, "${sanitizeSegment(virtualPackageId)}/lib").apply { mkdirs() }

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

  fun deleteInstanceStorage(instanceId: String) {
    val paths = instancePaths(instanceId)
    val prefix = paths.sharedPrefsDir.canonicalPath
    prefsCache.keys.filter { it.startsWith(prefix) }.forEach { prefsCache.remove(it) }
    paths.rootDir.deleteRecursively()
  }

  fun calculateInstanceBytes(instanceId: String): Long {
    val root = resolveChildSafe(instancesRoot, sanitizeSegment(instanceId))
    if (!root.exists()) return 0L
    return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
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
