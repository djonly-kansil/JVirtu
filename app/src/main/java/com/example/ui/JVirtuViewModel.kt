package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.container.ContainerProcessManager
import com.example.container.ProcessStatusSnapshot
import com.example.data.CloneRepository
import com.example.data.ClonedAppEntity
import com.example.data.DiagnosticReportEntity
import com.example.data.JVirtuDatabase
import com.example.engine.ApkBundleAnalyzer
import com.example.engine.ArchitectureAuditEngine
import com.example.engine.CloneShortcutHelper
import com.example.engine.ComponentFeasibilityEntry
import com.example.engine.DeviceEnvironmentSnapshot
import com.example.engine.FrameworkAuditEntry
import com.example.engine.InstalledAppInfo
import com.example.engine.InstalledAppsHelper
import com.example.engine.SpaceNotificationManager
import com.example.engine.VirtualFsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class JVirtuUiState(
    val isLoading: Boolean = true,
    val clones: List<ClonedAppEntity> = emptyList(),
    val diagnosticReports: List<DiagnosticReportEntity> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = true,
    val isImportingApk: Boolean = false,
    val isRunningDiagnostics: Boolean = false,
    val runningProcesses: List<ProcessStatusSnapshot> = emptyList(),
    val deviceSnapshot: DeviceEnvironmentSnapshot? = null,
    val frameworkAudit: List<FrameworkAuditEntry> = emptyList(),
    val componentAudit: List<ComponentFeasibilityEntry> = emptyList(),
    val virtualRootDisplayPath: String = "/Android/data/com.jvirtu.virtual",
    val totalVirtualBytes: Long = 0L,
    val snackbarMessage: String? = null
)

class JVirtuViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val database = JVirtuDatabase.getInstance(context)
    private val repository = CloneRepository(context, database.cloneDao())

    private val installedAppsState = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val isLoadingAppsState = MutableStateFlow(true)
    private val isImportingApkState = MutableStateFlow(false)
    private val isRunningDiagnosticsState = MutableStateFlow(false)
    private val runningProcessesState = MutableStateFlow<List<ProcessStatusSnapshot>>(emptyList())
    private val totalBytesState = MutableStateFlow(0L)
    private val rootPathState = MutableStateFlow("/Android/data/com.jvirtu.virtual")
    private val snackbarState = MutableStateFlow<String?>(null)
    private val isInitializedState = MutableStateFlow(false)
    private val pendingInspectCloneState = MutableStateFlow<ClonedAppEntity?>(null)

    private val deviceSnapshot = ArchitectureAuditEngine.inspectDeviceEnvironment(context)
    private val frameworkAudit = ArchitectureAuditEngine.evaluateFrameworks()
    private val componentAudit = ArchitectureAuditEngine.evaluateComponents()

    val pendingInspectClone: StateFlow<ClonedAppEntity?> = pendingInspectCloneState

    private data class LocalBundle(
        val apps: List<InstalledAppInfo>,
        val loadingApps: Boolean,
        val importingApk: Boolean,
        val runningDiagnostics: Boolean,
        val processes: List<ProcessStatusSnapshot>,
        val totalBytes: Long,
        val rootPath: String,
        val snackbar: String?,
        val initialized: Boolean
    )

    private val localFlow = combine(
        installedAppsState,
        isLoadingAppsState,
        isImportingApkState,
        isRunningDiagnosticsState,
        runningProcessesState,
        totalBytesState,
        rootPathState,
        snackbarState,
        isInitializedState
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        LocalBundle(
            apps = values[0] as List<InstalledAppInfo>,
            loadingApps = values[1] as Boolean,
            importingApk = values[2] as Boolean,
            runningDiagnostics = values[3] as Boolean,
            processes = values[4] as List<ProcessStatusSnapshot>,
            totalBytes = values[5] as Long,
            rootPath = values[6] as String,
            snackbar = values[7] as String?,
            initialized = values[8] as Boolean
        )
    }

    val uiState: StateFlow<JVirtuUiState> = combine(
        repository.allClones,
        repository.allDiagnosticReports,
        localFlow
    ) { clones, reports, local ->
        JVirtuUiState(
            isLoading = !local.initialized,
            clones = clones,
            diagnosticReports = reports,
            installedApps = local.apps,
            isLoadingApps = local.loadingApps,
            isImportingApk = local.importingApk,
            isRunningDiagnostics = local.runningDiagnostics,
            runningProcesses = local.processes,
            deviceSnapshot = deviceSnapshot,
            frameworkAudit = frameworkAudit,
            componentAudit = componentAudit,
            virtualRootDisplayPath = local.rootPath,
            totalVirtualBytes = local.totalBytes,
            snackbarMessage = local.snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = JVirtuUiState(
            deviceSnapshot = deviceSnapshot,
            frameworkAudit = frameworkAudit,
            componentAudit = componentAudit
        )
    )

    init {
        viewModelScope.launch {
            val root = withContext(Dispatchers.IO) {
                VirtualFsManager.ensureExternalDataDirsInitialized(context)
            }
            val abs = root.absolutePath
            val idx = abs.indexOf("/Android/data/")
            rootPathState.value = if (idx >= 0) abs.substring(idx) else abs
            refreshVirtualSize()
            refreshProcessSnapshots()
            isInitializedState.value = true
        }
        refreshInstalledApps()
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            isLoadingAppsState.value = true
            installedAppsState.value = InstalledAppsHelper.loadLaunchableApps(context)
            isLoadingAppsState.value = false
        }
    }

    fun refreshProcessSnapshots() {
        runningProcessesState.value = ContainerProcessManager.queryRunningSlotProcesses(context)
    }

    private suspend fun refreshVirtualSize() {
        val total = withContext(Dispatchers.IO) {
            VirtualFsManager.calculateTotalVirtualBytes(context)
        }
        totalBytesState.value = total
    }

    fun cloneInstalledApp(app: InstalledAppInfo) {
        viewModelScope.launch {
            val created = repository.createInstalledAppClone(
                packageName = app.packageName,
                baseLabel = app.label,
                versionName = app.versionName
            )
            refreshVirtualSize()
            snackbarState.value = context.getString(
                R.string.picker_import_success,
                created.displayName,
                created.virtualSlot,
                created.assignedProcSlot
            )
        }
    }

    fun installJVirtuSelfClone(onComplete: (ClonedAppEntity) -> Unit = {}) {
        viewModelScope.launch {
            val created = repository.createInstalledAppClone(
                packageName = context.packageName,
                baseLabel = context.getString(R.string.app_name),
                versionName = "1.0.0"
            )
            refreshVirtualSize()
            snackbarState.value = context.getString(
                R.string.picker_import_success,
                created.displayName,
                created.virtualSlot,
                created.assignedProcSlot
            )
            onComplete(created)
        }
    }

    fun importApkUris(uris: List<Uri>, onComplete: () -> Unit) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            isImportingApkState.value = true
            val inspection = ApkBundleAnalyzer.inspectFromUris(context, uris)
            if (inspection == null) {
                isImportingApkState.value = false
                snackbarState.value = context.getString(R.string.picker_import_failed)
                return@launch
            }
            val created = repository.createCloneFromInspection(inspection)
            refreshVirtualSize()
            isImportingApkState.value = false
            snackbarState.value = context.getString(
                R.string.picker_import_success,
                created.displayName,
                created.virtualSlot,
                created.assignedProcSlot
            )
            onComplete()
        }
    }

    fun launchCloneInIsolatedContainer(clone: ClonedAppEntity) {
        viewModelScope.launch {
            repository.recordLaunch(clone)
            ContainerProcessManager.launchCloneInIsolatedActivity(context, clone)
            refreshProcessSnapshots()
        }
    }

    fun runFullContainerSuite(clone: ClonedAppEntity, runAudio: Boolean = true) {
        viewModelScope.launch {
            isRunningDiagnosticsState.value = true
            val reports = ContainerProcessManager.runIsolatedProcessSuite(
                context = context,
                clone = clone,
                runAudio = runAudio
            )
            reports.forEach { repository.saveDiagnosticReport(it) }
            refreshProcessSnapshots()
            refreshVirtualSize()
            isRunningDiagnosticsState.value = false
            snackbarState.value = "Uji :vproc${clone.assignedProcSlot} selesai (${reports.size} pemeriksaan)."
        }
    }

    fun runCrashContainmentTest(procSlot: Int) {
        viewModelScope.launch {
            isRunningDiagnosticsState.value = true
            val report = ContainerProcessManager.triggerControlledChildCrashAndVerifyHostAlive(
                context = context,
                procSlot = procSlot
            )
            repository.saveDiagnosticReport(report)
            refreshProcessSnapshots()
            isRunningDiagnosticsState.value = false
            snackbarState.value = report.detail
        }
    }

    fun clearDiagnosticReports() {
        viewModelScope.launch {
            repository.clearAllDiagnosticReports()
        }
    }

    fun renameClone(clone: ClonedAppEntity, newAlias: String) {
        viewModelScope.launch {
            repository.renameClone(clone, newAlias)
        }
    }

    fun clearVirtualCache(clone: ClonedAppEntity) {
        viewModelScope.launch {
            VirtualFsManager.clearSlotCache(context, clone.virtualSlot, clone.packageKey)
            refreshVirtualSize()
            snackbarState.value = context.getString(
                R.string.action_cache_cleared_msg,
                clone.virtualSlot,
                clone.packageKey
            )
        }
    }

    fun createHomeShortcut(clone: ClonedAppEntity) {
        if (!CloneShortcutHelper.canPinShortcut(context)) {
            snackbarState.value = context.getString(R.string.action_shortcut_unsupported)
            return
        }
        val requested = CloneShortcutHelper.requestPinCloneShortcut(context, clone)
        snackbarState.value = if (requested) {
            context.getString(R.string.action_shortcut_requested, clone.displayName)
        } else {
            context.getString(R.string.action_shortcut_unsupported)
        }
    }

    fun toggleCloneMuted(clone: ClonedAppEntity) {
        viewModelScope.launch {
            val updated = repository.toggleMuted(clone)
            SpaceNotificationManager.ensureCloneChannel(context, updated)
        }
    }

    fun deleteClone(clone: ClonedAppEntity) {
        viewModelScope.launch {
            repository.deleteClone(clone)
            refreshVirtualSize()
        }
    }

    fun launchHostAppExplicitly(clone: ClonedAppEntity) {
        val launched = InstalledAppsHelper.launchHostApp(context, clone.packageKey)
        if (launched) {
            viewModelScope.launch { repository.recordLaunch(clone) }
        } else {
            snackbarState.value = context.getString(R.string.runtime_host_launch_failed, clone.displayName)
        }
    }

    fun handleShortcutIntent(cloneId: Long) {
        if (cloneId <= 0L) return
        viewModelScope.launch {
            val clone = repository.getCloneById(cloneId) ?: return@launch
            pendingInspectCloneState.value = clone
        }
    }

    fun consumePendingInspectClone() {
        pendingInspectCloneState.value = null
    }

    fun consumeSnackbar() {
        snackbarState.value = null
    }
}
