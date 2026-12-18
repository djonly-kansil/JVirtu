package com.example.core.model

enum class CatalogFilter {
    ALL,
    USER_APPS,
    GOOGLE_CORE,
}

enum class TreeCategory {
    INTERNAL_ROOT,
    GMS_GSF,
    USER_DATA,
    SYSTEM_CONFIG,
    EXTERNAL_SLOT,
}

data class VirtualSpace(
    val userId: Int,
    val label: String,
    val createdAt: Long,
    val gmsSynced: Boolean,
    val gsfSynced: Boolean,
    val clonedCount: Int,
    val internalBytes: Long,
    val externalBytes: Long,
    val wifiMacAddress: String,
)

data class InstalledHostApp(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val apkPath: String,
    val nativeLibDir: String?,
    val supportedAbis: List<String>,
    val isSystemApp: Boolean,
    val isGmsOrGsf: Boolean,
    val signatureSha256: String,
    val splitApkPaths: List<String> = emptyList(),
)

data class ClonedAppRecord(
    val packageName: String,
    val userId: Int,
    val virtualUid: Int,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val supportedAbis: List<String>,
    val gmsEnabled: Boolean,
    val internalDataPath: String,
    val internalDeDataPath: String,
    val externalDataPath: String,
    val installedAt: Long,
    val splitApkPaths: List<String> = emptyList(),
)

data class VirtualTreeNode(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val childCount: Int,
    val category: TreeCategory,
    val depth: Int,
)

data class HostGmsStatus(
    val gmsInstalled: Boolean,
    val gmsVersion: String?,
    val gmsApkPath: String?,
    val gsfInstalled: Boolean,
    val gsfVersion: String?,
    val gsfApkPath: String?,
    val lastSyncedAt: Long,
)

data class StorageIsolationReport(
    val internalVirtualRoot: String,
    val externalVirtualRoot: String,
    val gmsInternalCount: Int,
    val gsfInternalCount: Int,
    val gmsLeakInExternal: Boolean,
    val totalSpaces: Int,
    val totalClones: Int,
    val totalInternalBytes: Long,
    val totalExternalBytes: Long,
)

enum class RedirectCategory {
    INTERNAL_GMS_GSF,
    INTERNAL_CLONE_CE,
    INTERNAL_CLONE_DE,
    EXTERNAL_CLONE_SLOT,
}

data class RedirectRule(
    val id: String,
    val sourcePrefix: String,
    val targetPrefix: String,
    val category: RedirectCategory,
    val description: String,
)

data class NativeEngineStatus(
    val libraryLoaded: Boolean,
    val nativeVersion: String,
    val nativeAbi: String,
    val hooksInstalled: Boolean,
    val hookedSymbolsCount: Int,
    val registeredRuleCount: Int,
    val activeSlotId: Int,
)

data class PathTranslationResult(
    val inputPath: String,
    val translatedPath: String,
    val matchedRule: RedirectRule?,
    val wasRedirected: Boolean,
    val executedByNative: Boolean,
)

enum class ProcessLifecycleState {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING,
    ERROR,
}

enum class VirtualSurfaceMode(val label: String) {
    HOST_CONTAINER("Host Container"),
    SEPARATE_TASK_WINDOW("Separate Task"),
    FLOATING_WINDOW("Floating Window"),
}

data class VirtualProcessRecord(
    val slotKey: String,
    val userId: Int,
    val packageName: String,
    val appName: String,
    val stubIndex: Int,
    val processSuffix: String,
    val pid: Int,
    val virtualUid: Int,
    val state: ProcessLifecycleState,
    val classLoaderReady: Boolean,
    val targetMainActivity: String?,
    val nativeHooksCount: Int,
    val hooksInstalled: Boolean,
    val surfaceMode: VirtualSurfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
    val startedAt: Long = 0L,
    val lastMessage: String = "",
)

data class DeviceCapacityReport(
    val availableRamBytes: Long,
    val totalRamBytes: Long,
    val lowMemory: Boolean,
    val freeInternalBytes: Long,
    val freeExternalBytes: Long,
    val activeProcessCount: Int,
    val stubPoolCapacity: Int,
    val logicalSpacesCount: Int,
    val logicalClonesCount: Int,
    val unboundedLogicalSlots: Boolean = true,
)

data class VirtualDeviceIdentity(
    val userId: Int,
    val androidId: String,
    val gsfDecimalId: String,
    val wifiMacAddress: String,
    val bluetoothMacAddress: String,
    val serialNumber: String,
    val advertisingId: String,
    val createdAt: Long,
)

data class VirtualAccountRecord(
    val userId: Int,
    val name: String,
    val type: String,
    val password: String = "",
    val authTokens: Map<String, String> = emptyMap(),
    val userData: Map<String, String> = emptyMap(),
    val updatedAt: Long = 0L,
)

data class VirtualNotificationRecord(
    val userId: Int,
    val packageName: String,
    val originalId: Int,
    val virtualId: Int,
    val tag: String,
    val channelId: String,
    val title: String,
    val postedAt: Long,
)

data class VirtualJobRecord(
    val userId: Int,
    val packageName: String,
    val originalJobId: Int,
    val virtualJobId: Int,
    val serviceClass: String,
    val intervalMillis: Long,
    val updatedAt: Long,
)


