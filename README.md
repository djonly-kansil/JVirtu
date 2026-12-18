# JVirtu — Non-Root Android 13 Application Virtualization Engine

**Application ID:** `com.jvirtu.vitual`  
**Target OS:** Android 13 (API 33) — Personal Sideload Engine  
**Language & UI:** Kotlin + Jetpack Compose (Material 3)

## Purpose
JVirtu is a Host application and custom in-process Android virtualization runtime designed to import standalone APK / split-APK sets via Storage Access Framework (SAF), maintain isolated per-instance data directories, and execute compatible Guest components without installing each clone through Android's system Package Manager.

## Core Capabilities
- **SAF APK & Split-APK Importer:** Parses binary `AndroidManifest.xml` (`AxmlManifestParser`), APK signing certificates (`SHA-256`), ABIs, splits (`requiredSplitTypes`, `usesSplits`), update/downgrade/signer-conflict checks, and best-effort visible app scanning.
- **Logical Multi-Instance Storage:** Separates `files/`, `shared_prefs/`, `databases/`, `cache/`, `code_cache/`, `no_backup/`, and `config/` per `instanceId`. Supports Create Empty Instance, Duplicate With Data, Rename, Badge Color, Clear Cache, Clear Data, and Backup/Restore ZIP v1.
- **Multi-Stub Activity & Lifecycle Virtualization:** `HostAppComponentFactory` (Public SDK API 28+) swaps declared Stub Activities (`StubActivityStandard`, `StubActivitySingleTop`, `StubActivitySingleTask1/2`, `StubActivityTranslucent`) for Guest Activity classes before `Activity.attach()`, paired with isolated `VirtualActivityAdapter` (`onActivityPreCreated`), `VirtualInstrumentation`, `VirtualGuestContext`, and `TaskStackManager`.
- **Native ABI Resolver & Component Routers:** Safe `.so` extraction matching host process bitness (`arm64-v8a` / `armeabi-v7a`), plus `VirtualServiceRouter`, `VirtualBroadcastRouter`, and `VirtualProviderRouter`.
- **Permission Center, Probes & Diagnostics:** Real Host permission auditing, per-instance logical policy switches, Host-mediated per-instance notifications, Performance/Balanced/Battery Saving runtime limits, and exportable diagnostics ZIPs (excluding Guest private files/DBs/APKs).

## Security & Compatibility Notice
JVirtu runs in-process without root or system privileges. Guest code executes under **Host UID** (`Process.myUid()`). Folder separation isolates storage paths logically and is **not** equivalent to Android OS multi-user UID/SELinux sandboxing. Never import or launch untrusted APKs.

See `docs/ARCHITECTURE.md`, `docs/COMPATIBILITY_MATRIX.md`, `docs/SECURITY_LIMITATIONS.md`, `docs/DEVICE_TEST_GUIDE.md`, and `docs/BUILD_REPORT.md` for full details.
