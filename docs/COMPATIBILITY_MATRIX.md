# JVirtu Compatibility Matrix (Android 13 / API 33)

| Subsystem | Status | Implementation Mechanism | Verified Scope & Limits |
|---|---|---|---|
| SAF Single/Split APK Import & Verification | `WORKING` | `OpenMultipleDocuments` + `PackageInfoFlags` + `SigningInfo` SHA-256 + `ZipFile` ABI scan | Blocks certificate mismatch on update; requires required splits. |
| Guest DEX ClassLoading | `WORKING` | Read-only APK `DexClassLoader` with `bootClassLoader` parent | Avoids Host AndroidX class collisions. |
| Instance Storage, SharedPrefs & SQLite | `WORKING` | `GuestContextWrapper` + `InstanceSharedPreferences` XML + `databasesDir` | Logical folder separation; verified across 2+ instances in Robolectric. Native libc hardcoded paths `UNSUPPORTED`. |
| Guest Resources & Theme Loading | `PARTIAL` | `PackageManager.getResourcesForApplication` + `ResourcesLoader` fallback | Handles strings/drawables/layouts; complex AppCompat/Material3 themes vary. |
| Guest Application Lifecycle | `PARTIAL` | `Instrumentation.newApplication` + `callApplicationOnCreate` | Custom `AppComponentFactory` or early provider order can differ from OS zygote. |
| Guest Activity & Back Stack | `EXPERIMENTAL` | `StubActivityHost0/:guest0/:guest1` + `ActivityLifecycleAdapter` + `startActivityFromChild` | Uses isolated reflection without hidden-API exemption; physical RMX315 verification pending. |
| `PackageManager` Facade | `HOST-MEDIATED` | `VirtualPackageManager` via `GuestContextWrapper.getPackageManager()` | Binder callers still see `com.jvirtu.virtual`. |
| Services & BroadcastReceivers | `HOST-MEDIATED` | `VirtualServiceManager` + `HostProxyService` + `VirtualBroadcastDispatcher` | Not registered in OS manifest; subject to Android 13 background limits. |
| ContentProviders | `EXPERIMENTAL` | `ContentResolver.wrap(CompositeGuestContentProvider)` | Intra-instance authorities only; external apps cannot query Guest providers. |
| Native `.so` Extraction & ABI Matching | `PARTIAL` / `NOT TESTED` | `AbiNativeResolver` against `Build.SUPPORTED_ABIS` | Extraction tested; real `.so` JNI execution on RMX315 `NOT TESTED`. |
| Notifications | `HOST-MEDIATED` | Per-instance notification channels & `PendingIntent` namespacing | Requires Host `POST_NOTIFICATIONS` grant on Android 13. |
| WebView Isolation | `PARTIAL` | `WebView.setDataDirectorySuffix()` per `:guest0` / `:guest1` process | Isolated per process slot (`host_main`, `:guest0`, `:guest1`). |
| OS UID Sandbox & Independent Permissions | `UNSUPPORTED` | Single Host UID + logical `PermissionBroker` | Privileged/signature permissions unavailable. |
| GMS Play Integrity, DRM, Banking, Anti-Cheat | `UNSUPPORTED` | Real device GMS availability probe only (zero spoofing) | Apps verifying signature/UID via GMS legitimately fail. |
