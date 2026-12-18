# JVirtu Architecture (`com.jvirtu.virtual`)

## Layered Package Boundaries

1. **Registry & Importer (`com.example.registry`)**
   - `AxmlManifestParser`: Binary AXML parser extracting package metadata, splits, `application`, `appComponentFactory`, `launchMode`, `<service>`, `<receiver>`, `<provider>`, and `MAIN/LAUNCHER` activity.
   - `ImportValidator`: Evaluates base+split integrity, SDK compatibility, ABI match, signing certificate continuity, and update/downgrade conflicts.
   - `ApkInspector`: Streams URIs via SAF or readable local paths into temporary cache staging, validates them, commits atomically into `files/virtual/guests/<pkgId>/apk/`, and tracks progress/rollback.
   - `VirtualRegistryRepository`: Atomic JSON persistence (`packages.json`, `instances.json`) and instance lifecycle operations (`createEmptyInstance`, `duplicateWithData`, `renameInstance`, `deleteInstance`, `deletePackageIfUnused`).

2. **Virtual Storage & Backup (`com.example.storage`)**
   - `VirtualStorageManager`: Path-traversal-safe path resolver (`resolveChildSafe`), atomic writes (`writeAtomicText`), `VirtualSharedPreferences` (JVM + Android compatible XML), cache/data clearing, storage breakdown calculation, and atomic snapshot duplication.
   - `BackupRestoreManager`: Versioned ZIP (`formatVersion = 1`, `backup_manifest.json` with SHA-256 & sizes), ZIP-slip guard, signer verification, and temp-dir atomic restore.

3. **Runtime Engine (`com.example.runtime`)**
   - `NativeLibraryManager`: Matches `.so` ABIs against device `SUPPORTED_ABIS` and active process bitness (`Process.is64Bit()`), extracts into `guests/<pkgId>/lib/<abi>/`.
   - `GuestClassLoaderFactory`: Creates `DexClassLoader` for base + split APKs with explicit boot parent delegation.
   - `GuestResourceLoader`: Loads Guest `Resources` using `PackageManager.getResourcesForApplication(ApplicationInfo)`.
   - `GuestApplicationFactory`: Instantiates Guest `Application` and calls `Instrumentation.newApplication` + `callApplicationOnCreate` with `VirtualGuestContext`.
   - `HostAppComponentFactory`: API 28+ `AppComponentFactory` swapping `StubActivity*` classes for real Guest Activities.
   - `VirtualActivityAdapter` & `VirtualInstrumentation`: Isolated adapter injecting `mBase`, `mResources`, `mTheme`, `mApplication`, `mInstrumentation`, and Guest `Intent` inside `onActivityPreCreated`.
   - `VirtualComponentRouters`: `VirtualServiceRouter`, `VirtualBroadcastRouter`, `VirtualProviderRouter`, `HostStubService`, and `HostStubContentProvider`.
   - `PerformanceManager` & `CrashBoundary`: Enforces concurrent session caps (`PERFORMANCE`, `BALANCED`, `BATTERY_SAVING`) and captures per-instance crash records.

4. **Compatibility & Diagnostics (`com.example.compat`, `com.example.diagnostics`)**
   - `VirtualPackageManagerFacade`, `PermissionBroker`, `PlatformProbes`, `VirtualNotificationBroker`, `DeviceProfileReader`, `RuntimeLogStore`.

## Launch Sequence
`MainActivity` -> `VirtualRuntimeManager.launchInstance()` -> `PerformanceManager` eviction check -> `NativeLibraryManager` -> `GuestClassLoaderFactory` -> `GuestResourceLoader` -> `VirtualProviderRouter.initializeProviders()` -> `GuestApplicationFactory` -> `startActivity(StubActivity*)` -> `HostAppComponentFactory.instantiateActivity()` -> `onActivityPreCreated(VirtualActivityAdapter.attachVirtualEnvironment)` -> Guest `Activity.onCreate()`.
