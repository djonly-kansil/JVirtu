package com.example.importer

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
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

sealed class BatchCloneResult {
  data class Success(
    val packageEntity: VirtualPackageEntity,
    val createdInstances: List<VirtualInstanceEntity>,
  ) : BatchCloneResult()

  data class Blocked(val reason: String) : BatchCloneResult()
}

data class InstalledAppCandidate(
  val packageName: String,
  val label: String,
  val versionName: String,
  val versionCode: Long,
  val sourceApkPath: String?,
  val splitApkPaths: List<String>,
  val allReadableApkPaths: List<String>,
  val totalApkBytes: Long,
  val isSystemApp: Boolean,
  val hasLauncherActivity: Boolean,
  val canCloneDirectly: Boolean,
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

  suspend fun stageLocalFiles(files: List<File>): ApkInspectionResult = withContext(Dispatchers.IO) {
    require(files.isNotEmpty()) { "No APK files provided." }
    val stageDir = storage.createStagingSessionDir()
    try {
      val copied = files.mapIndexed { idx, f ->
        val dst = storage.resolveSafeChild(stageDir, "${idx}_${f.name}")
        f.copyTo(dst, overwrite = true)
        dst
      }
      analyzer.inspectApkFiles(copied)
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
      createBatchClonesForPackage(
        virtualPackageId = virtualPackageId,
        count = 1,
        customLabelPrefix = null,
        accentColorHex = null,
        preferredSlot = RuntimeProcessSlot.GUEST_0,
        copyFromInstanceId = null,
      ).firstOrNull()
    } else {
      null
    }

    ImportCommitResult.Success(entity, initialInstance, isUpdate = existing != null)
  }

  suspend fun createBatchClonesForPackage(
    virtualPackageId: String,
    count: Int,
    customLabelPrefix: String?,
    accentColorHex: String?,
    preferredSlot: RuntimeProcessSlot?,
    copyFromInstanceId: String?,
  ): List<VirtualInstanceEntity> = withContext(Dispatchers.IO) {
    val pkg = packageDao.getById(virtualPackageId) ?: return@withContext emptyList()
    val clampedCount = count.coerceIn(1, 10)
    val existingInstances = instanceDao.getInstancesForPackage(virtualPackageId)
    val existingCount = existingInstances.size
    val existingNames = existingInstances.map { it.displayName }.toHashSet()
    val cleanPrefix = customLabelPrefix?.trim()?.takeIf { it.isNotEmpty() } ?: pkg.label
    val created = mutableListOf<VirtualInstanceEntity>()

    repeat(clampedCount) { index ->
      val instanceId = "inst_${UUID.randomUUID().toString().take(10)}"
      if (!copyFromInstanceId.isNullOrBlank()) {
        storage.copyInstanceData(copyFromInstanceId, instanceId)
      }
      val layout = storage.getInstanceLayout(instanceId)
      val slot = preferredSlot ?: if ((existingCount + index) % 2 == 0) {
        RuntimeProcessSlot.GUEST_0
      } else {
        RuntimeProcessSlot.GUEST_1
      }
      val candidateName = if (clampedCount == 1 &&
        !customLabelPrefix.isNullOrBlank() &&
        cleanPrefix !in existingNames
      ) {
        cleanPrefix
      } else {
        "$cleanPrefix #${existingCount + index + 1}"
      }
      existingNames += candidateName
      val now = System.currentTimeMillis()
      val entity = VirtualInstanceEntity(
        instanceId = instanceId,
        virtualPackageId = virtualPackageId,
        displayName = candidateName,
        customIconColorHex = accentColorHex,
        createdAtMillis = now,
        lastLaunchedAtMillis = null,
        runtimeState = InstanceRuntimeState.STOPPED.name,
        preferredProcessSlot = slot.slotId,
        dataDirPath = layout.instanceRoot.absolutePath,
        storageBytes = storage.calculateInstanceSizeBytes(instanceId),
        lastBackupAtMillis = null,
        lastCrashMessage = null,
      )
      instanceDao.upsert(entity)
      created += entity
    }
    created
  }

  suspend fun cloneInstalledAppBatch(
    candidate: InstalledAppCandidate,
    count: Int,
    customLabelPrefix: String?,
    accentColorHex: String?,
    preferredSlot: RuntimeProcessSlot?,
    copyFromInstanceId: String?,
  ): BatchCloneResult = withContext(Dispatchers.IO) {
    val existingPkg = packageDao.getByPackageName(candidate.packageName)
    val targetPkg = if (existingPkg != null) {
      existingPkg
    } else {
      if (!candidate.canCloneDirectly || candidate.allReadableApkPaths.isEmpty()) {
        return@withContext BatchCloneResult.Blocked(
          "${candidate.label} has OEM-protected or unreadable split APKs. Use 'Import APK (SAF)' to select its APK bundle manually.",
        )
      }
      val apkFiles = candidate.allReadableApkPaths.map(::File)
      val inspection = stageLocalFiles(apkFiles)
      when (val commit = commitStagedImport(inspection, createDefaultInstance = false)) {
        is ImportCommitResult.Success -> commit.packageEntity
        is ImportCommitResult.Blocked -> return@withContext BatchCloneResult.Blocked(commit.reason)
      }
    }

    val clones = createBatchClonesForPackage(
      virtualPackageId = targetPkg.virtualPackageId,
      count = count,
      customLabelPrefix = customLabelPrefix,
      accentColorHex = accentColorHex,
      preferredSlot = preferredSlot,
      copyFromInstanceId = copyFromInstanceId,
    )
    BatchCloneResult.Success(targetPkg, clones)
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

  fun queryInstalledAppsForCloning(): List<InstalledAppCandidate> {
    val pm = context.packageManager
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val launchablePackages = pm.queryIntentActivities(
      launcherIntent,
      PackageManager.ResolveInfoFlags.of(0L),
    ).mapNotNull { it.activityInfo?.packageName }.toHashSet()

    val installedApps = pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
    return installedApps.mapNotNull { appInfo ->
      if (appInfo.packageName == context.packageName) return@mapNotNull null
      val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
      val hasLauncher = appInfo.packageName in launchablePackages
      // Skip headless background system overlays/resource packs without launcher icons
      if (isSystem && !hasLauncher) return@mapNotNull null

      val baseFile = appInfo.publicSourceDir?.let(::File)
      val splitFiles = appInfo.splitPublicSourceDirs?.map(::File).orEmpty()
      val allFiles = listOfNotNull(baseFile) + splitFiles
      val readable = baseFile != null &&
        baseFile.exists() &&
        baseFile.canRead() &&
        splitFiles.all { it.exists() && it.canRead() }
      val totalBytes = if (readable) allFiles.sumOf { it.length() } else 0L

      val pkgInfo = runCatching {
        pm.getPackageInfo(appInfo.packageName, PackageManager.PackageInfoFlags.of(0L))
      }.getOrNull()
      val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: appInfo.packageName

      InstalledAppCandidate(
        packageName = appInfo.packageName,
        label = label,
        versionName = pkgInfo?.versionName ?: "1.0",
        versionCode = pkgInfo?.longVersionCode ?: 0L,
        sourceApkPath = appInfo.publicSourceDir,
        splitApkPaths = splitFiles.map { it.absolutePath },
        allReadableApkPaths = if (readable) allFiles.map { it.absolutePath } else emptyList(),
        totalApkBytes = totalBytes,
        isSystemApp = isSystem,
        hasLauncherActivity = hasLauncher,
        canCloneDirectly = readable,
        )
    }.distinctBy { it.packageName }.sortedWith(
      compareBy<InstalledAppCandidate> { it.isSystemApp }
        .thenBy { !it.canCloneDirectly }
        .thenBy { it.label.lowercase() },
    )
  }

  fun queryLaunchableInstalledApps(): List<InstalledAppCandidate> = queryInstalledAppsForCloning()

  private fun resolveDisplayName(uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
      }

  companion object {
    const val BUNDLED_FIXTURE_ASSET = "fixtures/jvirtu_fixture_basic.apk"
  }
}
