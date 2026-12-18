# JVirtu Android 13 Compatibility Matrix

All statuses follow JVirtu's honest reporting policy (`WORKING`, `PARTIAL`, `HOST-MEDIATED`, `EXPERIMENTAL`, `UNSUPPORTED`, `NOT TESTED`, `BLOCKED`).

| Component / Capability | Status | Evidence & Notes | Known Limitations |
|---|---|---|---|
| **SAF Single & Split APK Import** | `WORKING` (JVM unit tested) | Parses AXML, signer SHA-256, split matching, conflict rules | Installed third-party apps with protected permissions require SAF export |
| **Multi-Instance Logical Storage** | `WORKING` (JVM unit tested) | Separate `files`, `shared_prefs`, `databases`, `cache`, `config` | Logical directory isolation only under Host UID |
| **Duplicate With Data & Backup ZIP v1** | `WORKING` (JVM unit tested) | Atomic staging, SHA-256 verification, ZIP-slip rejection | Does not extract private `/data/data` of external OS-installed apps |
| **Guest Application & Activity Lifecycle** | `EXPERIMENTAL` | `HostAppComponentFactory` + `VirtualActivityAdapter` + Stub pool (`Standard`, `SingleTop`, `SingleTask1/2`, `Translucent`) | Uses guarded `Activity`/`ContextWrapper` reflection without hidden-API exemption; unverified on physical RMX315 |
| **Guest Resources & Themes** | `PARTIAL` | Public SDK `getResourcesForApplication(ApplicationInfo)` | Complex vendor overlays or custom dynamic resource tables may fail |
| **Native `.so` ABI Extractor** | `PARTIAL` | Selects matching 64/32-bit ABI, extracts safely to executable dir | Native code reading `/proc/self/cmdline`, `getuid()`, or APK paths sees Host; 32-bit `.so` fails inside 64-bit Host |
| **Guest Services (`Started` / `Bound`)** | `HOST-MEDIATED` | `VirtualServiceRouter` + `HostStubService` | Bound to Host process lifetime; no independent OS service priority |
| **Broadcast Receivers** | `HOST-MEDIATED` | `VirtualBroadcastRouter` supports dynamic receivers + manifest static actions | System protected broadcasts cannot be forged |
| **Content Providers** | `EXPERIMENTAL` | `VirtualProviderRouter` + `HostStubContentProvider` (`attachInfo`) | External OS apps cannot resolve arbitrary Guest authorities |
| **Permissions & AppOps** | `HOST-MEDIATED` | `PermissionBroker` tracks Host grants + per-instance JSON policies | Signature/privileged permissions (`INSTALL_PACKAGES`, `INJECT_EVENTS`, `INTERACT_ACROSS_USERS`, `WRITE_SECURE_SETTINGS`) are `UNSUPPORTED` |
| **Notifications & Channels** | `HOST-MEDIATED` | Unique channel ID + notification ID per `instanceId` | Displays under JVirtu Host icon; requires `POST_NOTIFICATIONS` on Android 13 |
| **Google Play Services / Integrity / DRM** | `PARTIAL` / `UNSUPPORTED` | Real `com.google.android.gms` presence check only | No spoofing/bypass; Play Integrity, banking, and DRM apps may reject JVirtu |
| **Realme RMX315 Android 13 Hardware** | `NOT TESTED` | Ready for sideloading via CI Release APK | Physical RMX315 execution has not yet occurred |
