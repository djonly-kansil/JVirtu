package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.ClonedEntryEntity
import com.example.data.ClonedEntryType
import com.example.data.IsolationLogEntity
import com.example.data.JVirtuDatabase
import com.example.data.SpacePreferences
import com.example.data.SpaceProfileEntity
import com.example.data.SpaceRepository
import com.example.engine.InstalledAppInfo
import com.example.engine.InstalledAppsHelper
import com.example.engine.SpaceNotificationManager
import com.example.engine.WebProfileIsolationManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class JVirtuUiState(
    val isLoading: Boolean = true,
    val spaces: List<SpaceProfileEntity> = emptyList(),
    val activeSpace: SpaceProfileEntity? = null,
    val activeSpaceEntries: List<ClonedEntryEntity> = emptyList(),
    val allEntries: List<ClonedEntryEntity> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = true,
    val recentLogs: List<IsolationLogEntity> = emptyList(),
    val multiProfileSupported: Boolean = false,
    val snackbarMessage: String? = null
)

class JVirtuViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val database = JVirtuDatabase.getInstance(context)
    private val repository = SpaceRepository(database.spaceDao())
    private val preferences = SpacePreferences(context)

    private val installedAppsState = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val isLoadingAppsState = MutableStateFlow(true)
    private val snackbarState = MutableStateFlow<String?>(null)
    private val isSeedingDone = MutableStateFlow(false)

    private data class CoreDataBundle(
        val spaces: List<SpaceProfileEntity>,
        val allEntries: List<ClonedEntryEntity>,
        val logs: List<IsolationLogEntity>,
        val savedActiveId: Long?
    )

    private data class LocalUiBundle(
        val apps: List<InstalledAppInfo>,
        val loadingApps: Boolean,
        val snackbar: String?,
        val seeded: Boolean
    )

    private val coreDataFlow = combine(
        repository.allSpaces,
        repository.allEntries,
        repository.recentLogs,
        preferences.activeSpaceIdFlow
    ) { spaces, allEntries, logs, savedActiveId ->
        CoreDataBundle(spaces, allEntries, logs, savedActiveId)
    }

    private val localUiFlow = combine(
        installedAppsState,
        isLoadingAppsState,
        snackbarState,
        isSeedingDone
    ) { apps, loadingApps, snackbar, seeded ->
        LocalUiBundle(apps, loadingApps, snackbar, seeded)
    }

    val uiState: StateFlow<JVirtuUiState> = combine(coreDataFlow, localUiFlow) { core, local ->
        val activeSpace = core.spaces.firstOrNull { it.id == core.savedActiveId }
            ?: core.spaces.firstOrNull()
        val activeEntries = if (activeSpace != null) {
            core.allEntries.filter { it.spaceId == activeSpace.id }
        } else {
            emptyList()
        }

        JVirtuUiState(
            isLoading = !local.seeded && core.spaces.isEmpty(),
            spaces = core.spaces,
            activeSpace = activeSpace,
            activeSpaceEntries = activeEntries,
            allEntries = core.allEntries,
            installedApps = local.apps,
            isLoadingApps = local.loadingApps,
            recentLogs = core.logs,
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
            val seededPrimaryId = repository.ensureDefaultSpacesSeeded()
            if (seededPrimaryId > 0) {
                preferences.setActiveSpaceId(seededPrimaryId)
            }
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

    fun selectSpace(spaceId: Long) {
        viewModelScope.launch {
            preferences.setActiveSpaceId(spaceId)
        }
    }

    fun createSpace(name: String, accentColorHex: Long, iconKey: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val newId = repository.createSpace(trimmed, accentColorHex, iconKey)
            preferences.setActiveSpaceId(newId)
        }
    }

    fun toggleSpaceMuted(space: SpaceProfileEntity) {
        viewModelScope.launch {
            val updated = space.copy(isNotificationsMuted = !space.isNotificationsMuted)
            repository.updateSpace(updated)
            SpaceNotificationManager.ensureSpaceChannel(context, updated)
            val eventType = if (updated.isNotificationsMuted) "NOTIF_MUTED" else "NOTIF_UNMUTED"
            val msg = if (updated.isNotificationsMuted) {
                "Notifikasi ruang ${updated.name} disenyapkan."
            } else {
                "Notifikasi ruang ${updated.name} diaktifkan kembali."
            }
            repository.logIsolationEvent(updated.id, updated.name, eventType, msg)
        }
    }

    fun toggleSpaceHibernated(space: SpaceProfileEntity) {
        viewModelScope.launch {
            val updated = space.copy(isHibernated = !space.isHibernated)
            repository.updateSpace(updated)
            SpaceNotificationManager.ensureSpaceChannel(context, updated)
            val eventType = if (updated.isHibernated) "SPACE_HIBERNATED" else "SPACE_RESUMED"
            val msg = if (updated.isHibernated) {
                "Ruang ${updated.name} dijeda; notifikasi dan sesi latar ditahan."
            } else {
                "Ruang ${updated.name} diaktifkan kembali."
            }
            repository.logIsolationEvent(updated.id, updated.name, eventType, msg)
        }
    }

    fun deleteSpace(space: SpaceProfileEntity) {
        val currentSpaces = uiState.value.spaces
        if (currentSpaces.size <= 1) {
            snackbarState.value = context.getString(R.string.spaces_cannot_delete_last)
            return
        }
        viewModelScope.launch {
            WebProfileIsolationManager.deleteProfile(space.webkitProfileName)
            repository.deleteSpace(space.id)
            val fallback = currentSpaces.firstOrNull { it.id != space.id }
            if (fallback != null && uiState.value.activeSpace?.id == space.id) {
                preferences.setActiveSpaceId(fallback.id)
            }
        }
    }

    fun addInstalledAppToActiveSpace(app: InstalledAppInfo) {
        val space = uiState.value.activeSpace ?: return
        viewModelScope.launch {
            val exists = uiState.value.activeSpaceEntries.any {
                it.entryType == ClonedEntryType.NATIVE_APP.name && it.packageName == app.packageName
            }
            if (exists) return@launch
            repository.addClonedEntry(
                ClonedEntryEntity(
                    spaceId = space.id,
                    entryType = ClonedEntryType.NATIVE_APP.name,
                    displayName = app.label,
                    packageName = app.packageName,
                    badgeLabel = space.name
                )
            )
            repository.logIsolationEvent(
                spaceId = space.id,
                spaceName = space.name,
                eventType = "APP_CLONED",
                message = "Menambahkan ${app.label} ke ruang ${space.name}."
            )
        }
    }

    fun addWebAccountToActiveSpace(displayName: String, rawUrl: String) {
        val space = uiState.value.activeSpace ?: return
        val cleanName = displayName.trim()
        val normalizedUrl = normalizeUrl(rawUrl)
        if (cleanName.isEmpty() || normalizedUrl == null) {
            snackbarState.value = context.getString(R.string.picker_invalid_url)
            return
        }
        viewModelScope.launch {
            repository.addClonedEntry(
                ClonedEntryEntity(
                    spaceId = space.id,
                    entryType = ClonedEntryType.WEB_CONTAINER.name,
                    displayName = cleanName,
                    targetUrl = normalizedUrl,
                    badgeLabel = space.name
                )
            )
            repository.logIsolationEvent(
                spaceId = space.id,
                spaceName = space.name,
                eventType = "WEB_ADDED",
                message = "Membuat kontainer web '$cleanName' di ruang ${space.name}."
            )
        }
    }

    fun removeClonedEntry(entry: ClonedEntryEntity) {
        viewModelScope.launch {
            repository.removeClonedEntry(entry.id)
        }
    }

    fun launchNativeEntry(entry: ClonedEntryEntity) {
        val pkg = entry.packageName ?: return
        val space = uiState.value.spaces.firstOrNull { it.id == entry.spaceId }
        val launched = InstalledAppsHelper.launchInstalledApp(context, pkg)
        if (launched) {
            viewModelScope.launch {
                repository.markLaunched(entry, space?.name ?: "Ruang")
            }
        } else {
            snackbarState.value = context.getString(R.string.launcher_launch_error, entry.displayName)
        }
    }

    fun recordWebLaunch(entry: ClonedEntryEntity) {
        val space = uiState.value.spaces.firstOrNull { it.id == entry.spaceId }
        viewModelScope.launch {
            repository.markLaunched(entry, space?.name ?: "Ruang")
        }
    }

    fun clearWebDataForSpace(space: SpaceProfileEntity) {
        viewModelScope.launch {
            WebProfileIsolationManager.clearProfileData(space.webkitProfileName)
            repository.logIsolationEvent(
                spaceId = space.id,
                spaceName = space.name,
                eventType = "SESSION_CLEARED",
                message = "Cookie, penyimpanan web, dan cache ruang ${space.name} dibersihkan."
            )
            snackbarState.value = context.getString(R.string.isolation_data_cleared_msg, space.name)
        }
    }

    fun sendTestIsolationPing(space: SpaceProfileEntity) {
        viewModelScope.launch {
            if (space.isNotificationsMuted || space.isHibernated) {
                repository.logIsolationEvent(
                    spaceId = space.id,
                    spaceName = space.name,
                    eventType = "NOTIF_SUPPRESSED",
                    message = "Uji notifikasi ditahan karena ruang ${space.name} sedang disenyapkan atau dijeda."
                )
                snackbarState.value = "Notifikasi ditahan (Ruang ${space.name} disenyapkan/dijeda)."
            } else {
                val sent = SpaceNotificationManager.sendSpaceIsolationPing(context, space)
                if (sent) {
                    repository.logIsolationEvent(
                        spaceId = space.id,
                        spaceName = space.name,
                        eventType = "NOTIF_PING",
                        message = "Notifikasi uji terkirim melalui saluran terisolasi ${space.name}."
                    )
                    snackbarState.value = context.getString(R.string.isolation_ping_sent_msg, space.name)
                } else {
                    snackbarState.value = "Aktifkan izin notifikasi terlebih dahulu."
                }
            }
        }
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
