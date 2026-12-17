package com.example.backup

import android.content.Context
import android.net.Uri
import com.example.core.model.InstanceRuntimeState
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.JVirtuDatabase
import com.example.data.db.VirtualInstanceEntity
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.VirtualStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupArchiveManifest(
  val formatVersion: Int,
  val virtualPackageId: String,
  val packageName: String,
  val guestVersionName: String,
  val guestVersionCode: Long,
  val signerSha256: String,
  val instanceId: String,
  val instanceDisplayName: String,
  val includesApk: Boolean,
  val createdAtMillis: Long,
  val fileCount: Int,
)

sealed class RestoreOutcome {
  data class Success(
    val restoredInstance: VirtualInstanceEntity,
    val manifest: BackupArchiveManifest,
  ) : RestoreOutcome()

  data class Failed(val reason: String) : RestoreOutcome()
}

class BackupRestoreManager(
  private val context: Context,
  private val db: JVirtuDatabase,
  private val storage: VirtualStorageManager,
) {

  suspend fun createInstanceBackupZip(
    instanceId: String,
    destinationUri: Uri,
    includeApk: Boolean,
  ): Result<BackupArchiveManifest> = withContext(Dispatchers.IO) {
    runCatching {
      // Stop running runtime cleanly before reading files/SQLite databases
      VirtualRuntimeManager.getInstance(context).stopInstance(instanceId)

      val inst = db.virtualInstanceDao().getById(instanceId)
        ?: throw IllegalStateException("Instance $instanceId not found.")
      val pkg = db.virtualPackageDao().getById(inst.virtualPackageId)
        ?: throw IllegalStateException("Package ${inst.virtualPackageId} not found.")

      val layout = storage.getInstanceLayout(instanceId)
      val filesArray = JSONArray()
      val stagedToWrite = mutableListOf<Pair<String, File>>()

      layout.instanceRoot.walkTopDown()
        .filter { it.isFile }
        .forEach { file ->
          val rel = layout.instanceRoot.toURI().relativize(file.toURI()).path
          val entryPath = "instance_data/$rel"
          stagedToWrite += entryPath to file
          filesArray.put(
            JSONObject().apply {
              put("path", entryPath)
              put("size", file.length())
              put("sha256", sha256(file))
            },
          )
        }

      if (includeApk) {
        val baseFile = File(pkg.baseApkPath)
        if (baseFile.exists()) {
          val entryPath = "apk/${baseFile.name}"
          stagedToWrite += entryPath to baseFile
          filesArray.put(
            JSONObject().apply {
              put("path", entryPath)
              put("size", baseFile.length())
              put("sha256", sha256(baseFile))
            },
          )
        }
      }

      val now = System.currentTimeMillis()
      val manifestJson = JSONObject().apply {
        put("formatVersion", FORMAT_VERSION)
        put("virtualPackageId", pkg.virtualPackageId)
        put("packageName", pkg.packageName)
        put("guestVersionName", pkg.versionName)
        put("guestVersionCode", pkg.versionCode)
        put("signerSha256", pkg.signerSha256)
        put("instanceId", inst.instanceId)
        put("instanceDisplayName", inst.displayName)
        put("includesApk", includeApk)
        put("createdAtMillis", now)
        put("files", filesArray)
      }

      context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
        ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
          zos.putNextEntry(ZipEntry(MANIFEST_ENTRY))
          zos.write(manifestJson.toString(2).toByteArray(Charsets.UTF_8))
          zos.closeEntry()

          for ((zipPath, file) in stagedToWrite) {
            zos.putNextEntry(ZipEntry(zipPath))
            file.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
          }
        }
      } ?: throw IllegalStateException("Unable to open SAF output stream for backup.")

      db.virtualInstanceDao().updateLastBackup(instanceId, now)

      BackupArchiveManifest(
        formatVersion = FORMAT_VERSION,
        virtualPackageId = pkg.virtualPackageId,
        packageName = pkg.packageName,
        guestVersionName = pkg.versionName,
        guestVersionCode = pkg.versionCode,
        signerSha256 = pkg.signerSha256,
        instanceId = inst.instanceId,
        instanceDisplayName = inst.displayName,
        includesApk = includeApk,
        createdAtMillis = now,
        fileCount = stagedToWrite.size,
      )
    }
  }

  suspend fun restoreInstanceFromZip(
    sourceUri: Uri,
    createNewInstanceIfConflict: Boolean = true,
  ): RestoreOutcome = withContext(Dispatchers.IO) {
    val stageDir = storage.createStagingSessionDir()
    try {
      context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
        ZipInputStream(BufferedInputStream(rawIn)).use { zis ->
          while (true) {
            val entry = zis.nextEntry ?: break
            if (entry.isDirectory) continue
            val safeTarget = storage.resolveSafeChild(stageDir, entry.name)
            safeTarget.parentFile?.mkdirs()
            safeTarget.outputStream().use { out -> zis.copyTo(out) }
            zis.closeEntry()
          }
        }
      } ?: return@withContext RestoreOutcome.Failed("Unable to open backup archive via SAF.")

      val manifestFile = storage.resolveSafeChild(stageDir, MANIFEST_ENTRY)
      if (!manifestFile.exists()) {
        return@withContext RestoreOutcome.Failed("Invalid JVirtu backup: missing $MANIFEST_ENTRY.")
      }

      val json = JSONObject(manifestFile.readText(Charsets.UTF_8))
      val formatVersion = json.optInt("formatVersion", -1)
      if (formatVersion != FORMAT_VERSION) {
        return@withContext RestoreOutcome.Failed("Unsupported backup format version: $formatVersion.")
      }

      val packageName = json.getString("packageName")
      val signerSha = json.getString("signerSha256")
      val origInstanceId = json.getString("instanceId")
      val displayName = json.optString("instanceDisplayName", "$packageName Restored")
      val includesApk = json.optBoolean("includesApk", false)
      val filesArray = json.getJSONArray("files")

      // Validate all file sizes & SHA-256 hashes before committing
      for (i in 0 until filesArray.length()) {
        val item = filesArray.getJSONObject(i)
        val relPath = item.getString("path")
        val expectedSize = item.getLong("size")
        val expectedHash = item.getString("sha256")
        val stagedFile = storage.resolveSafeChild(stageDir, relPath)
        if (!stagedFile.exists()) {
          return@withContext RestoreOutcome.Failed("Backup integrity check failed: missing $relPath.")
        }
        if (stagedFile.length() != expectedSize || sha256(stagedFile) != expectedHash) {
          return@withContext RestoreOutcome.Failed("Backup SHA-256 checksum mismatch for $relPath.")
        }
      }

      val registeredPkg = db.virtualPackageDao().getByPackageName(packageName)
        ?: return@withContext RestoreOutcome.Failed(
          "Guest package $packageName is not imported yet. Import the matching APK before restoring.",
        )

      if (registeredPkg.signerSha256 != signerSha) {
        return@withContext RestoreOutcome.Failed(
          "Signer mismatch: backup signer ${signerSha.take(12)} does not match installed Guest ${registeredPkg.signerSha256.take(12)}.",
        )
      }

      val existingInst = db.virtualInstanceDao().getById(origInstanceId)
      if (existingInst != null) {
        VirtualRuntimeManager.getInstance(context).stopInstance(origInstanceId)
      }

      val targetInstanceId = if (existingInst != null && createNewInstanceIfConflict) {
        "inst_${UUID.randomUUID().toString().take(10)}"
      } else {
        origInstanceId
      }

      val stagedDataDir = storage.resolveSafeChild(stageDir, "instance_data")
      val targetLayout = storage.getInstanceLayout(targetInstanceId)
      val atomicBackupTemp = File(targetLayout.instanceRoot.parentFile, ".restore_swap_$targetInstanceId")
      atomicBackupTemp.deleteRecursively()
      atomicBackupTemp.mkdirs()

      if (stagedDataDir.exists()) {
        storage.copyDirectoryRecursively(stagedDataDir, atomicBackupTemp)
      }

      // Atomic swap into final instance directory
      targetLayout.instanceRoot.deleteRecursively()
      if (!atomicBackupTemp.renameTo(targetLayout.instanceRoot)) {
        storage.copyDirectoryRecursively(atomicBackupTemp, targetLayout.instanceRoot)
        atomicBackupTemp.deleteRecursively()
      }
      val finalLayout = storage.getInstanceLayout(targetInstanceId)
      val sizeBytes = storage.calculateInstanceSizeBytes(targetInstanceId)

      val finalName = if (targetInstanceId != origInstanceId) "$displayName (Restored)" else displayName
      val restoredEntity = VirtualInstanceEntity(
        instanceId = targetInstanceId,
        virtualPackageId = registeredPkg.virtualPackageId,
        displayName = finalName,
        customIconColorHex = existingInst?.customIconColorHex,
        createdAtMillis = existingInst?.createdAtMillis ?: System.currentTimeMillis(),
        lastLaunchedAtMillis = null,
        runtimeState = InstanceRuntimeState.STOPPED.name,
        preferredProcessSlot = existingInst?.preferredProcessSlot ?: RuntimeProcessSlot.GUEST_0.slotId,
        dataDirPath = finalLayout.instanceRoot.absolutePath,
        storageBytes = sizeBytes,
        lastBackupAtMillis = json.optLong("createdAtMillis", System.currentTimeMillis()),
        lastCrashMessage = null,
      )
      db.virtualInstanceDao().upsert(restoredEntity)

      val manifest = BackupArchiveManifest(
        formatVersion = formatVersion,
        virtualPackageId = registeredPkg.virtualPackageId,
        packageName = packageName,
        guestVersionName = json.optString("guestVersionName", registeredPkg.versionName),
        guestVersionCode = json.optLong("guestVersionCode", registeredPkg.versionCode),
        signerSha256 = signerSha,
        instanceId = targetInstanceId,
        instanceDisplayName = finalName,
        includesApk = includesApk,
        createdAtMillis = json.optLong("createdAtMillis", 0L),
        fileCount = filesArray.length(),
      )
      RestoreOutcome.Success(restoredEntity, manifest)
    } catch (t: Throwable) {
      RestoreOutcome.Failed("Restore aborted: ${t.message}")
    } finally {
      stageDir.deleteRecursively()
    }
  }

  private fun sha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buf = ByteArray(16 * 1024)
      while (true) {
        val read = input.read(buf)
        if (read <= 0) break
        md.update(buf, 0, read)
      }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
  }

  companion object {
    const val FORMAT_VERSION = 1
    const val MANIFEST_ENTRY = "jvirtu_backup_manifest.json"
  }
}
