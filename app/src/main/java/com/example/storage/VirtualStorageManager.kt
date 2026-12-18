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
  val slotIndex: Int = 0,
  val guestPackageName: String = "",
  val externalRootDir: File = File(rootDir, "external"),
  val externalFilesDir: File = File(externalRootDir, "files"),
  val externalCacheDir: File = File(externalRootDir, "cache"),
  val externalMediaDir: File = File(externalRootDir, "media"),
  val obbDir: File = File(externalRootDir, "obb"),
)

/**
 * DualSpace-style isolated storage manager.
 *
 * Internal app sandbox layout (`context.filesDir/virtual/`):
 * - `guests/<pkgId>/` (base + split APKs and extracted `.so`)
 * - `registry/{packages.json, instances.json}`
 * - `<slotIndex>/<guestPackageName>/{data, files, cache, code_cache, no_backup, shared_prefs, databases, config}`
 *
 * External app data layout (`/Android/data/com.jvirtu.virtual/`):
 * - `cache/`
 * - `files/`
 * - `sdcard/Android/obb/<guestPackageName>/`
 * - `virtual/<slotIndex>/<guestPackageName>/{cache, files, media}`
 */
class VirtualStorageManager(
  rootFilesDir: File,
  externalAppRootDir: File? = null,
) {
  constructor(context: Context) : this(context.filesDir, resolveExternalAppRoot(context))

  companion object {
    fun resolveExternalAppRoot(context: Context): File? {
      val extFiles = runCatching { context.getExternalFilesDir(null) }.getOrNull()
      runCatching { context.externalCacheDir?.mkdirs() }
      extFiles?.mkdirs()
      return extFiles?.parentFile
    }
  }

  private val virtualRoot = File(rootFilesDir, "virtual").apply { mkdirs() }
  private val guestsRoot = File(virtualRoot, "guests").apply { mkdirs() }
  private val legacyInstancesRoot = File(virtualRoot, "instances")
  private val registryRoot = File(virtualRoot, "registry").apply { mkdirs() }

  private val externalAppRoot: File =
    (externalAppRootDir ?: File(virtualRoot, "external_app_root")).apply {
      mkdirs()
      File(this, "cache").mkdirs()
      File(this, "files").mkdirs()
      File(this, "sdcard/Android/obb").mkdirs()
      File(this, "virtual").mkdirs()
    }
  private val externalVirtualRoot = File(externalAppRoot, "virtual").apply { mkdirs() }
  private val externalObbRoot = File(externalAppRoot, "sdcard/Android/obb").apply { mkdirs() }

  private val prefsCache = ConcurrentHashMap<String, VirtualSharedPreferences>()
  private val slotRegistry = ConcurrentHashMap<String, Pair<Int, String>>()

  fun externalAppRootDir(): File = externalAppRoot

  fun externalVirtualDir(): File = externalVirtualRoot

  fun externalObbDir(packageName: String): File =
    resolveChildSafe(externalObbRoot, sanitizeSegment(packageName)).apply { mkdirs() }

  fun registryDir(): File = registryRoot

  fun guestsDir(): File = guestsRoot

  fun registerInstanceSlot(instanceId: String, slotIndex: Int, packageName: String) {
    require(slotIndex >= 0) { "slotIndex must be >= 0" }
    val cleanPkg = sanitizeSegment(packageName)
    slotRegistry[instanceId] = slotIndex to cleanPkg

    // Migrate legacy instance folder if it exists from older builds
    val legacyDir = File(legacyInstancesRoot, sanitizeSegment(instanceId))
    val slottedDir = slottedInternalRoot(slotIndex, cleanPkg)
    if (legacyDir.exists() && legacyDir.isDirectory && !slottedDir.exists()) {
      slottedDir.parentFile?.mkdirs()
      if (!legacyDir.renameTo(slottedDir)) {
        legacyDir.copyRecursively(slottedDir, overwrite = true)
        legacyDir.deleteRecursively()
      }
    }
  }

  fun unregisterInstanceSlot(instanceId: String) {
    slotRegistry.remove(instanceId)
  }

  private fun slottedInternalRoot(slotIndex: Int, safePkg: String): File {
    val slotDir = resolveChildSafe(virtualRoot, slotIndex.toString()).apply { mkdirs() }
    return resolveChildSafe(slotDir, safePkg)
  }

  private fun slottedExternalRoot(slotIndex: Int, safePkg: String): File {
    val slotDir = resolveChildSafe(externalVirtualRoot, slotIndex.toString()).apply { mkdirs() }
    return resolveChildSafe(slotDir, safePkg)
  }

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
    val mapping = slotRegistry[instanceId]
    val slotIndex = mapping?.first ?: 0
    val guestPkg = mapping?.second ?: ""

    val root =
      if (mapping != null && guestPkg.isNotBlank()) {
        slottedInternalRoot(slotIndex, guestPkg).apply { mkdirs() }
      } else {
        legacyInstancesRoot.mkdirs()
        resolveChildSafe(legacyInstancesRoot, safeId).apply { mkdirs() }
      }

    val extRoot =
      if (mapping != null && guestPkg.isNotBlank()) {
        slottedExternalRoot(slotIndex, guestPkg).apply { mkdirs() }
      } else {
        resolveChildSafe(externalVirtualRoot, safeId).apply { mkdirs() }
      }

    val data = resolveChildSafe(root, "data").apply { mkdirs() }
    val files = resolveChildSafe(root, "files").apply { mkdirs() }
    val cache = resolveChildSafe(root, "cache").apply { mkdirs() }
    val codeCache = resolveChildSafe(root, "code_cache").apply { mkdirs() }
    val noBackup = resolveChildSafe(root, "no_backup").apply { mkdirs() }
    val sharedPrefs = resolveChildSafe(root, "shared_prefs").apply { mkdirs() }
    val databases = resolveChildSafe(root, "databases").apply { mkdirs() }
    val config = resolveChildSafe(root, "config").apply { mkdirs() }

    val extFiles = resolveChildSafe(extRoot, "files").apply { mkdirs() }
    val extCache = resolveChildSafe(extRoot, "cache").apply { mkdirs() }
    val extMedia = resolveChildSafe(extRoot, "media").apply { mkdirs() }
    val obb =
      if (guestPkg.isNotBlank()) externalObbDir(guestPkg)
      else resolveChildSafe(externalObbRoot, safeId).apply { mkdirs() }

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
      slotIndex = slotIndex,
      guestPackageName = guestPkg,
      externalRootDir = extRoot,
      externalFilesDir = extFiles,
      externalCacheDir = extCache,
      externalMediaDir = extMedia,
      obbDir = obb,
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
    listOf(paths.cacheDir, paths.codeCacheDir, paths.externalCacheDir).forEach { dir ->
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
      paths.externalFilesDir,
      paths.externalCacheDir,
      paths.externalMediaDir,
    ).forEach { dir ->
      dir.deleteRecursively()
      dir.mkdirs()
    }
  }

  fun duplicateInstanceData(sourceInstanceId: String, targetInstanceId: String) {
    val src = instancePaths(sourceInstanceId)
    val dst = instancePaths(targetInstanceId)
    val subDirs = listOf("data", "files", "shared_prefs", "databases", "no_backup", "config")
    val stagedTmp = File(virtualRoot, "dup_tmp_${sanitizeSegment(targetInstanceId)}").apply {
      deleteRecursively()
      mkdirs()
    }
    try {
      for (sub in subDirs) {
        val srcDir = resolveChildSafe(src.rootDir, sub)
        val tmpSub = resolveChildSafe(stagedTmp, sub).apply { mkdirs() }
        if (srcDir.exists()) {
          copyDirExcludingCrash(srcDir, tmpSub)
        }
      }
      for (sub in subDirs) {
        val targetSub = resolveChildSafe(dst.rootDir, sub)
        val tmpSub = resolveChildSafe(stagedTmp, sub)
        targetSub.deleteRecursively()
        if (!tmpSub.renameTo(targetSub)) {
          tmpSub.copyRecursively(targetSub, overwrite = true)
        }
      }
      // Duplicate external files/media as well while keeping fresh caches
      if (src.externalFilesDir.exists()) {
        dst.externalFilesDir.deleteRecursively()
        dst.externalFilesDir.mkdirs()
        copyDirExcludingCrash(src.externalFilesDir, dst.externalFilesDir)
      }
      if (src.externalMediaDir.exists()) {
        dst.externalMediaDir.deleteRecursively()
        dst.externalMediaDir.mkdirs()
        copyDirExcludingCrash(src.externalMediaDir, dst.externalMediaDir)
      }
      dst.cacheDir.mkdirs()
      dst.codeCacheDir.mkdirs()
      dst.externalCacheDir.mkdirs()
    } finally {
      stagedTmp.deleteRecursively()
    }
  }

  private fun copyDirExcludingCrash(srcDir: File, destDir: File) {
    srcDir.walkTopDown().forEach { entry ->
      val rel = entry.relativeTo(srcDir).path
      if (rel.isEmpty() || rel == "last_crash.json") return@forEach
      val destFile = resolveChildSafe(destDir, rel)
      if (entry.isDirectory) {
        destFile.mkdirs()
      } else {
        destFile.parentFile?.mkdirs()
        entry.copyTo(destFile, overwrite = true)
      }
    }
  }

  fun deleteInstanceStorage(instanceId: String) {
    val paths = instancePaths(instanceId)
    val prefix = paths.sharedPrefsDir.canonicalPath
    prefsCache.keys.filter { it.startsWith(prefix) }.forEach { prefsCache.remove(it) }
    paths.rootDir.deleteRecursively()
    paths.externalRootDir.deleteRecursively()
    unregisterInstanceSlot(instanceId)
  }

  fun calculateStorageBreakdown(instanceId: String): InstanceStorageBreakdown {
    val paths = instancePaths(instanceId)
    val filesBytes = dirBytes(paths.filesDir) + dirBytes(paths.externalFilesDir)
    val prefsBytes = dirBytes(paths.sharedPrefsDir)
    val dbBytes = dirBytes(paths.databasesDir)
    val cacheBytes = dirBytes(paths.cacheDir) + dirBytes(paths.codeCacheDir) + dirBytes(paths.externalCacheDir)
    val otherBytes =
      dirBytes(paths.dataDir) +
        dirBytes(paths.noBackupDir) +
        dirBytes(paths.configDir) +
        dirBytes(paths.externalMediaDir)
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

  fun sanitizeSegment(raw: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    require(cleaned.isNotBlank() && cleaned != "." && cleaned != "..") {
      "Invalid storage segment: $raw"
    }
    return cleaned
  }
}
