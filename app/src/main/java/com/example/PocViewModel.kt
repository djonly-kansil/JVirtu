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

  private val _isBusy = MutableStateFlow(false)
  val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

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

  fun importApkViaSaf(uri: Uri) {
    viewModelScope.launch {
      _isBusy.value = true
      val result = withContext(Dispatchers.IO) { apkInspector.inspectAndImportFromUri(uri) }
      result
        .onSuccess { pkg ->
          registryRepository.upsertPackage(pkg)
          refreshEnvironment()
          _statusBanner.value = "Imported ${pkg.label} (${pkg.packageName} v${pkg.versionName})"
        }
        .onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            component = "ApkInspector",
            event = "APK_IMPORT_FAILED",
            detail = err.message ?: "Import failed",
            throwable = err,
          )
          _statusBanner.value = "Import failed: ${err.message}"
        }
      _isBusy.value = false
    }
  }

  fun exportBuiltInFixtureApk(destinationUri: Uri) {
    viewModelScope.launch {
      _isBusy.value = true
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
      res
        .onSuccess {
          RuntimeLogStore.log(
            level = LogLevel.INFO,
            component = "FixtureExporter",
            event = "FIXTURE_APK_EXPORTED_SAF",
            detail = "Saved guest_fixture_poc.apk to SAF destination",
          )
          _statusBanner.value = "Saved guest_fixture_poc.apk. Now tap Import APK (SAF) to import it."
        }
        .onFailure { err ->
          _statusBanner.value = "Export fixture failed: ${err.message}"
        }
      _isBusy.value = false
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
      .onFailure { err ->
        _statusBanner.value = "Launch failed: ${err.message}"
      }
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
      .onFailure { err ->
        _statusBanner.value = "Restart failed: ${err.message}"
      }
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
