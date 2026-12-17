# JVirtu Build Report

## Toolchain Configuration
- **Local Verified Container Toolchain:** Gradle `9.3.1`, AGP `9.1.1` (built-in Kotlin support), Kotlin `2.4.21`, Temurin JDK `21.0.13.1`, Jetpack Compose BOM `2024.09.00`, `compileSdk = 36.1`, `minSdk = 33`, `targetSdk = 33`.
- **GitHub Actions CI Workflow (`.github/workflows/build-apk.yml`):**
  - Runner: `ubuntu-26.04`
  - Checkout: `actions/checkout@v7`
  - Java: `actions/setup-java@v6` (Temurin JDK `25`)
  - Gradle: `gradle/actions/setup-gradle@v6` (Gradle `9.9.4`)
  - Build commands: `gradle :guest-fixture:assembleDebug` -> asset copy -> `gradle assembleDebug` -> `gradle :app:testDebugUnitTest`, plus optional release signing (`:guest-fixture:assembleRelease` + `:app:assembleRelease`) when `ALIAS`, `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, and `PASSWORD` repository secrets are configured.
  - Artifact upload: `actions/upload-artifact@v7` (`jvirtu-debug-apks` and `jvirtu-release-apks`)
- **Signing:** Local builds (`compile_applet` / `assembleDebug`) are **debug-signed** (`debugConfig` using `debug.keystore`, decoded from `debug.keystore.base64` or generated on-the-fly via `keytool` in CI when absent). CI **release** builds (`jvirtu-release-apks`) are signed using the configured GitHub Repository Secrets (`ALIAS`, `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `PASSWORD`).

## Build Commands & Artifacts
1. Standalone Guest Fixture APK:
   - Command: `./gradlew :guest-fixture:assembleDebug` (CI: `gradle :guest-fixture:assembleDebug`)
   - Output: `guest-fixture/build/outputs/apk/debug/guest-fixture-debug.apk` (also copied to `app/src/main/assets/fixtures/jvirtu_fixture_basic.apk` for SAF export).
2. JVirtu Host APK:
   - Command: `./gradlew :app:assembleDebug` / `compile_applet` (CI: `gradle assembleDebug`)
   - Output: `app/build/outputs/apk/debug/app-debug.apk` (debug-signed).
3. Unit & Robolectric Tests (SDK 33):
   - Command: `./gradlew :app:testDebugUnitTest` (CI: `gradle :app:testDebugUnitTest`)
