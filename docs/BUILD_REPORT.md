# JVirtu Build & Signing Report

## Application Identity
- **App Name:** `JVirtu` (`app/src/main/res/values/strings.xml`, `settings.gradle.kts`, `metadata.json`)
- **Application ID:** `com.jvirtu.virtual` (`app/build.gradle.kts`)
- **Code Namespace:** `com.example` (kept per project directory structure)

## GitHub Actions Workflow (`.github/workflows/build-apk.yml`)
- **Runner:** `ubuntu-26.04`
- **JDK:** Temurin JDK 25 (`actions/setup-java@v6`)
- **Gradle:** `9.9.4` (`gradle/actions/setup-gradle@v6`, no wrapper)
- **Offline Tests Run in CI:** `:app:testDebugUnitTest` (`ExampleUnitTest`, `Stage1CoreUnitTest`, `Stage2RuntimeUnitTest`, `Stage3ImporterUnitTest`, `Stage4To13UnitTest`)
- **Build Command:** `gradle :app:assembleRelease`
- **Keystore & Signing:** Decodes GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `ALIAS`, `PASSWORD`) into `${RUNNER_TEMP}/release-keystore.jks` exclusively for signing `:app:assembleRelease`, then cleans up the temporary keystore file and uploads `app/build/outputs/apk/release/*.apk` as `jvirtu-release-apk`. No secret values are ever printed.

## Local Container Build Note
- The local AI Studio build environment verifies `:guestfixture:assembleDebug` -> `assets/fixtures/guest_fixture_poc.apk`, `:app:compileDebugKotlin` / `:app:assembleDebug` (`compile_applet`), and all offline JVM unit tests via `./gradlew :app:testDebugUnitTest`.
- Note: `ExampleRobolectricTest` requires downloading `android-all` from Maven Central (unavailable offline in the build container) and is excluded from the offline test invocation.
- `:app:assembleRelease` signed with the repository's personal keystore runs on GitHub Actions where the 4 GitHub Secrets are configured.
