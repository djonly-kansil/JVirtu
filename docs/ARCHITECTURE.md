# JVirtu Architecture

## Layered Design

```text
+-----------------------------------------------------------------------+
|                       JVirtu Host UI (Compose M3)                     |
|  Virtual Apps | Import | Detail | Instances | Monitor | Permissions   |
|  Compatibility Matrix | Logs & Diagnostics | Backup/Restore | Settings|
+-----------------------------------+-----------------------------------+
                                    | StateFlow / ViewModel
+-----------------------------------v-----------------------------------+
|                   Registry, Storage & Backup Layer                    |
|  JVirtuDatabase (Room)   | VirtualStorageManager | BackupRestoreMgr   |
|  HostSettings (DataStore)| ApkAnalyzer/Importer  | DiagnosticsExporter|
+-----------------------------------v-----------------------------------+
|                    Virtual Runtime & Stub Processes                   |
|  VirtualRuntimeManager | StubActivityHost0 | :guest0 | :guest1        |
|  HostProxyService      | JVirtuApplication (WebView suffixes)         |
+-----------------------------------v-----------------------------------+
|                        Compatibility Adapters                         |
|  DexClassLoader | GuestContextWrapper | InstanceSharedPreferences     |
|  GuestResourceLoader | VirtualPackageManager | ActivityLifecycleAdapter|
|  VirtualIntentRouter | VirtualServiceManager | BroadcastDispatcher    |
|  CompositeGuestContentProvider | AbiNativeResolver | PermissionBroker |
+-----------------------------------------------------------------------+
```

## Host-to-Guest Execution Flow
1. **SAF Import**: User picks `.apk` / split `.apk` files via `OpenMultipleDocuments`. `ApkAnalyzer` validates `PackageInfoFlags`, `SigningInfo` SHA-256 digests, ABIs, and split completeness before `ApkImporter` stores read-only APKs under `files/virtual/guests/<virtualPackageId>/apk/` and commits to Room.
2. **Session Boot**: `VirtualRuntimeManager.launchInstance()` selects the assigned slot (`Host`, `:guest0`, or `:guest1`), prepares native `.so` libraries via `AbiNativeResolver`, builds an isolated `DexClassLoader(bootClassLoader)`, loads Guest `Resources` via `PackageManager.getResourcesForApplication` / `ResourcesLoader`, wraps `GuestContextWrapper`, instantiates Guest `Application` via `Instrumentation.newApplication` + `callApplicationOnCreate`, and mounts Guest `ContentProvider`s via `ContentResolver.wrap(CompositeGuestContentProvider)`.
3. **Activity Hosting**: `BaseGuestStubActivity` binds Guest `Activity` via `ActivityLifecycleAdapter` (setting `mParent = stubActivity` so `startActivityFromChild` and `finishFromChild` route cleanly through public SDK methods) and wraps lifecycle calls in a crash boundary logging exceptions to Room.
