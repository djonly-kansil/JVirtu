package com.example.ui.viewmodel

import android.app.ActivityManager
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.backup.BackupRestoreManager
import com.example.backup.RestoreOutcome
import com.example.core.model.ApkInspectionResult
import com.example.core.model.CompatibilityReportItem
import com.example.core.model.DeviceDiagnosticsInfo
import com.example.core.model.InstanceRuntimeState
import com.example.core.model.PerformanceMode
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.JVirtuDatabase
import com.example.data.db.RuntimeLogEntity
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.data.prefs.HostSettingsRepository
import com.example.diagnostics.CompatibilityCatalog
import com.example.diagnostics.DeviceDiagnosticsProvider
import com.example.diagnostics.DiagnosticsExporter
import com.example.importer.ApkAnalyzer
import com.example.importer.ApkImporter
import com.example.importer.BatchCloneResult
import com.example.importer.ImportCommitResult
import com.example.importer.InstalledAppCandidate
import com.example.runtime.PermissionBroker
import com.example.runtime.PermissionBrokerEntry
import com.example.runtime.RuntimeSessionSnapshot
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.VirtualStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.UUID

data class HostProcessSnapshot(
  val pid: Int,
  val processName: String,
  val pssKb: Int,
)

class JVirtuViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application
  private val db = JVirtuDatabase.getInstance(app)
  private val storage = VirtualStorageManager(app)
  private val settingsRepo = HostSettingsRepository(app)
  private val analyzer = ApkAnalyzer(app)
  private val importer = ApkImporter(
    app,
    storage,
    analyzer,
    db.virtualPackageDao(),
    db.virtualInstanceDao(),
  )
  private val runtimeManager = VirtualRuntimeManager.getInstance(app)
  private val deviceProvider = DeviceDiagnosticsProvider(app)
  private val permissionBroker = PermissionBroker(app, db.permissionPolicyDao())
  private val backupManager = BackupRestoreManager(app, db, storage)
  private val diagnosticsExporter = DiagnosticsExporter(app, db, deviceProvider)

  val packages: StateFlow<List<VirtualPackageEntity>> = db.virtualPackageDao()
    .observeAllPackages()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val instances: StateFlow<List<VirtualInstanceEntity>> = db.virtualInstanceDao()
    .observeAllInstances()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val recentLogs: StateFlow<List<RuntimeLogEntity>> = db.runtimeLogDao()
    .observeRecentLogs(300)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val settings = settingsRepo.settingsFlow
    .stateIn(
      viewModelScope,
      SharingStarted.WhileSubscribed(5000),
      com.example.data.prefs.HostSettingsState(),
    )

  val activeSessions: StateFlow<List<RuntimeSessionSnapshot>> = runtimeManager.activeSnapshots

  val compatibilityItems: StateFlow<List<CompatibilityReportItem>> = combine(
    runtimeManager.activeSnapshots,
    runtimeManager.lastObservedTelemetry,
  ) { sessions, telemetry ->
    CompatibilityCatalog.buildMatrix(sessions, telemetry)
  }.stateIn(
    viewModelScope,
    SharingStarted.WhileSubscribed(5000),
    CompatibilityCatalog.buildMatrix(emptyList(), null),
  )

  private val _deviceDiagnostics = MutableStateFlow(deviceProvider.collect())
  val deviceDiagnostics: StateFlow<DeviceDiagnosticsInfo> = _deviceDiagnostics.asStateFlow()

  private val _stagedInspection = MutableStateFlow<ApkInspectionResult?>(null)
  val stagedInspection: StateFlow<ApkInspectionResult?> = _stagedInspection.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

  private val _statusBanner = MutableStateFlow<String?>(null)
  val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

  private val _selectedPackageId = MutableStateFlow<String?>(null)
  val selectedPackageId: StateFlow<String?> = _selectedPackageId.asStateFlow()

  private val _selectedInstanceId = MutableStateFlow<String?>(null)
  val selectedInstanceId: StateFlow<String?> = _selectedInstanceId.asStateFlow()

  private val _installedApps = MutableStateFlow<List<InstalledAppCandidate>>(emptyList())
  val installedApps: StateFlow<List<InstalledAppCandidate>> = _installedApps.asStateFlow()

  private val _permissionEntries = MutableStateFlow<List<PermissionBrokerEntry>>(emptyList())
  val permissionEntries: StateFlow<List<PermissionBrokerEntry>> = _permissionEntries.asStateFlow()

  private val _processSnapshots = MutableStateFlow<List<HostProcessSnapshot>>(emptyList())
  val processSnapshots: StateFlow<List<HostProcessSnapshot>> = _processSnapshots.asStateFlow()

  init {
    refreshProcessSnapshots()
    refreshPermissionEntries(null)
    scanInstalledLaunchableApps()
  }

  fun clearStatusBanner() {
    _statusBanner.value = null
  }

  fun selectPackage(virtualPackageId: String) {
    _selectedPackageId.value = virtualPackageId
  }

  fun selectInstance(instanceId: String) {
    _selectedInstanceId.value = instanceId
    refreshPermissionEntries(instanceId)
  }

  fun refreshDiagnostics() {
    _deviceDiagnostics.value = deviceProvider.collect()
    runtimeManager.refreshSnapshots()
    refreshProcessSnapshots()
    refreshPermissionEntries(_selectedInstanceId.value)
  }

  fun refreshProcessSnapshots() {
    viewModelScope.launch(Dispatchers.IO) {
      val am = app.getSystemService(ActivityManager::class.java)
      val procs = am?.runningAppProcesses.orEmpty()
        .filter { it.processName.startsWith(app.packageName) }
      val pids = procs.map { it.pid }.toIntArray()
      val mems = if (pids.isNotEmpty()) am?.getProcessMemoryInfo(pids) else null
      _processSnapshots.value = procs.mapIndexed { i, p ->
        HostProcessSnapshot(
          pid = p.pid,
          processName = p.processName,
          pssKb = mems?.getOrNull(i)?.totalPss ?: 0,
        )
      }
    }
  }

  fun stageApkUris(uris: List<Uri>) {
    if (uris.isEmpty()) return
    viewModelScope.launch {
      _isBusy.value = true
      runCatching {
        importer.stageAndInspectUris(uris)
      }.onSuccess { result ->
        _stagedInspection.value = result
        _statusBanner.value = "Inspected ${result.appLabel} (${result.packageName})"
      }.onFailure { err ->
        _statusBanner.value = "APK inspection failed: ${err.message}"
      }
      _isBusy.value = false
    }
  }

  fun stageLocalApkFiles(files: List<File>) {
    if (files.isEmpty()) return
    viewModelScope.launch {
      _isBusy.value = true
      runCatching {
        importer.stageLocalFiles(files)
      }.onSuccess { result ->
        _stagedInspection.value = result
        _statusBanner.value = "Inspected ${result.appLabel}"
      }.onFailure { err ->
        _statusBanner.value = "Inspection failed: ${err.message}"
      }
      _isBusy.value = false
    }
  }

  fun stageInstalledCandidate(candidate: InstalledAppCandidate) {
    val files = candidate.allReadableApkPaths.map(::File)
    if (files.isEmpty()) {
      _statusBanner.value = "${candidate.label} requires SAF APK selection."
      return
    }
    stageLocalApkFiles(files)
  }

  fun clearStagedInspection() {
    _stagedInspection.value?.stagedFiles?.firstOrNull()?.let { path ->
      File(path).parentFile?.deleteRecursively()
    }
    _stagedInspection.value = null
  }

  fun commitStagedImport(onImported: (String) -> Unit) {
    val inspection = _stagedInspection.value ?: return
    viewModelScope.launch {
      _isBusy.value = true
      when (val outcome = importer.commitStagedImport(inspection, createDefaultInstance = true)) {
        is ImportCommitResult.Success -> {
          _stagedInspection.value = null
          _selectedPackageId.value = outcome.packageEntity.virtualPackageId
          outcome.initialInstance?.let { _selectedInstanceId.value = it.instanceId }
          _statusBanner.value = if (outcome.isUpdate) {
            "Updated virtual package ${outcome.packageEntity.label} (data preserved)."
          } else {
            "Imported ${outcome.packageEntity.label} into JVirtu registry."
          }
          onImported(outcome.packageEntity.virtualPackageId)
        }
        is ImportCommitResult.Blocked -> {
          _statusBanner.value = outcome.reason
        }
      }
      _isBusy.value = false
    }
  }

  fun exportFixtureApk(uri: Uri) {
    viewModelScope.launch {
      _isBusy.value = true
      runCatching {
        importer.exportFixtureApkToSaf(uri)
      }.onSuccess { bytes ->
        _statusBanner.value = "Exported standalone Guest Fixture APK (${bytes / 1024} KB). Now import it via SAF."
      }.onFailure { err ->
        _statusBanner.value = "Fixture export failed: ${err.message}"
      }
      _isBusy.value = false
    }
  }

  fun scanInstalledLaunchableApps() {
    viewModelScope.launch(Dispatchers.IO) {
      _installedApps.value = importer.queryInstalledAppsForCloning()
    }
  }

  fun cloneInstalledAppBatch(
    candidate: InstalledAppCandidate,
    count: Int,
    customLabelPrefix: String?,
    accentColorHex: String?,
    preferredSlot: RuntimeProcessSlot?,
    copyFromInstanceId: String? = null,
    onDone: () -> Unit = {},
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      runCatching {
        importer.cloneInstalledAppBatch(
          candidate = candidate,
          count = count,
          customLabelPrefix = customLabelPrefix,
          accentColorHex = accentColorHex,
          preferredSlot = preferredSlot,
          copyFromInstanceId = copyFromInstanceId,
        )
      }.onSuccess { outcome ->
        when (outcome) {
          is BatchCloneResult.Success -> {
            _selectedPackageId.value = outcome.packageEntity.virtualPackageId
            outcome.createdInstances.firstOrNull()?.let {
              _selectedInstanceId.value = it.instanceId
              refreshPermissionEntries(it.instanceId)
            }
            _statusBanner.value = if (outcome.createdInstances.size == 1) {
              "Created virtual clone: ${outcome.createdInstances.first().displayName}"
            } else {
              "Created ${outcome.createdInstances.size} virtual clones of ${outcome.packageEntity.label}"
            }
            onDone()
          }
          is BatchCloneResult.Blocked -> {
            _statusBanner.value = outcome.reason
          }
        }
      }.onFailure { err ->
        _statusBanner.value = "Cloning failed: ${err.message}"
      }
      _isBusy.value = false
    }
  }

  fun batchCreateClonesForPackage(
    virtualPackageId: String,
    count: Int,
    customLabelPrefix: String?,
    accentColorHex: String?,
    preferredSlot: RuntimeProcessSlot?,
    copyFromInstanceId: String? = null,
    onDone: () -> Unit = {},
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      runCatching {
        importer.createBatchClonesForPackage(
          virtualPackageId = virtualPackageId,
          count = count,
          customLabelPrefix = customLabelPrefix,
          accentColorHex = accentColorHex,
          preferredSlot = preferredSlot,
          copyFromInstanceId = copyFromInstanceId,
        )
      }.onSuccess { created ->
        if (created.isNotEmpty()) {
          _selectedPackageId.value = virtualPackageId
          _selectedInstanceId.value = created.first().instanceId
          refreshPermissionEntries(created.first().instanceId)
          _statusBanner.value = if (created.size == 1) {
            "Created clone: ${created.first().displayName}"
          } else {
            "Created ${created.size} new virtual clones."
          }
          onDone()
        }
      }.onFailure { err ->
        _statusBanner.value = "Clone creation failed: ${err.message}"
      }
      _isBusy.value = false
    }
  }

  fun createEmptyInstance(virtualPackageId: String, customName: String? = null) {
    batchCreateClonesForPackage(
      virtualPackageId = virtualPackageId,
      count = 1,
      customLabelPrefix = customName,
      accentColorHex = null,
      preferredSlot = null,
      copyFromInstanceId = null,
    )
  }

  fun duplicateInstanceWithData(sourceInstanceId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val src = db.virtualInstanceDao().getById(sourceInstanceId) ?: return@launch
      runtimeManager.stopInstance(sourceInstanceId)

      val newId = "inst_${UUID.randomUUID().toString().take(10)}"
      storage.copyInstanceData(sourceInstanceId, newId)
      val layout = storage.getInstanceLayout(newId)
      val slot = if (src.preferredProcessSlot == RuntimeProcessSlot.GUEST_0.slotId) {
        RuntimeProcessSlot.GUEST_1.slotId
      } else {
        RuntimeProcessSlot.GUEST_0.slotId
      }
      val cloned = VirtualInstanceEntity(
        instanceId = newId,
        virtualPackageId = src.virtualPackageId,
        displayName = "${src.displayName} (Copy)",
        customIconColorHex = src.customIconColorHex,
        createdAtMillis = System.currentTimeMillis(),
        lastLaunchedAtMillis = null,
        runtimeState = InstanceRuntimeState.STOPPED.name,
        preferredProcessSlot = slot,
        dataDirPath = layout.instanceRoot.absolutePath,
        storageBytes = storage.calculateInstanceSizeBytes(newId),
        lastBackupAtMillis = null,
        lastCrashMessage = null,
      )
      db.virtualInstanceDao().upsert(cloned)
      _selectedInstanceId.value = newId
      _statusBanner.value = "Duplicated with data -> ${cloned.displayName}"
    }
  }

  fun renameInstance(instanceId: String, newName: String) {
    if (newName.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val inst = db.virtualInstanceDao().getById(instanceId) ?: return@launch
      db.virtualInstanceDao().update(inst.copy(displayName = newName.trim()))
      _statusBanner.value = "Renamed instance to ${newName.trim()}"
    }
  }

  fun updateInstanceSlot(instanceId: String, slot: RuntimeProcessSlot) {
    viewModelScope.launch(Dispatchers.IO) {
      val inst = db.virtualInstanceDao().getById(instanceId) ?: return@launch
      runtimeManager.stopInstance(instanceId)
      db.virtualInstanceDao().update(inst.copy(preferredProcessSlot = slot.slotId))
      _statusBanner.value = "Assigned ${inst.displayName} to ${slot.label}"
    }
  }

  fun updateInstanceAccent(instanceId: String, hexColor: String?) {
    viewModelScope.launch(Dispatchers.IO) {
      val inst = db.virtualInstanceDao().getById(instanceId) ?: return@launch
      db.virtualInstanceDao().update(inst.copy(customIconColorHex = hexColor))
    }
  }

  fun launchInstance(instanceId: String, activityClass: String? = null) {
    viewModelScope.launch {
      _isBusy.value = true
      val res = runtimeManager.launchInstance(app, instanceId, activityClass)
      res.onSuccess {
        _statusBanner.value = "Launched ${it.displayName} on ${it.slot.label}"
        refreshProcessSnapshots()
      }.onFailure { err ->
        _statusBanner.value = "Launch failed: ${err.message}"
      }
      _isBusy.value = false
    }
  }

  fun stopInstance(instanceId: String) {
    viewModelScope.launch {
      runtimeManager.stopInstance(instanceId)
      refreshProcessSnapshots()
      _statusBanner.value = "Stopped runtime for instance $instanceId"
    }
  }

  fun restartInstance(instanceId: String) {
    viewModelScope.launch {
      runtimeManager.stopInstance(instanceId)
      val res = runtimeManager.launchInstance(app, instanceId)
      res.onFailure { _statusBanner.value = "Restart failed: ${it.message}" }
    }
  }

  fun clearInstanceCache(instanceId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      storage.clearInstanceCache(instanceId)
      db.virtualInstanceDao().updateStorageBytes(
        instanceId,
        storage.calculateInstanceSizeBytes(instanceId),
      )
      _statusBanner.value = "Cleared cache for instance $instanceId"
    }
  }

  fun clearInstanceData(instanceId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      runtimeManager.stopInstance(instanceId)
      storage.clearInstanceData(instanceId)
      db.virtualInstanceDao().updateStorageBytes(
        instanceId,
        storage.calculateInstanceSizeBytes(instanceId),
      )
      _statusBanner.value = "Cleared all instance data for $instanceId"
    }
  }

  fun deleteInstance(instanceId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      runtimeManager.stopInstance(instanceId)
      storage.deleteInstanceDirectory(instanceId)
      db.runtimeLogDao().clearForInstance(instanceId)
      db.virtualInstanceDao().deleteById(instanceId)
      if (_selectedInstanceId.value == instanceId) _selectedInstanceId.value = null
      _statusBanner.value = "Deleted instance $instanceId"
    }
  }

  fun deleteVirtualPackage(virtualPackageId: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val childInstances = db.virtualInstanceDao().getInstancesForPackage(virtualPackageId)
      for (inst in childInstances) {
        runtimeManager.stopInstance(inst.instanceId)
        storage.deleteInstanceDirectory(inst.instanceId)
        db.runtimeLogDao().clearForInstance(inst.instanceId)
      }
      storage.deleteGuestDirectory(virtualPackageId)
      db.virtualPackageDao().deleteById(virtualPackageId)
      if (_selectedPackageId.value == virtualPackageId) _selectedPackageId.value = null
      _statusBanner.value = "Removed virtual package and its instances."
    }
  }

  fun pendingRuntimePermissions(): List<String> =
    permissionBroker.pendingRuntimePermissions()

  fun refreshPermissionEntries(instanceId: String?) {
    viewModelScope.launch(Dispatchers.IO) {
      val inst = instanceId?.let { db.virtualInstanceDao().getById(it) }
      val pkg = inst?.let { db.virtualPackageDao().getById(it.virtualPackageId) }
      val perms = pkg?.let {
        runCatching {
          val arr = JSONArray(it.requestedPermissionsJson)
          List(arr.length()) { idx -> arr.getString(idx) }
        }.getOrDefault(emptyList())
      }.orEmpty()
      _permissionEntries.value = permissionBroker.buildReport(instanceId, perms)
    }
  }

  fun setInstancePermissionPolicy(instanceId: String, permissionName: String, allowed: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
      permissionBroker.setInstancePolicy(instanceId, permissionName, allowed)
      refreshPermissionEntries(instanceId)
    }
  }

  fun trimIdleSessionsNow() {
    viewModelScope.launch {
      runtimeManager.trimIdleSessions(settings.value.performanceMode)
      refreshProcessSnapshots()
      _statusBanner.value = "Trimmed idle sessions according to ${settings.value.performanceMode.label} policy."
    }
  }

  fun setPerformanceMode(mode: PerformanceMode) {
    viewModelScope.launch { settingsRepo.setPerformanceMode(mode) }
  }

  fun setDynamicAccent(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setDynamicAccentEnabled(enabled) }
  }

  fun setVerboseLogging(enabled: Boolean) {
    viewModelScope.launch { settingsRepo.setVerboseRuntimeLogging(enabled) }
  }

  fun setMaxActiveCap(cap: Int) {
    viewModelScope.launch { settingsRepo.setMaxActiveInstancesCap(cap) }
  }

  fun backupInstance(instanceId: String, destinationUri: Uri, includeApk: Boolean) {
    viewModelScope.launch {
      _isBusy.value = true
      backupManager.createInstanceBackupZip(instanceId, destinationUri, includeApk)
        .onSuccess { m ->
          _statusBanner.value = "Backup created (${m.fileCount} files, includeApk=${m.includesApk})."
        }
        .onFailure { err ->
          _statusBanner.value = "Backup failed: ${err.message}"
        }
      _isBusy.value = false
    }
  }

  fun restoreBackup(sourceUri: Uri) {
    viewModelScope.launch {
      _isBusy.value = true
      when (val outcome = backupManager.restoreInstanceFromZip(sourceUri)) {
        is RestoreOutcome.Success -> {
          _selectedInstanceId.value = outcome.restoredInstance.instanceId
          _statusBanner.value = "Restored ${outcome.restoredInstance.displayName} (${outcome.manifest.fileCount} files verified)."
        }
        is RestoreOutcome.Failed -> {
          _statusBanner.value = outcome.reason
        }
      }
      _isBusy.value = false
    }
  }

  fun exportDiagnostics(destinationUri: Uri, includeGuestMetadata: Boolean) {
    viewModelScope.launch {
      _isBusy.value = true
      diagnosticsExporter.exportDiagnosticsZip(destinationUri, includeGuestMetadata)
        .onSuccess { count ->
          _statusBanner.value = "Diagnostics ZIP exported ($count log entries)."
        }
        .onFailure { err ->
          _statusBanner.value = "Export failed: ${err.message}"
        }
      _isBusy.value = false
    }
  }

  fun clearAllLogs() {
    viewModelScope.launch(Dispatchers.IO) {
      db.runtimeLogDao().clearAll()
      _statusBanner.value = "Cleared runtime logs."
    }
  }
}
