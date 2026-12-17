# JVirtu — Android 13 Application Virtualization Engine

**Application Name:** `JVirtu`  
**Application ID:** `com.jvirtu.virtual`  
**Target OS:** Android 13 (API 33)  
**Target Device:** Realme `RMX315` (actual model/ABI verified at runtime via Device Diagnostics)  
**Distribution:** Personal sideload debug APK (`assembleDebug`)

## Purpose
JVirtu is a custom Android 13 application virtualization Host that imports standalone single or split APKs through Android's Storage Access Framework (SAF), manages multiple logically isolated instances per Guest package, and runs Guest `Application`, `Activity`, `Service`, `BroadcastReceiver`, `ContentProvider`, `Resources`, and `WebView` components without installing clones through Android's system `PackageInstaller`.

## Key Modules & Capabilities
- **Host Application (`:app`)**: Jetpack Compose + Material 3 dark technical console with 10 functional views (Virtual Apps, Import APK, Guest Detail, Instance Manager, Runtime Monitor, Permission Center, Compatibility Report, Logs & Diagnostics, Backup & Restore, Settings).
- **Standalone Guest Fixture (`:guest-fixture`)**: Independent APK (`com.jvirtu.fixture.basic`) compiled separately and bundled as an exportable asset (`jvirtu_fixture_basic.apk`) so you can save it via SAF and re-import it on your physical device without ADB.
- **Logical Multi-Instance Storage**: Separate `files/virtual/instances/<instanceId>/` directories with isolated `InstanceSharedPreferences` XML stores, `filesDir`, `cacheDir`, and SQLite databases.
- **Hybrid Stub Execution**: `StubActivityHost0` (main process) plus `:guest0` and `:guest1` secondary processes (`StubActivityGuest0`, `StubActivityGuest1`) with per-process `WebView.setDataDirectorySuffix()`.

## Build Requirements
- Gradle `9.3.1`, AGP `9.1.1`, Kotlin `2.4.21`, Temurin JDK `21`, `compileSdk 36.1`, `minSdk 33`, `targetSdk 33`.
- Build commands:
  - Fixture APK: `./gradlew :guest-fixture:assembleDebug`
  - Host APK: `./gradlew :app:assembleDebug`
  - Local JVM & Robolectric Tests: `./gradlew :app:testDebugUnitTest`

## Honest Compatibility Limits
JVirtu runs without root, without `VMRuntime.setHiddenApiExemptions`, and without signature/UID spoofing. All instances run under JVirtu's Linux UID (`com.jvirtu.virtual`). Play Integrity, DRM, banking apps, anti-cheat games, privileged system permissions, and native C/C++ hardcoded `/data/data/<guestPkg>` paths are not supported. See `docs/SECURITY_LIMITATIONS.md` and `docs/COMPATIBILITY_MATRIX.md`.
