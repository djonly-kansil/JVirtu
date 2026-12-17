# JVirtu Build Report

## Toolchain Configuration (Verified in Repository)
- **Gradle:** `9.3.1`
- **Android Gradle Plugin:** `9.1.1` (built-in Kotlin support)
- **Kotlin / Compose Compiler Plugin:** `2.4.21`
- **JDK:** Temurin `21.0.13.1`
- **Jetpack Compose BOM:** `2024.09.00`
- **SDK Levels:** `compileSdk = 36.1`, `minSdk = 33`, `targetSdk = 33` (Android 13 runtime target)
- **Signing:** Debug-signed (`debugConfig` using `debug.keystore`). **Not release-signed.**
- **GitHub Actions Workflow:** `.github/workflows/build-apk.yml` is not present in this repository.

## Build Commands & Artifacts
1. Standalone Guest Fixture APK:
   - Command: `./gradlew :guest-fixture:assembleDebug`
   - Output: `guest-fixture/build/outputs/apk/debug/guest-fixture-debug.apk` (packaged into `app/src/main/assets/fixtures/jvirtu_fixture_basic.apk` for SAF export).
2. JVirtu Host APK:
   - Command: `./gradlew :app:assembleDebug` / `compile_applet`
   - Output: `app/build/outputs/apk/debug/app-debug.apk` (debug-signed).
3. Unit & Robolectric Tests (SDK 33):
   - Command: `./gradlew :app:testDebugUnitTest`
