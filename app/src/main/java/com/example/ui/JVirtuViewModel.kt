package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.CloneRepository
import com.example.data.ClonedAppEntity
import com.example.data.JVirtuDatabase
import com.example.engine.CloneShortcutHelper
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
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = true,
    val isImportingApk: Boolean = false,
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
    private val totalBytesState = MutableStateFlow(0L)
    private val rootPathState = MutableStateFlow("/Android/data/com.jvirtu.virtual")
    private val snackbarState = MutableStateFlow<String?>(null)
    private val isInitializedState = MutableStateFlow(false)
    private val pendingInspectCloneState = MutableStateFlow<ClonedAppEntity?>(null)

    val pendingInspectClone: StateFlow<ClonedAppEntity?> = pendingInspectCloneState

    private data class LocalBundle(
        val apps: List<InstalledAppInfo>,
        val loadingApps: Boolean,
        val importingApk: Boolean,
        val totalBytes: Long,
        val rootPath: String,
        val snackbar: String?,
        val initialized: Boolean
    )

    private val localFlow = combine(
        installedAppsState,
        isLoadingAppsState,
        isImportingApkState,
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
            totalBytes = values[3] as Long,
            rootPath = values[4] as String,
            snackbar = values[5] as String?,
            initialized = values[6] as Boolean
        )
    }

    val uiState: StateFlow<JVirtuUiState> = combine(
        repository.allClones,
        localFlow
    ) { clones, local ->
        JVirtuUiState(
            isLoading = !local.initialized,
            clones = clones,
            installedApps = local.apps,
            isLoadingApps = local.loadingApps,
            isImportingApk = local.importingApk,
            virtualRootDisplayPath = local.rootPath,
            totalVirtualBytes = local.totalBytes,
            snackbarMessage = local.snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = JVirtuUiState()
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

    private suspend fun refreshVirtualSize() {
        val virtualBase = VirtualFsManager.getVirtualBaseDir(context)
        val obbBase = VirtualFsManager.getObbBaseDir(context)
        val total = withContext(Dispatchers.IO) {
            val vBytes = virtualBase.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val oBytes = obbBase.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            vBytes + oBytes
        }
        totalBytesState.value = total
    }

    fun cloneInstalledApp(app: InstalledAppInfo) {
        viewModelScope.launch {
            repository.createInstalledAppClone(
                packageName = app.packageName,
                baseLabel = app.label,
                versionName = app.versionName
            )
            refreshVirtualSize()
        }
    }

    fun importApkFromUri(uri: Uri, onComplete: () -> Unit) {
        viewModelScope.launch {
            isImportingApkState.value = true
            val metadata = InstalledAppsHelper.parseApkFromUri(context, uri)
            if (metadata == null) {
                isImportingApkState.value = false
                snackbarState.value = context.getString(R.string.picker_import_failed)
                return@launch
            }
            val created = repository.createImportedApkClone(metadata)
            refreshVirtualSize()
            isImportingApkState.value = false
            snackbarState.value = context.getString(
                R.string.picker_import_success,
                created.displayName,
                created.virtualSlot
            )
            onComplete()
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

    fun recordCloneInteraction(clone: ClonedAppEntity) {
        viewModelScope.launch {
            repository.recordLaunch(clone)
        }
    }

    fun launchHostAppExplicitly(clone: ClonedAppEntity) {
        val launched = InstalledAppsHelper.launchHostApp(context, clone.packageKey)
        if (launched) {
            recordCloneInteraction(clone)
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
