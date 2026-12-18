package com.example.ui

import android.app.Application
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.model.CatalogFilter
import com.example.core.model.ClonedAppRecord
import com.example.core.model.DeviceCapacityReport
import com.example.core.model.HostGmsStatus
import com.example.core.model.InstalledHostApp
import com.example.core.model.NativeEngineStatus
import com.example.core.model.PathTranslationResult
import com.example.core.model.RedirectRule
import com.example.core.model.StorageIsolationReport
import com.example.core.model.VirtualProcessRecord
import com.example.core.model.VirtualSpace
import com.example.core.model.VirtualSurfaceMode
import com.example.core.model.VirtualTreeNode
import com.example.core.runtime.VirtualLaunchSurface
import com.example.core.runtime.VirtualProcessManager
import com.example.core.virtual.HostAppScanner
import com.example.core.virtual.IoRedirectRuleEngine
import com.example.core.virtual.NativeIoBridge
import com.example.core.virtual.VirtualEnvironmentManager
import com.example.core.virtual.VirtualPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class JVirtuUiState(
    val isBootstrapping: Boolean = true,
    val isScanningCatalog: Boolean = false,
    val isMutating: Boolean = false,
    val isImportingApk: Boolean = false,
    val selectedUserId: Int = 0,
    val spaces: List<VirtualSpace> = emptyList(),
    val clones: List<ClonedAppRecord> = emptyList(),
    val hostApps: List<InstalledHostApp> = emptyList(),
    val catalogSearch: String = "",
    val catalogFilter: CatalogFilter = CatalogFilter.USER_APPS,
    val hostGmsStatus: HostGmsStatus? = null,
    val isolationReport: StorageIsolationReport? = null,
    val treeNodes: List<VirtualTreeNode> = emptyList(),
    val redirectRules: List<RedirectRule> = emptyList(),
    val nativeStatus: NativeEngineStatus = NativeIoBridge.currentStatus(),
    val pathTestInput: String = "/data/user/0/${VirtualPaths.GMS_PACKAGE}/databases/phenotype.db",
    val pathTestResult: PathTranslationResult? = null,
    val activeProcesses: Map<String, VirtualProcessRecord> = emptyMap(),
    val capacityReport: DeviceCapacityReport? = null,
    val selectedSurfaceMode: VirtualSurfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
) {
    val activeSpace: VirtualSpace?
        get() = spaces.firstOrNull { it.userId == selectedUserId } ?: spaces.firstOrNull()

    val activeSpaceClones: List<ClonedAppRecord>
        get() = clones.filter { it.userId == (activeSpace?.userId ?: 0) }

    val runningProcessList: List<VirtualProcessRecord>
        get() = activeProcesses.values.sortedByDescending { it.startedAt }

    val filteredHostApps: List<InstalledHostApp>
        get() {
            val query = catalogSearch.trim().lowercase()
            return hostApps.filter { app ->
                val filterMatch = when (catalogFilter) {
                    CatalogFilter.ALL -> true
                    CatalogFilter.USER_APPS -> !app.isSystemApp && !app.isGmsOrGsf
                    CatalogFilter.GOOGLE_CORE -> app.isGmsOrGsf
                }
                val queryMatch = query.isEmpty() ||
                    app.appName.lowercase().contains(query) ||
                    app.packageName.lowercase().contains(query)
                filterMatch && queryMatch
            }
        }
}

class JVirtuViewModel(application: Application) : AndroidViewModel(application) {

    private val scanner = HostAppScanner(application)
    private val envManager = VirtualEnvironmentManager(application, scanner)
    private val processManager = VirtualProcessManager(application, envManager.paths)

    private val _uiState = MutableStateFlow(JVirtuUiState())
    val uiState: StateFlow<JVirtuUiState> = _uiState.asStateFlow()

    init {
        processManager.registerIpc()
        viewModelScope.launch {
            processManager.processes.collect { procMap ->
                val current = _uiState.value
                val capacity = processManager.queryDeviceCapacity(
                    logicalSpacesCount = current.spaces.size,
                    logicalClonesCount = current.clones.size,
                )
                _uiState.update { it.copy(activeProcesses = procMap, capacityReport = capacity) }
            }
        }
        bootstrapEnvironment()
    }

    override fun onCleared() {
        processManager.unregisterIpc()
        super.onCleared()
    }

