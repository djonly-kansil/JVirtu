package com.example.storage

import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupFileManifestEntry(
  val archivePath: String,
  val sizeBytes: Long,
  val sha256: String,
)

data class BackupArchiveManifest(
  val formatVersion: Int,
  val createdAtMillis: Long,
  val virtualPackageId: String,
  val packageName: String,
  val versionCode: Long,
  val versionName: String,
  val signerDigests: List<String>,
  val instanceId: String,
  val instanceDisplayName: String,
  val includesApk: Boolean,
  val entries: List<BackupFileManifestEntry>,
)

data class RestoreSummary(
  val restoredInstanceId: String,
  val packageName: String,
  val filesRestored: Int,
  val includesApk: Boolean,
  val warnings: List<String>,
)

/**
 * Stage 13 Versioned Backup & Validated Restore Manager.
 */
class BackupRestoreManager(private val storageManager: VirtualStorageManager) {
  companion object {
    const val CURRENT_FORMAT_VERSION = 1
    private const val MANIFEST_FILE_NAME = "backup_manifest.json"
    private val ALLOWED_DATA_SUBDIRS =
      setOf("data", "files", "shared_prefs", "databases", "no_backup", "config")
  }

  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val manifestAdapter = moshi.adapter(BackupArchiveManifest::class.java).indent("  ")

