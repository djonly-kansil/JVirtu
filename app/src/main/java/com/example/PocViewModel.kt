package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.compat.CompatibilityMatrixRow
import com.example.compat.GmsEnvironmentStatus
import com.example.compat.GmsProbeResult
import com.example.compat.HardwareFeatureProbe
import com.example.compat.NetworkProbeResult
import com.example.compat.PermissionAuditRow
import com.example.compat.PlatformProbes
import com.example.compat.VirtualNotificationBroker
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
import com.example.registry.InstanceStorageBreakdown
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.runtime.CrashRecord
import com.example.runtime.PerformanceMode
import com.example.runtime.RuntimeResourceTelemetry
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
  private val permissionBroker = hostApp.permissionBroker
  private val gmsEngine = hostApp.gmsEngine
  private val performanceManager = hostApp.performanceManager
  private val backupRestoreManager = hostApp.backupRestoreManager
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

  private val _performanceMode = MutableStateFlow(performanceManager.currentMode)
  val performanceMode: StateFlow<PerformanceMode> = _performanceMode.asStateFlow()

  private val _telemetry =
    MutableStateFlow(performanceManager.readTelemetry(application, VirtualRuntimeManager.activeSessionCount()))
  val telemetry: StateFlow<RuntimeResourceTelemetry> = _telemetry.asStateFlow()

  private val _networkProbe = MutableStateFlow(PlatformProbes.probeNetwork(application))
  val networkProbe: StateFlow<NetworkProbeResult> = _networkProbe.asStateFlow()

  private val _hardwareProbes = MutableStateFlow(PlatformProbes.probeHardwareCapabilities(application))
  val hardwareProbes: StateFlow<List<HardwareFeatureProbe>> = _hardwareProbes.asStateFlow()

  private val _gmsProbe = MutableStateFlow(PlatformProbes.probeGms(application))
  val gmsProbe: StateFlow<GmsProbeResult> = _gmsProbe.asStateFlow()

  private val _gmsEnvironmentStatus = MutableStateFlow(gmsEngine.status())
  val gmsEnvironmentStatus: StateFlow<GmsEnvironmentStatus> = _gmsEnvironmentStatus.asStateFlow()

  private val _ignoringBatteryOpt =
    MutableStateFlow(PlatformProbes.isIgnoringBatteryOptimizations(application))
  val ignoringBatteryOpt: StateFlow<Boolean> = _ignoringBatteryOpt.asStateFlow()

  val compatibilityMatrix: List<CompatibilityMatrixRow> = PlatformProbes.buildCompatibilityMatrix()

  private val _selectedInstanceForPolicy = MutableStateFlow<String?>(null)
  val selectedInstanceForPolicy: StateFlow<String?> = _selectedInstanceForPolicy.asStateFlow()

  private val _permissionAudit = MutableStateFlow<List<PermissionAuditRow>>(emptyList())
  val permissionAudit: StateFlow<List<PermissionAuditRow>> = _permissionAudit.asStateFlow()

  private val _hasPostNotificationPerm =
    MutableStateFlow(VirtualNotificationBroker.hasNotificationPermission(application))
  val hasPostNotificationPerm: StateFlow<Boolean> = _hasPostNotificationPerm.asStateFlow()

  init {
    refreshEnvironment()
  }

  fun refreshEnvironment() {
    _deviceProfile.value = DeviceProfileReader.read(hostApp)
    _osInstalledByPackage.value =
      packages.value.associate { pkg ->
        pkg.packageName to DeviceProfileReader.isPackageInstalledInOs(hostApp, pkg.packageName)
      }
    _telemetry.value =
      performanceManager.readTelemetry(hostApp, VirtualRuntimeManager.activeSessionCount())
    _networkProbe.value = PlatformProbes.probeNetwork(hostApp)
    _hardwareProbes.value = PlatformProbes.probeHardwareCapabilities(hostApp)
    _gmsProbe.value = PlatformProbes.probeGms(hostApp)
    _gmsEnvironmentStatus.value = gmsEngine.status()
    _ignoringBatteryOpt.value = PlatformProbes.isIgnoringBatteryOptimizations(hostApp)
    _hasPostNotificationPerm.value = VirtualNotificationBroker.hasNotificationPermission(hostApp)
    if (_selectedInstanceForPolicy.value == null) {
      _selectedInstanceForPolicy.value = instances.value.firstOrNull()?.instanceId
    }
    refreshPermissionAudit()
  }

  fun setVirtualGmsEnabled(enabled: Boolean) {
    _gmsEnvironmentStatus.value = gmsEngine.setEnabled(enabled)
    _statusBanner.value =
      if (enabled) "Virtual GMS/GSF container isolation enabled"
      else "Virtual GMS/GSF isolation disabled (direct Host OS fallback)"
  }

  fun setVirtualGmsPerSlotIsolation(enabled: Boolean) {
    _gmsEnvironmentStatus.value = gmsEngine.setPerSlotDataIsolation(enabled)
    _statusBanner.value =
      if (enabled) "Per-slot CE/DE GMS & GSF directories enabled"
      else "Per-slot GMS/GSF directory redirection disabled"
  }

  fun provisionVirtualGmsAndGsf() {
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Provisioning Virtual GMS & GSF slots...", 0.6f)
      val status = withContext(Dispatchers.IO) { gmsEngine.provisionAllSlotsAndSystem() }
      _importProgress.value = null
      _gmsEnvironmentStatus.value = status
      _gmsProbe.value = PlatformProbes.probeGms(hostApp)
      _statusBanner.value =
        "GMS (${status.gms.sourceMode}) & GSF (${status.gsf.sourceMode}) synced across ${status.provisionedSlots.size} slot(s)"
    }
  }

  fun selectPolicyInstance(instanceId: String?) {
    _selectedInstanceForPolicy.value = instanceId
    refreshPermissionAudit()
  }

  fun refreshPermissionAudit() {
    val selectedId = _selectedInstanceForPolicy.value
    val selectedInst = instances.value.firstOrNull { it.instanceId == selectedId }
    val guestPerms =
      selectedInst
        ?.let { registryRepository.findPackage(it.virtualPackageId)?.requestedPermissions }
        ?: packages.value.flatMap { it.requestedPermissions }
    _permissionAudit.value = permissionBroker.auditPermissions(hostApp, selectedId, guestPerms)
  }

  fun toggleInstancePermissionPolicy(instanceId: String, permission: String, allowed: Boolean) {
    permissionBroker.setInstancePermissionPolicy(instanceId, permission, allowed)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      instanceId = instanceId,
      component = "PermissionBroker",
      event = "POLICY_UPDATED",
      detail = "$permission allowed=$allowed",
    )
    refreshPermissionAudit()
  }

  fun setPerformanceMode(mode: PerformanceMode) {
    performanceManager.setPerformanceMode(mode)
    _performanceMode.value = mode
    _statusBanner.value = "Performance mode set to ${mode.title}"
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
        .onSuccess { preview -> _pendingPreview.value = preview }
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
          _statusBanner.value = "Cannot read installed APK (${err.message}). Use SAF Import."
        }
    }
  }

  fun setMixedSignersConfirmed(confirmed: Boolean) {
    val current = _pendingPreview.value ?: return
    _pendingPreview.value = current.copy(mixedSignersConfirmed = confirmed)
  }

  fun saveInspectionReportToLogs(preview: ImportPreview) {
    RuntimeLogStore.log(
      level =
        when (preview.diagnosticReport.overallStatus) {
          com.example.registry.DiagnosticStatus.REJECTED -> LogLevel.ERROR
          com.example.registry.DiagnosticStatus.MIXED_SIGNERS -> LogLevel.WARN
          com.example.registry.DiagnosticStatus.VERIFIED -> LogLevel.INFO
        },
      packageId = preview.virtualPackageId,
      component = "DiagnosticReport",
      event = "INSPECTION_REPORT_SAVED",
      detail = "\n" + preview.diagnosticReport.summaryText,
    )
    _statusBanner.value = "Saved APK inspection report to Backup & Logs"
  }

  fun confirmImportPreview() {
    val preview = _pendingPreview.value ?: return
    if (!preview.canCommit) return
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Committing virtual package...", 0.85f)
      if (preview.isMixedSigners && preview.mixedSignersConfirmed) {
        RuntimeLogStore.log(
          level = LogLevel.WARN,
          packageId = preview.virtualPackageId,
          component = "SignerPolicy",
          event = "MIXED_SIGNERS_USER_CONFIRMED",
          detail =
            "pkg=${preview.packageName} baseSigner=${preview.signerDigests.firstOrNull()?.take(16)} " +
              "splits=${preview.splits.joinToString { "${it.splitName}:${it.signerSha256s.firstOrNull()?.take(12)}" }}",
        )
      }
      val result =
        withContext(Dispatchers.IO) {
          instances.value
            .filter { it.virtualPackageId == preview.virtualPackageId }
            .forEach { VirtualRuntimeManager.stopInstance(it.instanceId) }
          apkInspector.commitImport(preview) { pkg ->
            registryRepository.upsertPackage(pkg)
          }
        }
      _importProgress.value = null
      _pendingPreview.value = null
      result
        .onSuccess { pkg ->
          withContext(Dispatchers.IO) { gmsEngine.syncFromRegistry() }
          refreshEnvironment()
          _statusBanner.value =
            "Registered ${pkg.label} v${pkg.versionName} (${pkg.splitNames.size} splits)" +
              if (pkg.mixedSigners) " [MIXED SIGNERS]" else ""
        }
        .onFailure { err -> _statusBanner.value = "Import commit failed: ${err.message}" }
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
        _statusBanner.value = "Removed unused virtual package"
        refreshEnvironment()
      }
      .onFailure { err -> _statusBanner.value = err.message ?: "Package still in use" }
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
        .onSuccess { _statusBanner.value = "Saved guest_fixture_poc.apk. Now tap Import APK (SAF)." }
        .onFailure { err -> _statusBanner.value = "Export fixture failed: ${err.message}" }
    }
  }

  fun createEmptyInstance(virtualPackageId: String) {
    val inst = registryRepository.createEmptyInstance(virtualPackageId)
    gmsEngine.syncFromRegistry()
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = virtualPackageId,
      instanceId = inst.instanceId,
      component = "VirtualRegistry",
      event = "EMPTY_INSTANCE_CREATED",
      detail = "displayName=${inst.displayName} slot=virtual/${inst.slotIndex}/${inst.packageName}",
    )
    refreshEnvironment()
    _statusBanner.value = "Created ${inst.displayName} at virtual/${inst.slotIndex}/${inst.packageName}"
  }

  fun duplicateInstanceWithData(source: VirtualInstanceRecord) {
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Copying instance data...", 0.5f)
      val res =
        withContext(Dispatchers.IO) {
          VirtualRuntimeManager.stopInstance(source.instanceId)
          registryRepository.duplicateWithData(source.instanceId).also {
            if (it.isSuccess) gmsEngine.syncFromRegistry()
          }
        }
      _importProgress.value = null
      res
        .onSuccess { copy ->
          RuntimeLogStore.log(
            level = LogLevel.INFO,
            packageId = copy.virtualPackageId,
            instanceId = copy.instanceId,
            component = "VirtualRegistry",
            event = "INSTANCE_DUPLICATED_WITH_DATA",
            detail = "source=${source.instanceId} slot=virtual/${copy.slotIndex}/${copy.packageName}",
          )
          refreshEnvironment()
          _statusBanner.value =
            "Duplicated -> ${copy.displayName} (virtual/${copy.slotIndex}/${copy.packageName})"
        }
        .onFailure { err -> _statusBanner.value = "Duplicate failed: ${err.message}" }
    }
  }

  fun renameInstance(instanceId: String, newName: String) {
    registryRepository.renameInstance(instanceId, newName)
    _statusBanner.value = "Renamed instance"
  }

  fun updateBadgeColor(instanceId: String, colorIndex: Int) {
    registryRepository.updateInstanceBadgeColor(instanceId, colorIndex)
  }

  fun launchInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ) {
    VirtualRuntimeManager.launchInstance(launcherContext, pkg, instance)
      .onSuccess { session ->
        refreshEnvironment()
        _statusBanner.value = "Launched ${instance.displayName} (${session.sessionId})"
      }
      .onFailure { err ->
        refreshEnvironment()
        _statusBanner.value = "Launch failed: ${err.message}"
      }
  }

  fun stopInstance(instanceId: String) {
    VirtualRuntimeManager.stopInstance(instanceId)
    refreshEnvironment()
    _statusBanner.value = "Stopped instance $instanceId"
  }

  fun restartInstance(
    launcherContext: Context,
    pkg: VirtualPackageRecord,
    instance: VirtualInstanceRecord,
  ) {
    VirtualRuntimeManager.restartInstance(launcherContext, pkg, instance)
      .onSuccess { session ->
        refreshEnvironment()
        _statusBanner.value = "Restarted ${instance.displayName} (${session.sessionId})"
      }
      .onFailure { err ->
        refreshEnvironment()
        _statusBanner.value = "Restart failed: ${err.message}"
      }
  }

  fun readLastCrash(instanceId: String): CrashRecord? =
    VirtualRuntimeManager.readPersistedCrash(instanceId)

  fun instanceStorageBreakdown(instanceId: String): InstanceStorageBreakdown =
    storageManager.calculateStorageBreakdown(instanceId)

  fun clearInstanceCache(instanceId: String) {
    storageManager.clearInstanceCache(instanceId)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      instanceId = instanceId,
      component = "VirtualStorage",
      event = "INSTANCE_CACHE_CLEARED",
    )
    refreshEnvironment()
    _statusBanner.value = "Cleared cache for $instanceId"
  }

  fun clearInstanceData(instanceId: String) {
    VirtualRuntimeManager.stopInstance(instanceId)
    storageManager.clearInstanceData(instanceId)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      instanceId = instanceId,
      component = "VirtualStorage",
      event = "INSTANCE_DATA_CLEARED",
    )
    refreshEnvironment()
    _statusBanner.value = "Cleared persistent data for $instanceId"
  }

  fun deleteInstance(instanceId: String) {
    VirtualRuntimeManager.stopInstance(instanceId)
    VirtualNotificationBroker.cancelInstanceNotifications(hostApp, instanceId)
    registryRepository.deleteInstance(instanceId)
    if (_selectedInstanceForPolicy.value == instanceId) {
      _selectedInstanceForPolicy.value = instances.value.firstOrNull { it.instanceId != instanceId }?.instanceId
    }
    refreshEnvironment()
    _statusBanner.value = "Deleted instance $instanceId"
  }

  fun backupInstance(
    instance: VirtualInstanceRecord,
    includesApk: Boolean,
    destinationUri: Uri,
  ) {
    val pkg = registryRepository.findPackage(instance.virtualPackageId) ?: return
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Creating verified backup ZIP...", 0.4f)
      val res =
        withContext(Dispatchers.IO) {
          VirtualRuntimeManager.stopInstance(instance.instanceId)
          runCatching {
            hostApp.contentResolver.openOutputStream(destinationUri)?.use { out ->
              backupRestoreManager.createInstanceBackup(pkg, instance, includesApk, out).getOrThrow()
            } ?: error("Cannot open destination backup stream")
          }
        }
      _importProgress.value = null
      res
        .onSuccess { manifest ->
          _statusBanner.value =
            "Backup created: ${manifest.entries.size} files (APK included=${manifest.includesApk})"
        }
        .onFailure { err -> _statusBanner.value = "Backup failed: ${err.message}" }
    }
  }

  fun restoreInstance(
    targetInstance: VirtualInstanceRecord,
    sourceUri: Uri,
  ) {
    val pkg = registryRepository.findPackage(targetInstance.virtualPackageId) ?: return
    viewModelScope.launch {
      _importProgress.value = ImportProgress("Verifying & restoring backup ZIP...", 0.5f)
      val res =
        withContext(Dispatchers.IO) {
          VirtualRuntimeManager.stopInstance(targetInstance.instanceId)
          runCatching {
            hostApp.contentResolver.openInputStream(sourceUri)?.use { input ->
              backupRestoreManager
                .restoreInstanceBackup(pkg, targetInstance, input, hostApp.cacheDir)
                .getOrThrow()
            } ?: error("Cannot open backup ZIP stream")
          }
        }
      _importProgress.value = null
      refreshEnvironment()
      res
        .onSuccess { summary ->
          val warnSuffix = if (summary.warnings.isNotEmpty()) " (${summary.warnings.first()})" else ""
          _statusBanner.value =
            "Restored ${summary.filesRestored} file(s) into ${targetInstance.displayName}$warnSuffix"
        }
        .onFailure { err -> _statusBanner.value = "Restore rejected: ${err.message}" }
    }
  }

  fun sendTestInstanceNotification(instance: VirtualInstanceRecord) {
    VirtualNotificationBroker.postInstanceNotification(
      context = hostApp,
      packageId = instance.virtualPackageId,
      instanceId = instance.instanceId,
      instanceName = instance.displayName,
      title = "Host-Mediated Alert",
      body = "Channel=${VirtualNotificationBroker.channelIdForInstance(instance.instanceId)}",
    )
      .onSuccess { notifId ->
        refreshEnvironment()
        _statusBanner.value = "Posted Host-mediated notification #$notifId for ${instance.displayName}"
      }
      .onFailure { err ->
        refreshEnvironment()
        _statusBanner.value = err.message ?: "Notification blocked"
      }
  }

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
        .onSuccess { _statusBanner.value = "Exported diagnostics ZIP (excludes Guest private data)" }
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
