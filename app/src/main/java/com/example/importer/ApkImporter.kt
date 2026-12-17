package com.example.importer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import com.example.core.model.ApkInspectionResult
import com.example.core.model.InstanceRuntimeState
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.VirtualInstanceDao
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageDao
import com.example.data.db.VirtualPackageEntity
import com.example.storage.VirtualStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.UUID

sealed class ImportCommitResult {
  data class Success(
    val packageEntity: VirtualPackageEntity,
    val initialInstance: VirtualInstanceEntity?,
    val isUpdate: Boolean,
  ) : ImportCommitResult()

  data class Blocked(val reason: String) : ImportCommitResult()
}

data class InstalledAppCandidate(
  val packageName: String,
  val label: String,
  val sourceApkPath: String?,
  val canReadDirectly: Boolean,
)

class ApkImporter(
  private val context: Context,
  private val storage: VirtualStorageManager,
  private val analyzer: ApkAnalyzer,
  private val packageDao: VirtualPackageDao,
  private val instanceDao: VirtualInstanceDao,
) {

  suspend fun stageAndInspectUris(uris: List<Uri>): ApkInspectionResult = withContext(Dispatchers.IO) {
    require(uris.isNotEmpty()) { "No APK URI selected." }
    val stageDir = storage.createStagingSessionDir()
    val stagedFiles = mutableListOf<File>()
    try {
      uris.forEachIndexed { idx, uri ->
        val displayName = resolveDisplayName(uri) ?: "imported_$idx.apk"
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val dest = storage.resolveSafeChild(stageDir, "${idx}_$safeName")
        context.contentResolver.openInputStream(uri)?.use { input ->
          dest.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Unable to open SAF input stream for $uri")
        stagedFiles += dest
      }
      analyzer.inspectApkFiles(stagedFiles)
    } catch (t: Throwable) {
      stageDir.deleteRecursively()
      throw t
    }
  }

  suspend fun commitStagedImport(
    inspection: ApkInspectionResult,
    createDefaultInstance: Boolean = true,
  ): ImportCommitResult = withContext(Dispatchers.IO) {
    if (inspection.missingRequiredSplits.isNotEmpty()) {
      return@withContext ImportCommitResult.Blocked(
        "Missing required split APKs: ${inspection.missingRequiredSplits.joinToString()}",
      )
    }

    val existing = packageDao.getByPackageName(inspection.packageName)
    if (existing != null && existing.signerSha256 != inspection.primarySignerDigest) {
      return@withContext ImportCommitResult.Blocked(
        "Update blocked: signing certificate mismatch (existing=${existing.signerSha256.take(12)}, new=${inspection.primarySignerDigest.take(12)}).",
      )
    }

    val virtualPackageId = existing?.virtualPackageId
      ?: "${storage.sanitizeId(inspection.packageName)}_${UUID.randomUUID().toString().take(8)}"
    val apkDir = storage.getGuestApkDir(virtualPackageId)
    // Clear old APK files cleanly on verified update while preserving instance data
    apkDir.listFiles()?.forEach { it.deleteRecursively() }

    val committedPaths = mutableListOf<String>()
    var committedBasePath = ""
    inspection.stagedFiles.forEachIndexed { index, stagedPath ->
      val srcFile = File(stagedPath)
      val splitMeta = inspection.splits.getOrNull(index)
      val targetName = if (splitMeta?.isBase == true) "base.apk" else "split_${index}_${srcFile.name}"
      val dest = storage.resolveSafeChild(apkDir, targetName)
      srcFile.copyTo(dest, overwrite = true)
      // Read-only for Android 13/14+ DexClassLoader compatibility
      dest.setWritable(false, false)
      committedPaths += dest.absolutePath
      if (splitMeta?.isBase == true || committedBasePath.isEmpty()) {
        committedBasePath = dest.absolutePath
      }
    }

    // Cleanup staging parent dir
    inspection.stagedFiles.firstOrNull()?.let { File(it).parentFile?.deleteRecursively() }

    val iconFile = inspection.iconPngBytes?.let { bytes ->
      val targetIcon = storage.resolveSafeChild(storage.getGuestDir(virtualPackageId), "icon.png")
      storage.atomicWriteBytes(targetIcon, bytes)
      targetIcon.absolutePath
    } ?: existing?.iconPath

    val now = System.currentTimeMillis()
    val splitOnlyPaths = committedPaths.filter { it != committedBasePath }
    val compatibilitySummary = buildString {
      append("SDK ${inspection.minSdk}/${inspection.targetSdk}")
      if (inspection.detectedAbis.isNotEmpty()) {
        append(" | ABI: ${inspection.detectedAbis.joinToString()}")
      }
      if (inspection.warnings.isNotEmpty()) {
        append(" | ${inspection.warnings.size} warning(s)")
      }
    }

    val entity = VirtualPackageEntity(
      virtualPackageId = virtualPackageId,
      packageName = inspection.packageName,
      label = inspection.appLabel,
      versionName = inspection.versionName,
      versionCode = inspection.versionCode,
      minSdk = inspection.minSdk,
      targetSdk = inspection.targetSdk,
      signerSha256 = inspection.primarySignerDigest,
      baseApkPath = committedBasePath,
      baseApkSha256 = inspection.baseApkSha256,
      splitApkPathsJson = JSONArray(splitOnlyPaths).toString(),
      supportedAbisJson = JSONArray(inspection.detectedAbis).toString(),
      nativeLibsJson = JSONArray(inspection.nativeLibraries).toString(),
      applicationClassName = inspection.components.applicationClassName,
      launchableActivity = inspection.components.launchableActivity,
      activitiesJson = JSONArray(inspection.components.activities).toString(),
      servicesJson = JSONArray(inspection.components.services).toString(),
      receiversJson = JSONArray(inspection.components.receivers).toString(),
      providersJson = JSONArray(inspection.components.providers).toString(),
      requestedPermissionsJson = JSONArray(inspection.components.requestedPermissions).toString(),
      iconPath = iconFile,
      totalApkBytes = inspection.totalSizeBytes,
      importedAtMillis = existing?.importedAtMillis ?: now,
      updatedAtMillis = now,
      parseStatus = if (inspection.compatibleWithAndroid13) "VERIFIED" else "COMPATIBILITY_WARNING",
      compatibilitySummary = compatibilitySummary,
    )
    packageDao.upsert(entity)

    val existingInstances = instanceDao.getInstancesForPackage(virtualPackageId)
    val initialInstance = if (createDefaultInstance && existingInstances.isEmpty()) {
      val instanceId = "inst_${UUID.randomUUID().toString().take(10)}"
      val layout = storage.getInstanceLayout(instanceId)
      val inst = VirtualInstanceEntity(
        instanceId = instanceId,
        virtualPackageId = virtualPackageId,
        displayName = "${inspection.appLabel} #1",
        customIconColorHex = null,
        createdAtMillis = now,
        lastLaunchedAtMillis = null,
        runtimeState = InstanceRuntimeState.STOPPED.name,
        preferredProcessSlot = RuntimeProcessSlot.GUEST_0.slotId,
        dataDirPath = layout.instanceRoot.absolutePath,
        storageBytes = storage.calculateInstanceSizeBytes(instanceId),
        lastBackupAtMillis = null,
        lastCrashMessage = null,
      )
      instanceDao.upsert(inst)
      inst
    } else {
      null
    }

    ImportCommitResult.Success(entity, initialInstance, isUpdate = existing != null)
  }

  suspend fun exportFixtureApkToSaf(destinationUri: Uri): Long = withContext(Dispatchers.IO) {
    var copiedBytes = 0L
    context.assets.open(BUNDLED_FIXTURE_ASSET).use { input ->
      context.contentResolver.openOutputStream(destinationUri)?.use { output ->
        copiedBytes = input.copyTo(output)
      } ?: throw IllegalStateException("Could not open SAF destination output stream.")
    }
    copiedBytes
  }

  fun queryLaunchableInstalledApps(): List<InstalledAppCandidate> {
    val pm = context.packageManager
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = pm.queryIntentActivities(
      launcherIntent,
      PackageManager.ResolveInfoFlags.of(0L),
    )
    return resolved.mapNotNull { info ->
      val appInfo = info.activityInfo?.applicationInfo ?: return@mapNotNull null
      if (appInfo.packageName == context.packageName) return@mapNotNull null
      val srcFile = appInfo.publicSourceDir?.let { File(it) }
      InstalledAppCandidate(
        packageName = appInfo.packageName,
        label = info.loadLabel(pm).toString(),
        sourceApkPath = appInfo.publicSourceDir,
        canReadDirectly = srcFile != null && srcFile.exists() && srcFile.canRead(),
      )
    }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
  }

  private fun resolveDisplayName(uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
      }

  companion object {
    const val BUNDLED_FIXTURE_ASSET = "fixtures/jvirtu_fixture_basic.apk"
  }
}
