package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.CloneRepository
import com.example.data.ClonedAppEntity
import com.example.data.ClonedEntryType
import com.example.data.IsolationLogEntity
import com.example.data.JVirtuDatabase
import com.example.engine.CloneShortcutHelper
import com.example.engine.InstalledAppInfo
import com.example.engine.InstalledAppsHelper
import com.example.engine.SpaceNotificationManager
import com.example.engine.VirtualFsManager
import com.example.engine.VirtualTreeSnapshot
import com.example.engine.WebProfileIsolationManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class JVirtuUiState(
    val isLoading: Boolean = true,
    val clones: List<ClonedAppEntity> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = true,
    val virtualTree: VirtualTreeSnapshot? = null,
    val recentLogs: List<IsolationLogEntity> = emptyList(),
    val multiProfileSupported: Boolean = false,
    val snackbarMessage: String? = null
)

class JVirtuViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val database = JVirtuDatabase.getInstance(context)
    private val repository = CloneRepository(context, database.cloneDao())

    private val installedAppsState = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val isLoadingAppsState = MutableStateFlow(true)
    private val virtualTreeState = MutableStateFlow<VirtualTreeSnapshot?>(null)
    private val snackbarState = MutableStateFlow<String?>(null)
    private val isSeedingDone = MutableStateFlow(false)
    private val pendingShortcutCloneState = MutableStateFlow<ClonedAppEntity?>(null)

    val pendingShortcutClone: StateFlow<ClonedAppEntity?> = pendingShortcutCloneState

    private data class LocalBundle(
        val apps: List<InstalledAppInfo>,
        val loadingApps: Boolean,
        val tree: VirtualTreeSnapshot?,
        val snackbar: String?,
        val seeded: Boolean
    )

    private val localFlow = combine(
        installedAppsState,
        isLoadingAppsState,
        virtualTreeState,
        snackbarState,
        isSeedingDone
    ) { apps, loadingApps, tree, snackbar, seeded ->
        LocalBundle(apps, loadingApps, tree, snackbar, seeded)
    }

    val uiState: StateFlow<JVirtuUiState> = combine(
        repository.allClones,
        repository.recentLogs,
        localFlow
    ) { clones, logs, local ->
        JVirtuUiState(
            isLoading = !local.seeded && clones.isEmpty(),
            clones = clones,
            installedApps = local.apps,
            isLoadingApps = local.loadingApps,
            virtualTree = local.tree,
            recentLogs = logs,
            multiProfileSupported = WebProfileIsolationManager.isMultiProfileSupported(),
            snackbarMessage = local.snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = JVirtuUiState()
    )

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            refreshVirtualTreeInternal()
            isSeedingDone.value = true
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

    fun refreshVirtualTree() {
        viewModelScope.launch {
            refreshVirtualTreeInternal()
        }
    }

    private suspend fun refreshVirtualTreeInternal() {
        virtualTreeState.value = VirtualFsManager.scanVirtualTree(context)
    }

    fun cloneInstalledApp(app: InstalledAppInfo) {
        viewModelScope.launch {
            repository.createClone(
                entryType = ClonedEntryType.NATIVE_APP,
                packageKey = app.packageName,
                baseLabel = app.label
            )
            refreshVirtualTreeInternal()
        }
    }

    fun cloneWebAccount(baseName: String, rawUrl: String) {
        val cleanName = baseName.trim()
        val normalizedUrl = normalizeUrl(rawUrl)
        if (cleanName.isEmpty() || normalizedUrl == null) {
            snackbarState.value = context.getString(R.string.picker_invalid_url)
            return
        }
        val hostKey = runCatching {
            Uri.parse(normalizedUrl).host?.removePrefix("www.")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "web.app"

        viewModelScope.launch {
            repository.createClone(
                entryType = ClonedEntryType.WEB_CONTAINER,
                packageKey = hostKey,
                baseLabel = cleanName,
                targetUrl = normalizedUrl,
                customAlias = null
            )
            refreshVirtualTreeInternal()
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
            if (clone.entryType == ClonedEntryType.WEB_CONTAINER.name) {
                WebProfileIsolationManager.clearProfileData(clone.webkitProfileName)
            }
            repository.logEvent(
                virtualSlot = clone.virtualSlot,
                packageKey = clone.packageKey,
                cloneName = clone.displayName,
                eventType = "CACHE_CLEARED",
                message = "Cache virtual/${clone.virtualSlot}/${clone.packageKey} dibersihkan."
            )
            refreshVirtualTreeInternal()
            snackbarState.value = context.getString(
                R.string.action_cache_cleared_msg,
                clone.virtualSlot,
                clone.packageKey
            )
        }
    }

    fun clearVirtualCacheByPath(virtualSlot: Int, packageKey: String) {
        viewModelScope.launch {
            val matching = uiState.value.clones.firstOrNull {
                it.virtualSlot == virtualSlot && it.packageKey == packageKey
            }
            if (matching != null) {
                clearVirtualCache(matching)
            } else {
                VirtualFsManager.clearSlotCache(context, virtualSlot, packageKey)
                refreshVirtualTreeInternal()
                snackbarState.value = context.getString(
                    R.string.action_cache_cleared_msg,
                    virtualSlot,
                    packageKey
                )
            }
        }
    }

    fun createHomeShortcut(clone: ClonedAppEntity) {
        val supported = CloneShortcutHelper.canPinShortcut(context)
        if (!supported) {
            snackbarState.value = context.getString(R.string.action_shortcut_unsupported)
            return
        }
        val requested = CloneShortcutHelper.requestPinCloneShortcut(context, clone)
        if (requested) {
            viewModelScope.launch {
                repository.logEvent(
                    virtualSlot = clone.virtualSlot,
                    packageKey = clone.packageKey,
                    cloneName = clone.displayName,
                    eventType = "SHORTCUT_PINNED",
                    message = "Pintasan layar utama dibuat untuk ${clone.displayName} (v${clone.virtualSlot})."
                )
            }
            snackbarState.value = context.getString(R.string.action_shortcut_requested, clone.displayName)
        } else {
            snackbarState.value = context.getString(R.string.action_shortcut_unsupported)
        }
    }

    fun toggleCloneMuted(clone: ClonedAppEntity) {
        viewModelScope.launch {
            val updated = repository.toggleMuted(clone)
            SpaceNotificationManager.ensureCloneChannel(context, updated)
        }
    }

    fun sendTestIsolationPing(clone: ClonedAppEntity) {
        viewModelScope.launch {
            if (clone.isNotificationsMuted) {
                snackbarState.value = context.getString(R.string.action_notif_muted_blocked, clone.displayName)
                return@launch
            }
            val sent = SpaceNotificationManager.sendCloneIsolationPing(context, clone)
            if (sent) {
                repository.logEvent(
                    virtualSlot = clone.virtualSlot,
                    packageKey = clone.packageKey,
                    cloneName = clone.displayName,
                    eventType = "NOTIF_PING",
                    message = "Notifikasi uji terkirim ke saluran v${clone.virtualSlot} (${clone.displayName})."
                )
                snackbarState.value = context.getString(
                    R.string.action_notif_sent,
                    clone.virtualSlot,
                    clone.displayName
                )
            } else {
                snackbarState.value = context.getString(R.string.action_notif_perm_needed)
            }
        }
    }

    fun deleteClone(clone: ClonedAppEntity) {
        viewModelScope.launch {
            WebProfileIsolationManager.deleteProfile(clone.webkitProfileName)
            repository.deleteClone(clone)
            refreshVirtualTreeInternal()
        }
    }

    fun launchNativeClone(clone: ClonedAppEntity) {
        val launched = InstalledAppsHelper.launchInstalledApp(context, clone.packageKey)
        if (launched) {
            viewModelScope.launch {
                repository.recordLaunch(clone)
                refreshVirtualTreeInternal()
            }
        } else {
            snackbarState.value = context.getString(R.string.launcher_launch_error, clone.displayName)
        }
    }

    fun recordWebLaunch(clone: ClonedAppEntity) {
        viewModelScope.launch {
            repository.recordLaunch(clone)
            refreshVirtualTreeInternal()
        }
    }

    fun handleShortcutIntent(cloneId: Long) {
        if (cloneId <= 0L) return
        viewModelScope.launch {
            val clone = repository.getCloneById(cloneId) ?: return@launch
            if (clone.entryType == ClonedEntryType.WEB_CONTAINER.name) {
                pendingShortcutCloneState.value = clone
            } else {
                launchNativeClone(clone)
            }
        }
    }

    fun consumePendingShortcutClone() {
        pendingShortcutCloneState.value = null
    }

    fun consumeSnackbar() {
        snackbarState.value = null
    }

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.contains(".")) return null
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return withScheme.takeIf { it.length > 10 }
    }
}