  fun createInstanceBackup(
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
    includesApk: Boolean,
    outStream: OutputStream,
  ): Result<BackupArchiveManifest> = runCatching {
    val paths = storageManager.instancePaths(instance.instanceId)
    val manifestEntries = mutableListOf<BackupFileManifestEntry>()

    ZipOutputStream(outStream).use { zip ->
      for (sub in ALLOWED_DATA_SUBDIRS) {
        val dir = storageManager.resolveChildSafe(paths.rootDir, sub)
        if (!dir.exists()) continue
        dir.walkTopDown().filter { it.isFile }.forEach { file ->
          val rel = file.relativeTo(paths.rootDir).invariantSeparatorsPath
          val archivePath = "instance/$rel"
          val sha = sha256File(file)
          zip.putNextEntry(ZipEntry(archivePath))
          file.inputStream().use { it.copyTo(zip) }
          zip.closeEntry()
          manifestEntries += BackupFileManifestEntry(archivePath, file.length(), sha)
        }
      }
      listOf("ext_files" to paths.externalFilesDir, "ext_media" to paths.externalMediaDir).forEach { (prefix, dir) ->
        if (dir.exists()) {
          dir.walkTopDown().filter { it.isFile }.forEach { file ->
            val rel = file.relativeTo(dir).invariantSeparatorsPath
            val archivePath = "instance/$prefix/$rel"
            val sha = sha256File(file)
            zip.putNextEntry(ZipEntry(archivePath))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            manifestEntries += BackupFileManifestEntry(archivePath, file.length(), sha)
          }
        }
      }

      if (includesApk) {
        val baseApk = File(pkg.baseApkPath)
        if (baseApk.exists()) {
          val entryPath = "apk/base.apk"
          val sha = sha256File(baseApk)
          zip.putNextEntry(ZipEntry(entryPath))
          baseApk.inputStream().use { it.copyTo(zip) }
          zip.closeEntry()
          manifestEntries += BackupFileManifestEntry(entryPath, baseApk.length(), sha)
        }
        pkg.splitApkPaths.forEachIndexed { idx, splitPath ->
          val splitFile = File(splitPath)
          if (splitFile.exists()) {
            val safeName = splitFile.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val entryPath = "apk/splits/${idx}_$safeName"
            val sha = sha256File(splitFile)
            zip.putNextEntry(ZipEntry(entryPath))
            splitFile.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            manifestEntries += BackupFileManifestEntry(entryPath, splitFile.length(), sha)
          }
        }
      }

      val manifest =
        BackupArchiveManifest(
          formatVersion = CURRENT_FORMAT_VERSION,
          createdAtMillis = System.currentTimeMillis(),
          virtualPackageId = pkg.virtualPackageId,
          packageName = pkg.packageName,
          versionCode = pkg.versionCode,
          versionName = pkg.versionName,
          signerDigests = pkg.signerDigests,
          instanceId = instance.instanceId,
          instanceDisplayName = instance.displayName,
          includesApk = includesApk,
          entries = manifestEntries,
        )

      zip.putNextEntry(ZipEntry(MANIFEST_FILE_NAME))
      zip.write(manifestAdapter.toJson(manifest).toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      RuntimeLogStore.log(
        level = LogLevel.INFO,
        packageId = pkg.virtualPackageId,
        instanceId = instance.instanceId,
        component = "BackupRestoreManager",
        event = "BACKUP_CREATED",
        detail = "files=${manifestEntries.size} includesApk=$includesApk",
      )
      return@runCatching manifest
    }
  }

  fun restoreInstanceBackup(
    targetPkg: VirtualPackageRecord,
    targetInstance: VirtualInstanceRecord,
    inStream: InputStream,
    workCacheDir: File,
  ): Result<RestoreSummary> = runCatching {
    require(targetPkg.virtualPackageId == targetInstance.virtualPackageId) {
      "Instance does not belong to package ${targetPkg.packageName}"
    }
    val stageDir =
      File(workCacheDir, "restore_${UUID.randomUUID().toString().take(8)}").apply { mkdirs() }
    val extractedFiles = mutableMapOf<String, File>()

    try {
      ZipInputStream(inStream).use { zip ->
        var entry = zip.nextEntry
        while (entry != null) {
          if (!entry.isDirectory) {
            val cleanName = validateSafeZipEntryName(entry.name)
            val dest = storageManager.resolveChildSafe(stageDir, cleanName)
            dest.parentFile?.mkdirs()
            dest.outputStream().use { out -> zip.copyTo(out) }
            extractedFiles[cleanName] = dest
          }
          zip.closeEntry()
          entry = zip.nextEntry
        }
      }

      val manifestFile =
        extractedFiles[MANIFEST_FILE_NAME]
          ?: error("Invalid backup archive: missing $MANIFEST_FILE_NAME")
      val manifest =
        manifestAdapter.fromJson(manifestFile.readText(Charsets.UTF_8))
          ?: error("Failed to parse $MANIFEST_FILE_NAME")

      require(manifest.formatVersion == CURRENT_FORMAT_VERSION) {
        "Unsupported backup formatVersion=${manifest.formatVersion} (expected $CURRENT_FORMAT_VERSION)"
      }
      require(manifest.packageName == targetPkg.packageName) {
        "Backup belongs to '${manifest.packageName}', cannot restore into '${targetPkg.packageName}'"
      }
      require(manifest.signerDigests.sorted() == targetPkg.signerDigests.sorted()) {
        "Signer certificate mismatch between backup archive and target virtual package!"
      }

      val warnings = mutableListOf<String>()
      if (manifest.versionCode > targetPkg.versionCode) {
        warnings += "Backup came from newer versionCode (${manifest.versionCode} > ${targetPkg.versionCode})."
      }

      manifest.entries.forEach { expected ->
        val actualFile =
          extractedFiles[expected.archivePath]
            ?: error("Corrupt backup: missing file '${expected.archivePath}'")
        require(actualFile.length() == expected.sizeBytes) {
          "Size mismatch for '${expected.archivePath}': expected ${expected.sizeBytes}, got ${actualFile.length()}"
        }
        val actualSha = sha256File(actualFile)
        require(actualSha == expected.sha256) {
          "Checksum mismatch for '${expected.archivePath}' (archive tampered or corrupted)"
        }
      }

      val targetPaths = storageManager.instancePaths(targetInstance.instanceId)
      val atomicTempRoot =
        File(targetPaths.rootDir.parentFile, "${targetPaths.rootDir.name}_restore_tmp").apply {
          deleteRecursively()
          mkdirs()
        }
      try {
        var restoredCount = 0
        for (sub in ALLOWED_DATA_SUBDIRS) {
          storageManager.resolveChildSafe(atomicTempRoot, sub).mkdirs()
        }
        manifest.entries
          .filter { it.archivePath.startsWith("instance/") }
          .forEach { item ->
            val rel = item.archivePath.removePrefix("instance/")
            val topSub = rel.substringBefore('/')
            when {
              topSub in ALLOWED_DATA_SUBDIRS -> {
                val src = extractedFiles.getValue(item.archivePath)
                val stagedDest = storageManager.resolveChildSafe(atomicTempRoot, rel)
                stagedDest.parentFile?.mkdirs()
                src.copyTo(stagedDest, overwrite = true)
                restoredCount++
              }
              topSub == "ext_files" -> {
                val innerRel = rel.removePrefix("ext_files/")
                val src = extractedFiles.getValue(item.archivePath)
                val dest = storageManager.resolveChildSafe(targetPaths.externalFilesDir, innerRel)
                dest.parentFile?.mkdirs()
                src.copyTo(dest, overwrite = true)
                restoredCount++
              }
              topSub == "ext_media" -> {
                val innerRel = rel.removePrefix("ext_media/")
                val src = extractedFiles.getValue(item.archivePath)
                val dest = storageManager.resolveChildSafe(targetPaths.externalMediaDir, innerRel)
                dest.parentFile?.mkdirs()
                src.copyTo(dest, overwrite = true)
                restoredCount++
              }
              else -> throw SecurityException("Unexpected restore subdir: $topSub")
            }
          }

        for (sub in ALLOWED_DATA_SUBDIRS) {
          val liveSub = storageManager.resolveChildSafe(targetPaths.rootDir, sub)
          val stagedSub = storageManager.resolveChildSafe(atomicTempRoot, sub)
          liveSub.deleteRecursively()
          if (!stagedSub.renameTo(liveSub)) {
            stagedSub.copyRecursively(liveSub, overwrite = true)
          }
        }
        storageManager.clearInstanceCache(targetInstance.instanceId)

        RuntimeLogStore.log(
          level = LogLevel.INFO,
          packageId = targetPkg.virtualPackageId,
          instanceId = targetInstance.instanceId,
          component = "BackupRestoreManager",
          event = "BACKUP_RESTORED",
          detail = "files=$restoredCount sourceInst=${manifest.instanceId}",
        )
        return@runCatching RestoreSummary(
          restoredInstanceId = targetInstance.instanceId,
          packageName = targetPkg.packageName,
          filesRestored = restoredCount,
          includesApk = manifest.includesApk,
          warnings = warnings,
        )
      } finally {
        atomicTempRoot.deleteRecursively()
      }
    } finally {
      stageDir.deleteRecursively()
    }
  }

  private fun validateSafeZipEntryName(rawName: String): String {
    val normalized = rawName.replace('\\', '/')
    if (normalized.startsWith("/") || normalized.contains("../") || normalized == "..") {
      throw SecurityException("Rejected unsafe ZIP entry path: $rawName")
    }
    return normalized
  }

  private fun sha256File(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buf = ByteArray(8192)
      var r = input.read(buf)
      while (r > 0) {
        md.update(buf, 0, r)
        r = input.read(buf)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }
}
