package com.example.storage

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.UUID

data class InstanceDirectoryLayout(
  val instanceRoot: File,
  val dataDir: File,
  val cacheDir: File,
  val codeCacheDir: File,
  val filesDir: File,
  val noBackupFilesDir: File,
  val sharedPrefsDir: File,
  val databasesDir: File,
  val configDir: File,
)

class VirtualStorageManager(context: Context) {
  private val appContext = context.applicationContext
  val virtualRoot: File = File(appContext.filesDir, "virtual").apply { mkdirs() }
  val guestsRoot: File = File(virtualRoot, "guests").apply { mkdirs() }
  val instancesRoot: File = File(virtualRoot, "instances").apply { mkdirs() }
  val stagingRoot: File = File(virtualRoot, "staging").apply { mkdirs() }

  fun sanitizeId(raw: String): String {
    val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    require(cleaned.isNotBlank() && !cleaned.contains("..")) {
      "Unsafe identifier: $raw"
    }
    return cleaned
  }

  fun resolveSafeChild(parent: File, relativePath: String): File {
    require(!relativePath.startsWith("/") && !relativePath.contains("..")) {
      "Path traversal rejected: $relativePath"
    }
    val parentCanonical = parent.canonicalFile
    val candidate = File(parentCanonical, relativePath).canonicalFile
    val parentPrefix = parentCanonical.path.let {
      if (it.endsWith(File.separator)) it else it + File.separator
    }
    if (candidate.path != parentCanonical.path && !candidate.path.startsWith(parentPrefix)) {
      throw SecurityException("Canonical path escape detected: $relativePath")
    }
    return candidate
  }

  fun getGuestDir(virtualPackageId: String): File =
    resolveSafeChild(guestsRoot, sanitizeId(virtualPackageId)).apply { mkdirs() }

  fun getGuestApkDir(virtualPackageId: String): File =
    resolveSafeChild(getGuestDir(virtualPackageId), "apk").apply { mkdirs() }

  fun getGuestNativeDir(virtualPackageId: String, abi: String): File {
    val nativeRoot = resolveSafeChild(getGuestDir(virtualPackageId), "native").apply { mkdirs() }
    return resolveSafeChild(nativeRoot, sanitizeId(abi)).apply { mkdirs() }
  }

  fun getInstanceLayout(instanceId: String): InstanceDirectoryLayout {
    val root = resolveSafeChild(instancesRoot, sanitizeId(instanceId)).apply { mkdirs() }
    return InstanceDirectoryLayout(
      instanceRoot = root,
      dataDir = resolveSafeChild(root, "data").apply { mkdirs() },
      cacheDir = resolveSafeChild(root, "cache").apply { mkdirs() },
      codeCacheDir = resolveSafeChild(root, "code_cache").apply { mkdirs() },
      filesDir = resolveSafeChild(root, "files").apply { mkdirs() },
      noBackupFilesDir = resolveSafeChild(root, "no_backup").apply { mkdirs() },
      sharedPrefsDir = resolveSafeChild(root, "shared_prefs").apply { mkdirs() },
      databasesDir = resolveSafeChild(root, "databases").apply { mkdirs() },
      configDir = resolveSafeChild(root, "config").apply { mkdirs() },
    )
  }

  fun createStagingSessionDir(): File =
    resolveSafeChild(stagingRoot, "stage_${UUID.randomUUID()}").apply { mkdirs() }

  fun atomicWriteBytes(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, ".tmp_${target.name}_${UUID.randomUUID()}")
    try {
      tmp.writeBytes(bytes)
      if (!tmp.renameTo(target)) {
        tmp.copyTo(target, overwrite = true)
        tmp.delete()
      }
    } catch (e: IOException) {
      tmp.delete()
      throw e
    }
  }

  fun copyInstanceData(sourceInstanceId: String, targetInstanceId: String) {
    val src = getInstanceLayout(sourceInstanceId).instanceRoot
    val dst = getInstanceLayout(targetInstanceId).instanceRoot
    dst.deleteRecursively()
    dst.mkdirs()
    copyDirectoryRecursively(src, dst)
    // Ensure standard layout subdirs exist even if source had empty ones
    getInstanceLayout(targetInstanceId)
  }

  fun clearInstanceCache(instanceId: String) {
    val layout = getInstanceLayout(instanceId)
    layout.cacheDir.deleteRecursively()
    layout.cacheDir.mkdirs()
    layout.codeCacheDir.deleteRecursively()
    layout.codeCacheDir.mkdirs()
  }

  fun clearInstanceData(instanceId: String) {
    val layout = getInstanceLayout(instanceId)
    layout.instanceRoot.deleteRecursively()
    getInstanceLayout(instanceId)
  }

  fun deleteInstanceDirectory(instanceId: String) {
    resolveSafeChild(instancesRoot, sanitizeId(instanceId)).deleteRecursively()
  }

  fun deleteGuestDirectory(virtualPackageId: String) {
    resolveSafeChild(guestsRoot, sanitizeId(virtualPackageId)).deleteRecursively()
  }

  fun calculateInstanceSizeBytes(instanceId: String): Long =
    calculateDirSize(getInstanceLayout(instanceId).instanceRoot)

  fun calculateDirSize(dir: File): Long {
    if (!dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    var total = 0L
    dir.walkTopDown().forEach { f ->
      if (f.isFile) total += f.length()
    }
    return total
  }

  fun copyDirectoryRecursively(src: File, dst: File) {
    if (!src.exists()) return
    if (src.isDirectory) {
      dst.mkdirs()
      src.listFiles()?.forEach { child ->
        val safeTarget = resolveSafeChild(dst, child.name)
        if (child.isDirectory) {
          copyDirectoryRecursively(child, safeTarget)
        } else {
          child.copyTo(safeTarget, overwrite = true)
        }
      }
    } else {
      dst.parentFile?.mkdirs()
      src.copyTo(dst, overwrite = true)
    }
  }
}
