package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.diagnostics.DeviceProfile
import com.example.diagnostics.DeviceProfileReader
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogEntry
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.ApkInspector
import com.example.registry.ImportPreview
import com.example.registry.ImportProgress
import com.example.registry.InstalledAppCandidate
import com.example.registry.InstalledAppScanner
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.runtime.CrashRecord
import com.example.runtime.SessionSnapshot
import com.example.runtime.VirtualRuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class PocViewModel(application: Application) : AndroidViewModel(application) {
  private val hostApp = application as HostApplication
  private val storageManager = hostApp.storageManager
  private val registryRepository = hostApp.registryRepository
  private val apkInspector = ApkInspector(application, storageManager)

  val packages: StateFlow<List<VirtualPackageRecord>> =
    registryRepository.packages.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  val instances: StateFlow<List<VirtualInstanceRecord>> =
    registryRepository.instances.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  val logs: StateFlow<List<RuntimeLogEntry>> = RuntimeLogStore.entries

  val sessionSnapshots: StateFlow<List<SessionSnapshot>> = VirtualRuntimeManager.sessionSnapshots

  private val _deviceProfile = MutableStateFlow(DeviceProfileReader.read(application))
  val deviceProfile: StateFlow<DeviceProfile> = _deviceProfile.asStateFlow()

  private val _osInstalledByPackage = MutableStateFlow<Map<String, Boolean>>(emptyMap())
  val osInstalledByPackage: StateFlow<Map<String, Boolean>> = _osInstalledByPackage.asStateFlow()

  private val _statusBanner = MutableStateFlow<String?>(null)
  val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

  private val _importProgress = MutableStateFlow<ImportProgress?>(null)
  val importProgress: StateFlow<ImportProgress?> = _importProgress.asStateFlow()

  private val _pendingPreview = MutableStateFlow<ImportPreview?>(null)
  val pendingPreview: StateFlow<ImportPreview?> = _pendingPreview.asStateFlow()

  private val _installedApps = MutableStateFlow<List<InstalledAppCandidate>>(emptyList())
  val installedApps: StateFlow<List<InstalledAppCandidate>> = _installedApps.asStateFlow()

  private val _showInstalledScanner = MutableStateFlow(false)
  val showInstalledScanner: StateFlow<Boolean> = _showInstalledScanner.asStateFlow()

  init {
    refreshEnvironment()
  }

  fun refreshEnvironment() {
    _deviceProfile.value = DeviceProfileReader.read(hostApp)
    val map =
      packages.value.associate { pkg ->
        pkg.packageName to DeviceProfileReader.isPackageInstalledInOs(hostApp, pkg.packageName)
      }
    _osInstalledByPackage.value = map
  }

  fun inspectApksFromSaf(uris: List<Uri>) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Starting SAF import...", 0.1f)
      val result =
        withContext(Dispatchers.IO) {
          apkInspector.stageAndInspectUris(
            uris = uris,
            existingByPackageName = { pkgName -> registryRepository.findPackageByPackageName(pkgName) },
            onProgress = { progress -> _importProgress.value = progress },
          )
        }
      _importProgress.value = null
      result
        .onSuccess { preview ->
          _pendingPreview.value = preview
        }
        .onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            component = "ApkInspector",
            event = "APK_STAGE_FAILED",
            detail = err.message ?: "Inspection failed",
            throwable = err,
          )
          _statusBanner.value = "Inspection failed: ${err.message}"
        }
    }
  }

  fun scanInstalledLauncherApps() {
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Scanning visible installed apps...", 0.4f)
      val list = withContext(Dispatchers.IO) { InstalledAppScanner.scanLauncherApps(hostApp) }
      _importProgress.value = null
      _installedApps.value = list
      _showInstalledScanner.value = true
    }
  }

  fun dismissInstalledScanner() {
    _showInstalledScanner.value = false
  }

  fun inspectInstalledAppCandidate(candidate: InstalledAppCandidate) {
    if (!candidate.isBaseReadable) {
      _statusBanner.value = candidate.unreadableReason ?: "Use SAF Import for this app."
      return
    }
    _showInstalledScanner.value = false
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Staging installed APK...", 0.2f)
      val files =
        (listOf(candidate.sourceApkPath) + candidate.splitApkPaths)
          .filter { it.isNotBlank() }
          .map { File(it) }
      val result =
        withContext(Dispatchers.IO) {
          apkInspector.stageAndInspectLocalApks(
            sourceFiles = files,
            existingByPackageName = { pkgName -> registryRepository.findPackageByPackageName(pkgName) },
            onProgress = { progress -> _importProgress.value = progress },
          )
        }
      _importProgress.value = null
      result
        .onSuccess { preview -> _pendingPreview.value = preview }
        .onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            component = "InstalledAppScanner",
            event = "INSTALLED_APK_STAGE_FAILED",
            detail = err.message ?: "Failed to stage installed APK",
            throwable = err,
          )
          _statusBanner.value = "Cannot read installed APK (${err.message}). Use SAF Import."
        }
    }
  }

  fun confirmImportPreview() {
    val preview = _pendingPreview.value ?: return
    if (!preview.canCommit) return
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Committing virtual package...", 0.85f)
      val result =
        withContext(Dispatchers.IO) {
          // Stop any running instances of this package before updating its APK files
          instances.value
            .filter { it.virtualPackageId == preview.virtualPackageId }
            .forEach { VirtualRuntimeManager.stopInstance(it.instanceId) }
          apkInspector.commitImport(preview)
        }
      _importProgress.value = null
      _pendingPreview.value = null
      result
        .onSuccess { pkg ->
          registryRepository.upsertPackage(pkg)
          refreshEnvironment()
          _statusBanner.value =
            "Registered ${pkg.label} v${pkg.versionName} (${pkg.splitNames.size} splits)"
        }
        .onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            packageId = preview.virtualPackageId,
            component = "ApkInspector",
            event = "APK_COMMIT_FAILED",
            detail = err.message ?: "Commit failed",
            throwable = err,
          )
          _statusBanner.value = "Import commit failed: ${err.message}"
        }
    }
  }

  fun cancelImportPreview() {
    val preview = _pendingPreview.value ?: return
    _pendingPreview.value = null
    viewModelScope.launch(Dispatchers.IO) { apkInspector.discardPreview(preview) }
  }

  fun deletePackageIfUnused(virtualPackageId: String) {
    registryRepository
      .deletePackageIfUnused(virtualPackageId)
      .onSuccess {
        RuntimeLogStore.log(
          level = LogLevel.INFO,
          packageId = virtualPackageId,
          component = "VirtualRegistry",
          event = "VIRTUAL_PACKAGE_DELETED",
        )
        _statusBanner.value = "Removed unused virtual package $virtualPackageId"
      }
      .onFailure { err ->
        _statusBanner.value = err.message ?: "Package still in use by instances"
      }
  }

  fun exportBuiltInFixtureApk(destinationUri: Uri) {
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Saving Guest Fixture APK...", 0.5f)
      val res =
        withContext(Dispatchers.IO) {
          runCatching {
            hostApp.assets.open("fixtures/guest_fixture_poc.apk").use { input ->
              hostApp.contentResolver.openOutputStream(destinationUri)?.use { output ->
                input.copyTo(output)
              } ?: error("Cannot open destination SAF stream")
            }
          }
        }
      _importProgress.value = null
      res
        .onSuccess {
          RuntimeLogStore.log(
            level = LogLevel.INFO,
            component = "FixtureExporter",
            event = "FIXTURE_APK_EXPORTED_SAF",
            detail = "Saved guest_fixture_poc.apk to SAF destination",
          )
          _statusBanner.value =
            "Saved guest_fixture_poc.apk. Now tap Import APK / Splits (SAF) to import it."
        }
        .onFailure { err -> _statusBanner.value = "Export fixture failed: ${err.message}" }
    }
  }

  fun createEmptyInstance(virtualPackageId: String) {
    val inst = registryRepository.createEmptyInstance(virtualPackageId)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = virtualPackageId,
      instanceId = inst.instanceId,
      component = "VirtualRegistry",
      event = "EMPTY_INSTANCE_CREATED",
      detail = "displayName=${inst.displayName}",
    )
    _statusBanner.value = "Created ${inst.displayName} (${inst.instanceId})"
  }

  fun launchInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ) {
    VirtualRuntimeManager.launchInstance(launcherContext, pkg, instance)
      .onSuccess { session ->
        _statusBanner.value = "Launched ${instance.displayName} (${session.sessionId})"
      }
      .onFailure { err -> _statusBanner.value = "Launch failed: ${err.message}" }
  }

  fun stopInstance(instanceId: String) {
    VirtualRuntimeManager.stopInstance(instanceId)
    _statusBanner.value = "Stopped instance $instanceId"
  }

  fun restartInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ) {
    VirtualRuntimeManager.restartInstance(launcherContext, pkg, instance)
      .onSuccess { session ->
        _statusBanner.value = "Restarted ${instance.displayName} (${session.sessionId})"
      }
      .onFailure { err -> _statusBanner.value = "Restart failed: ${err.message}" }
  }

  fun readLastCrash(instanceId: String): CrashRecord? =
    VirtualRuntimeManager.readPersistedCrash(instanceId)

  fun clearInstanceData(instanceId: String) {
    VirtualRuntimeManager.stopInstance(instanceId)
    storageManager.clearInstanceData(instanceId)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      instanceId = instanceId,
      component = "VirtualStorage",
      event = "INSTANCE_DATA_CLEARED",
    )
    _statusBanner.value = "Cleared data for $instanceId"
  }

  fun deleteInstance(instanceId: String) {
    VirtualRuntimeManager.stopInstance(instanceId)
    registryRepository.deleteInstance(instanceId)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      instanceId = instanceId,
      component = "VirtualRegistry",
      event = "INSTANCE_DELETED",
    )
    _statusBanner.value = "Deleted instance $instanceId"
  }

  fun instanceStorageKb(instanceId: String): Long =
    storageManager.calculateInstanceBytes(instanceId) / 1024L

  fun exportDiagnosticsZip(uri: Uri) {
    viewModelScope.launch {
      val res =
        withContext(Dispatchers.IO) {
          runCatching {
            hostApp.contentResolver.openOutputStream(uri)?.use { out ->
              RuntimeLogStore.exportDiagnosticsZip(hostApp, out)
            } ?: error("Cannot open diagnostics output stream")
          }
        }
      res
        .onSuccess { _statusBanner.value = "Exported diagnostics ZIP" }
        .onFailure { _statusBanner.value = "Export failed: ${it.message}" }
    }
  }

  fun clearLogs() {
    RuntimeLogStore.clear()
  }

  fun dismissBanner() {
    _statusBanner.value = null
  }
}