    fun bootstrapEnvironment() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBootstrapping = true, errorMessage = null) }
            runCatching {
                val gmsStatus = envManager.bootstrap()
                val spaces = envManager.loadSpaces()
                val clones = envManager.loadClones()
                val report = envManager.computeIsolationReport()
                val tree = envManager.inspectVirtualTree()
                val apps = scanner.scanInstalledApps()
                Triple(gmsStatus, spaces to clones, Triple(report, tree, apps))
            }.onSuccess { (gmsStatus, spacesClones, diagApps) ->
                val (spaces, clones) = spacesClones
                val (report, tree, apps) = diagApps
                val preservedId = spaces.firstOrNull { it.userId == _uiState.value.selectedUserId }?.userId
                    ?: spaces.firstOrNull()?.userId ?: 0
                val (rules, nativeStatus, testRes) = syncRulesForSlot(
                    slotId = preservedId,
                    clones = clones,
                    sampleInput = _uiState.value.pathTestInput,
                )
                val reconciledProcs = processManager.reconcileWithRunningProcesses()
                val capacity = processManager.queryDeviceCapacity(spaces.size, clones.size)

                _uiState.update { current ->
                    current.copy(
                        isBootstrapping = false,
                        selectedUserId = preservedId,
                        spaces = spaces,
                        clones = clones,
                        hostApps = apps,
                        hostGmsStatus = gmsStatus,
                        isolationReport = report,
                        treeNodes = tree,
                        redirectRules = rules,
                        nativeStatus = nativeStatus,
                        pathTestResult = testRes,
                        activeProcesses = reconciledProcs,
                        capacityReport = capacity,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBootstrapping = false,
                        errorMessage = err.message ?: "Gagal inisialisasi ruang virtual",
                    )
                }
            }
        }
    }

    fun selectSpace(userId: Int) {
        val (rules, nativeStatus, testRes) = syncRulesForSlot(
            slotId = userId,
            clones = _uiState.value.clones,
            sampleInput = _uiState.value.pathTestInput,
        )
        _uiState.update {
            it.copy(
                selectedUserId = userId,
                redirectRules = rules,
                nativeStatus = nativeStatus,
                pathTestResult = testRes,
            )
        }
    }

    fun createSpace(customLabel: String? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                val created = envManager.createSpace(customLabel)
                refreshWorkspaceState(selectUserId = created.userId, banner = "Ruang ${created.label} siap dengan GMS/GSF")
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun syncHostGmsAndGsf() {
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                val gmsStatus = envManager.syncHostGmsAndGsfInternal()
                _uiState.update { it.copy(hostGmsStatus = gmsStatus) }
                refreshWorkspaceState(
                    banner = if (gmsStatus.gmsInstalled && gmsStatus.gsfInstalled) {
                        "GMS & GSF asli host berhasil disinkronkan ke seluruh slot"
                    } else {
                        "Sinkronisasi selesai (sebagian paket Google tidak ditemukan di host)"
                    },
                )
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun cloneApp(app: InstalledHostApp, targetUserId: Int) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                val record = envManager.cloneAppToSpace(app, targetUserId)
                refreshWorkspaceState(
                    selectUserId = targetUserId,
                    banner = "${record.appName} dikloning ke Virtual $targetUserId (UID ${record.virtualUid})",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun createSpaceAndClone(app: InstalledHostApp) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                val created = envManager.createSpace()
                val record = envManager.cloneAppToSpace(app, created.userId)
                refreshWorkspaceState(
                    selectUserId = created.userId,
                    banner = "${record.appName} dikloning ke ${created.label} (UID ${record.virtualUid})",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun removeClone(userId: Int, packageName: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                processManager.forceStopClone(userId, packageName)
                envManager.removeCloneFromSpace(userId, packageName)
                refreshWorkspaceState(banner = "$packageName dihapus dari Virtual $userId")
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun clearCloneData(userId: Int, packageName: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                processManager.forceStopClone(userId, packageName)
                envManager.clearCloneData(userId, packageName)
                refreshWorkspaceState(banner = "Data & cache $packageName di Virtual $userId dibersihkan")
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun deleteSpace(userId: Int) {
        if (userId <= 0) {
            _uiState.update { it.copy(statusBanner = "Virtual 0 adalah slot utama dan tidak dapat dihapus") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                processManager.forceStopSpace(userId)
                envManager.deleteSpace(userId)
                refreshWorkspaceState(
                    selectUserId = 0,
                    banner = "Ruang Virtual $userId dan seluruh datanya dihapus",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun renameSpace(userId: Int, newLabel: String) {
        val cleaned = newLabel.trim()
        if (cleaned.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Nama ruang virtual tidak boleh kosong") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true, errorMessage = null) }
            runCatching {
                val updated = envManager.renameSpace(userId, cleaned)
                    ?: throw IllegalStateException("Slot Virtual $userId tidak ditemukan")
                refreshWorkspaceState(
                    selectUserId = updated.userId,
                    banner = "Nama slot $userId diubah menjadi ${updated.label}",
                )
            }.onFailure { err ->
                _uiState.update { it.copy(isMutating = false, errorMessage = err.message) }
            }
        }
    }

    fun importApkUrisToActiveSpace(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val targetUserId = _uiState.value.activeSpace?.userId ?: 0
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingApk = true, isMutating = true, errorMessage = null) }
            runCatching {
                val record = envManager.importApkUrisToSpace(getApplication(), uris, targetUserId)
                refreshWorkspaceState(
                    selectUserId = targetUserId,
                    banner = if (record.splitApkPaths.isNotEmpty()) {
                        "${record.appName} (+${record.splitApkPaths.size} split APK) terpasang di Virtual $targetUserId"
                    } else {
                        "${record.appName} terpasang dari berkas APK ke Virtual $targetUserId"
                    },
                )
            }.onSuccess {
                _uiState.update { it.copy(isImportingApk = false) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isImportingApk = false,
                        isMutating = false,
                        errorMessage = err.message ?: "Gagal memasang berkas APK / Split APK",
                    )
                }
            }
        }
    }

    fun stopActiveSpaceProcesses() {
        val targetSpace = _uiState.value.activeSpace ?: return
        val stopped = processManager.forceStopSpace(targetSpace.userId)
        val capacity = processManager.queryDeviceCapacity(
            logicalSpacesCount = _uiState.value.spaces.size,
            logicalClonesCount = _uiState.value.clones.size,
        )
        _uiState.update {
            it.copy(
                capacityReport = capacity,
                statusBanner = if (stopped > 0) {
                    "$stopped proses di ${targetSpace.label} dihentikan"
                } else {
                    "Tidak ada proses aktif di ${targetSpace.label} (job & notifikasi slot dibersihkan)"
                },
            )
        }
    }

    fun pinCloneShortcut(clone: ClonedAppRecord) {
        val surface = VirtualLaunchSurface.forMode(_uiState.value.selectedSurfaceMode)
        val pinned = processManager.pinCloneShortcut(clone, surface)
        _uiState.update {
            it.copy(
                statusBanner = if (pinned) {
                    "Permintaan pintasan ${clone.appName} (Virtual ${clone.userId}) dikirim ke launcher"
                } else {
                    "Launcher perangkat tidak mendukung pintasan disematkan"
                },
            )
        }
    }

    fun selectSurfaceMode(mode: VirtualSurfaceMode) {
        _uiState.update {
            it.copy(
                selectedSurfaceMode = mode,
                statusBanner = "Mode jendela peluncuran: ${mode.label}",
            )
        }
    }

    fun launchClone(clone: ClonedAppRecord) {
        val surface = VirtualLaunchSurface.forMode(_uiState.value.selectedSurfaceMode)
        val record = processManager.launchClone(clone, surface)
        _uiState.update {
            it.copy(
                statusBanner = "Meluncurkan ${clone.appName} (${surface.mode.label}) di ${record.processSuffix}",
            )
        }
    }

    fun forceStopClone(userId: Int, packageName: String) {
        val stopped = processManager.forceStopClone(userId, packageName)
        val capacity = processManager.queryDeviceCapacity(
            logicalSpacesCount = _uiState.value.spaces.size,
            logicalClonesCount = _uiState.value.clones.size,
        )
        _uiState.update {
            it.copy(
                capacityReport = capacity,
                statusBanner = if (stopped) {
                    "Proses $packageName (Virtual $userId) dihentikan paksa"
                } else {
                    "Proses $packageName sudah tidak berjalan"
                },
            )
        }
    }

    fun forceStopAllProcesses() {
        val stoppedCount = processManager.forceStopAll()
        val capacity = processManager.queryDeviceCapacity(
            logicalSpacesCount = _uiState.value.spaces.size,
            logicalClonesCount = _uiState.value.clones.size,
        )
        _uiState.update {
            it.copy(
                capacityReport = capacity,
                statusBanner = "$stoppedCount proses virtual dihentikan paksa",
            )
        }
    }

    fun refreshProcessTelemetry() {
        val reconciled = processManager.reconcileWithRunningProcesses()
        val capacity = processManager.queryDeviceCapacity(
            logicalSpacesCount = _uiState.value.spaces.size,
            logicalClonesCount = _uiState.value.clones.size,
        )
        _uiState.update {
            it.copy(
                activeProcesses = reconciled,
                capacityReport = capacity,
            )
        }
    }

    fun rescanCatalog() {
        viewModelScope.launch {
            _uiState.update { it.copy(isScanningCatalog = true) }
            runCatching {
                scanner.scanInstalledApps()
            }.onSuccess { apps ->
                _uiState.update {
                    it.copy(
                        isScanningCatalog = false,
                        hostApps = apps,
                        statusBanner = "${apps.size} aplikasi host terdeteksi",
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isScanningCatalog = false, errorMessage = err.message) }
            }
        }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            runCatching {
                val report = envManager.computeIsolationReport()
                val tree = envManager.inspectVirtualTree()
                report to tree
            }.onSuccess { (report, tree) ->
                val activeId = _uiState.value.selectedUserId
                val (rules, nativeStatus, testRes) = syncRulesForSlot(
                    slotId = activeId,
                    clones = _uiState.value.clones,
                    sampleInput = _uiState.value.pathTestInput,
                )
                val reconciled = processManager.reconcileWithRunningProcesses()
                val capacity = processManager.queryDeviceCapacity(
                    logicalSpacesCount = _uiState.value.spaces.size,
                    logicalClonesCount = _uiState.value.clones.size,
                )
                _uiState.update {
                    it.copy(
                        isolationReport = report,
                        treeNodes = tree,
                        redirectRules = rules,
                        nativeStatus = nativeStatus,
                        pathTestResult = testRes,
                        activeProcesses = reconciled,
                        capacityReport = capacity,
                    )
                }
            }
        }
    }

    fun installNativeHooks() {
        val status = NativeIoBridge.installHooks()
        _uiState.update {
            it.copy(
                nativeStatus = status,
                statusBanner = if (status.libraryLoaded) {
                    "PLT/GOT I/O hooks aktif (${status.hookedSymbolsCount} slot GOT)"
                } else {
                    "Binary libjvirtu-native.so akan dikompilasi oleh NDK di GitHub Actions"
                },
            )
        }
    }

    fun syncNativeRules() {
        val state = _uiState.value
        val (rules, nativeStatus, testRes) = syncRulesForSlot(
            slotId = state.selectedUserId,
            clones = state.clones,
            sampleInput = state.pathTestInput,
        )
        _uiState.update {
            it.copy(
                redirectRules = rules,
                nativeStatus = nativeStatus,
                pathTestResult = testRes,
                statusBanner = "${rules.size} aturan translasi path disinkronkan untuk Virtual ${state.selectedUserId}",
            )
        }
    }

    fun updatePathTestInput(path: String) {
        _uiState.update { it.copy(pathTestInput = path) }
    }

    fun runPathTest(overrideInput: String? = null) {
        val input = overrideInput ?: _uiState.value.pathTestInput
        val result = NativeIoBridge.translatePath(input)
        _uiState.update {
            it.copy(
                pathTestInput = input,
                pathTestResult = result,
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(catalogSearch = query) }
    }

    fun selectCatalogFilter(filter: CatalogFilter) {
        _uiState.update { it.copy(catalogFilter = filter) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null, errorMessage = null) }
    }

    fun getAppIcon(packageName: String): Drawable? = scanner.loadAppIcon(packageName)

    private fun syncRulesForSlot(
        slotId: Int,
        clones: List<ClonedAppRecord>,
        sampleInput: String,
    ): Triple<List<RedirectRule>, NativeEngineStatus, PathTranslationResult> {
        val slotClones = clones.filter { it.userId == slotId }
        val protectedPrefixes = IoRedirectRuleEngine.protectedVirtualPrefixes(envManager.paths)
        val rules = IoRedirectRuleEngine.buildRulesForSlot(
            paths = envManager.paths,
            userId = slotId,
            clonesInSlot = slotClones,
        )
        val nativeStatus = NativeIoBridge.syncRules(
            slotId = slotId,
            protectedPrefixes = protectedPrefixes,
            rules = rules,
        )
        val sampleResult = NativeIoBridge.translatePath(sampleInput)
        return Triple(rules, nativeStatus, sampleResult)
    }

    private suspend fun refreshWorkspaceState(
        selectUserId: Int? = null,
        banner: String? = null,
    ) {
        val spaces = envManager.loadSpaces()
        val clones = envManager.loadClones()
        val report = envManager.computeIsolationReport()
        val tree = envManager.inspectVirtualTree()
        val targetSlot = selectUserId ?: _uiState.value.selectedUserId
        val (rules, nativeStatus, testRes) = syncRulesForSlot(
            slotId = targetSlot,
            clones = clones,
            sampleInput = _uiState.value.pathTestInput,
        )
        val reconciled = processManager.reconcileWithRunningProcesses()
        val capacity = processManager.queryDeviceCapacity(spaces.size, clones.size)
        _uiState.update { current ->
            current.copy(
                isMutating = false,
                selectedUserId = targetSlot,
                spaces = spaces,
                clones = clones,
                isolationReport = report,
                treeNodes = tree,
                redirectRules = rules,
                nativeStatus = nativeStatus,
                pathTestResult = testRes,
                activeProcesses = reconciled,
                capacityReport = capacity,
                statusBanner = banner,
            )
        }
    }
}

