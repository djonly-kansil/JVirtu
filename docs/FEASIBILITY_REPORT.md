# JVirtu — Stage 0 Feasibility Report & Repository Audit

**Document:** `docs/FEASIBILITY_REPORT.md`  
**Stage:** Stage 0 — Repository Audit & Device/Platform Feasibility  
**Target Device:** Realme (reported model `RMX315` — unverified until runtime Device Diagnostics)  
**Target OS:** Android 13 (API 33)  
**Host Identity:** `JVirtu` (`applicationId = "com.jvirtu.virtual"`, `namespace = "com.example"`)  
**Gate Decision:** **`LIMITED GO`** (proceed to Stage 1 PoC runtime & Guest Fixture empirical validation)

---

## 1. Repository & Toolchain Audit

### 1.1 Current Project Structure
The repository is a single-module Android Jetpack Compose application (`:app`) using Gradle Kotlin DSL and a centralized version catalog (`gradle/libs.versions.toml`):

- Root configuration: `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `metadata.json`, `.env.example`
- App module (`:app`): `app/build.gradle.kts`, `app/proguard-rules.pro`, `app/src/main/AndroidManifest.xml`
- Source (`com.example`): `MainActivity.kt`, `ui/theme/{Color,Theme,Type}.kt`
- Tests: `app/src/test/java/com/example/{ExampleUnitTest,ExampleRobolectricTest}.kt`, `app/src/androidTest/java/com/example/ExampleInstrumentedTest.kt`
- GitHub Actions workflow: `.github/workflows/build-apk.yml` is **not present** in this repository.

### 1.2 Identity Alignment
Per user confirmation:
- `APP_DISPLAY_NAME`: `JVirtu` (updated in `metadata.json`, `app/src/main/res/values/strings.xml`, and `settings.gradle.kts`).
- `APPLICATION_ID`: `com.jvirtu.virtual` (updated in `app/build.gradle.kts`).
- `NAMESPACE`: retained as `com.example` so `R` class generation and existing directory structure remain intact without breaking template build wiring.

### 1.3 Toolchain Audit: Actual Repository vs. Master Prompt §18 Assumptions
No toolchain plugin/compiler versions were silently upgraded; all verified container toolchain versions are preserved to prevent compatibility breakage:

| Component | Master Prompt §18 Assumption | Actual Repository / Environment | Stage 0 Action |
|---|---|---|---|
| Gradle | `9.9.4` | `9.3.1` (`gradle-wrapper.properties`) | Preserved `9.3.1` |
| Android Gradle Plugin | `9.5.3` | `9.1.1` (built-in Kotlin support) | Preserved `9.1.1` |
| Kotlin / Compose Plugin | `2.5.0` | `2.4.21` (Gradle embedded Kotlin `2.2.21`) | Preserved `2.4.21` |
| JDK | `25` | Temurin `21.0.13.1` (`amd64`) | Preserved JDK 21 |
| Jetpack Compose BOM | `2026.12.00` | `2024.09.00` | Preserved `2024.09.00` |
| `compileSdk` | `37.1` | `36.1` (`release(36) { minorApiLevel = 1 }`) | Preserved `36.1` |
| `minSdk` / `targetSdk` | `33` / `33` | Template had `24` / `36` | **Updated to `33` / `33`** |
| GitHub Workflow | `.github/workflows/build-apk.yml` | Not present in workspace | Not created; local `./gradlew assembleDebug` verified |
| Signing | Debug-signed (`assembleDebug`) | `debugConfig` (`debug.keystore`) | Unmodified; debug-signed only |

> **Note:** Setting `minSdk = 33` and `targetSdk = 33` aligns runtime behavior (hidden API enforcement, `PackageInfoFlags`, `PendingIntent` mutability, Android 13 receiver/notification rules) directly with the Android 13 target while retaining `compileSdk = 36.1` and verified toolchain compatibility.

---

## 2. Technical Analysis of Android 13 (API 33) Virtualization Without Root

### 2.1 Fundamental Execution Boundary
An unprivileged user-space Android app on Android 13 cannot obtain root, `system` UID, `INSTALL_PACKAGES`, or kernel/SELinux namespace isolation. Any Guest APK loaded inside `JVirtu` runs under:
- **Host Linux UID** (`Process.myUid()` belonging to `com.jvirtu.virtual`)
- **Host SELinux context** (`untrusted_app_33`)
- **Host Binder calling identity** (`Binder.getCallingUid()`, `Binder.getCallingPid()`)
- **Host process(es)** (primary process or declared `:guestN` secondary processes in `JVirtu`'s `AndroidManifest.xml`)

Hidden API enforcement is active for `targetSdk = 33`. Pursuant to Master Prompt §3.2, `JVirtu` **will NOT use** `VMRuntime.setHiddenApiExemptions`, hidden-API restriction bypasses, UID spoofing, Accessibility injection, or root/Shizuku workarounds.

### 2.2 Component-by-Component Feasibility Assessment

| Subsystem | Proposed Mechanism | API Classification | Android 13 Feasibility | Honest Limitations |
|---|---|---|---|---|
| **APK Parsing & Verification** | `PackageManager.getPackageArchiveInfo` (`PackageInfoFlags`), `SigningInfo`, `ZipFile` ABI/split scan | **Public SDK** | `VIABLE` | Reads manifest, version, components, certificates, native `.so` entries, and split metadata without installing. |
| **DEX / Class Loading** | `DexClassLoader` per Guest/instance with `bootClassLoader` parent | **Public SDK** | `VIABLE` | Must isolate parent from Host's AndroidX/Compose classes to prevent `LinkageError` / version conflicts. |
| **Guest Storage** | `GuestContextWrapper` mapping `filesDir`, `cacheDir`, `getDatabasePath`, `getSharedPreferences`, `openFileOutput` to `files/virtual/instances/<id>/...` | **Public SDK** | `VIABLE` (Java/Kotlin) | Logical folder isolation only (not OS UID sandbox). Native C/C++ `fopen("/data/data/<guestPkg>/...")` is **not** redirected without libc hooks (`UNSUPPORTED` in base engine). |
| **Guest Resources** | `PackageManager.getResourcesForApplication(appInfo)` & `ResourcesLoader` / `ResourcesProvider.loadFromApk` (API 30+) | **Public SDK** | `VIABLE` | Supports strings, drawables, layouts, colors, dimensions, split APKs. System/framework theme inheritance on `StubActivity` requires careful `Theme` wrapping. |
| **Guest `Application`** | `Instrumentation.newApplication(cl, className, guestContext)` + `callApplicationOnCreate(app)` | **Public SDK** | `VIABLE` | Constructs custom `Application` and invokes `attach()` + `onCreate()` cleanly via public `Instrumentation` APIs. `AppComponentFactory` must be checked per APK. |
| **Guest `Activity` Routing** | Declared Host `StubActivity` slots + `ActivityLifecycleAdapter` | **Hybrid (Public Stub + Isolated Non-SDK Reflection)** | `EXPERIMENTAL` — **Must prove in Stage 1** | Calling `Activity.attach(...)` or hooking `ActivityThread.mInstrumentation` / `execStartActivity` touches `@UnsupportedAppUsage` internals. `targetSdk = 33` blocks `max-target-o`/`blocked` members. Stage 1 PoC must prove which attachment/delegation path works on API 33 without exemptions. |
| **`PackageManager` Facade** | `VirtualPackageManager` via `GuestContextWrapper.getPackageManager()` | **Public SDK wrapper** | `PARTIAL / HOST-MEDIATED` | Intercepts calls made through Guest `Context`. Cannot intercept direct `IPackageManager` Binder calls or GMS remote process UID verification. |
| **Native Libraries (`.so`)** | ABI matching against `Build.SUPPORTED_ABIS`, extraction to `guests/<id>/native/<abi>/`, `DexClassLoader` `librarySearchPath` | **Public SDK** | `PARTIAL` | Works for standard JNI libraries without hardcoded `/data/data/<pkg>` paths or anti-tamper UID/signature checks. |
| **Services & Receivers** | Host `StubService` proxy & Host-side `VirtualBroadcastDispatcher` | **HOST-MEDIATED** | `PARTIAL` | System never registers Guest manifest services/static receivers. Host owns foreground notifications and Android background limits. |
| **ContentProviders** | Host-routed `GuestContentResolver` for intra-instance authorities | **HOST-MEDIATED / EXPERIMENTAL** | `PARTIAL` | External apps cannot query Guest providers. Early `LoadedApk` provider bootstrap is not automatic. |
| **Permissions & AppOps** | Host real permissions + per-instance logical policy broker | **HOST-MEDIATED** | `PARTIAL` | Clones cannot hold independent OS permissions. Signature/privileged permissions are `UNSUPPORTED`. |
| **WebView** | `WebView.setDataDirectorySuffix()` | **Public SDK** | `PARTIAL` | Can only be called **once per process** before WebView init. Multiple concurrent instances need separate `:guestN` processes for separate cookie/data dirs. |
| **GMS / Play Integrity / DRM / Banking / Anti-Cheat** | Real device GMS only; zero spoofing | **External / System UID-bound** | `UNSUPPORTED` (for sig/UID-checked APIs) | Fails legitimately when GMS checks caller package signature against `Binder.getCallingUid()`. No bypasses will be implemented. |

---

## 3. Evaluation of Implementation Candidates (§3.2)

1. **`DexClassLoader` / `PathClassLoader`**: **ACCEPTED** — Public SDK; use `bootClassLoader` parent (`ClassLoader.getSystemClassLoader().parent`) to isolate Guest dependencies from Host libraries, and mark copied APK files read-only.
2. **Host `StubActivity` Slots**: **ACCEPTED** — Declare standard/singleTop/singleTask stub activities (plus optional `:guest0` / `:guest1` process stubs later) in Host `AndroidManifest.xml` mapped via `(instanceId, componentName)`.
3. **`Instrumentation` & `Activity` Attachment**: **ACCEPTED AS ISOLATED ADAPTER (`ActivityLifecycleAdapter`)** — `Instrumentation.newApplication` and `callApplicationOnCreate` are public SDK. Guest `Activity` instantiation + attachment (`newActivity` + `Activity.attach` / window & token delegation vs `ActivityThread.mInstrumentation` hook) requires empirical verification in Stage 1 on API 33 without hidden-API exemptions. If `Activity.attach` or `mInstrumentation` is blocked on API 33 / Realme UI, the adapter can be swapped or disabled without corrupting the rest of the engine.
4. **`ContextWrapper` / `PackageManager` Facade**: **ACCEPTED** — `GuestContextWrapper` redirects storage, `Resources`, `ClassLoader`, `PackageName`, and `PackageManager` queries via public SDK `ContextWrapper` overrides.
5. **Resource Loading (`ResourcesLoader` / `getResourcesForApplication`)**: **ACCEPTED** — Prioritizes public SDK (`PackageManager.getResourcesForApplication` + `ResourcesProvider.loadFromApk` for Android 11+/13) over hidden `AssetManager.addAssetPath`.
6. **ClassLoader & Native Library Redirection**: **ACCEPTED** — `DexClassLoader(dexPath, optimizedDir, nativeLibDir, isolatedParent)`.
7. **Virtual Component Registry**: **ACCEPTED** — Room-backed `VirtualPackageRegistry` and `InstanceRegistry` mapping components without touching system `PackageManager`.
8. **Binder / System Service Interception**: **DEFERRED / NOT FOUNDATION** — Dynamic Java proxies on Binder stubs cannot alter kernel UID, SELinux identity, or `Binder.getCallingUid()`. Not used as core foundation; only evaluated later if strictly proven necessary for specific public-wrapper gaps.

---

## 4. Android 13 & Realme RMX315 Risk Profile

1. **Unverified Device Hardware/ABI (`RMX315`)**: Model identifier `RMX315` must not be assumed `arm64-v8a`-only or specific RAM tier. Stage 1/2 Device Diagnostics will query `Build.MODEL`, `Build.MANUFACTURER`, `Build.SUPPORTED_ABIS`, process ABI, memory, and storage at runtime.
2. **ColorOS / Realme UI OEM Behavior (Android 13)**:
   - Aggressive background process freezing/killing ("App Quick Freeze" / battery optimization) may terminate idle Host/stub processes.
   - Potential OEM customizations in `ActivityThread` / `ActivityTaskManager` could break fragile reflection offsets — another reason to isolate non-SDK reflection inside `ActivityLifecycleAdapter` and test on physical `RMX315`.
3. **Android 13 Specific Enforcement**:
   - Hidden-API greylist/blacklist enforcement for `targetSdk = 33`.
   - `POST_NOTIFICATIONS` runtime permission required for Host-mediated notifications.
   - `RECEIVER_EXPORTED` / `RECEIVER_NOT_EXPORTED` awareness for dynamic broadcast receivers.
   - `PendingIntent` requires `FLAG_IMMUTABLE` or `FLAG_MUTABLE`.
   - Package visibility queries require `<queries>` or SAF rather than assuming broad visibility.

---

## 5. Minimum Guest Fixture Design (Stage 1 Target)

To pass the Stage 1 Proof-of-Concept without UI bloat or fake mocks, a completely separate standalone APK project (`:guest-fixture`, **not** linked as a dependency of `:app`) will be built into an independent `.apk` and imported into `JVirtu` via SAF (`ACTION_OPEN_DOCUMENT`):

### Fixture Components (`com.jvirtu.fixture.basic`)
1. **`FixtureApplication : android.app.Application`**
   - Records `onCreate()` lifecycle timestamp and tests `getFilesDir()` / `getPackageName()` inside `Application.onCreate()`.
2. **`FixtureMainActivity : android.app.Activity`**
   - Displays Guest string (`R.string.fixture_title`) and Guest drawable (`R.drawable.ic_fixture_badge`) loaded from the fixture APK.
   - Displays live Context/Runtime diagnostics as seen by Guest (`packageName`, `filesDir`, `sharedPrefs` path, `databasePath`, `classLoader`).
   - Interactive **SharedPreferences Counter** button (increments & persists counter).
   - Interactive **Internal File Read/Write** button (writes/reads `fixture_note.txt` in `filesDir`).
   - Interactive **SQLite DB Read/Write** button (`SQLiteOpenHelper` table `fixture_items`).
   - Button to launch **`FixtureSecondActivity`** via explicit `Intent` with extras.
3. **`FixtureSecondActivity : android.app.Activity`**
   - Displays Guest string resource and received `Intent` extra.
   - Supports system Back navigation and `finish()` back to `FixtureMainActivity`.

### Stage 1 Pass Criteria
The PoC passes only if `JVirtu`:
- Imports the standalone fixture APK via SAF without installing it in Android `PackageManager`.
- Reads its metadata, signing digest, and ABI.
- Instantiates `FixtureApplication` and launches `FixtureMainActivity` inside a Host `StubActivity` with real touch interaction, navigation to `FixtureSecondActivity`, Back navigation, Guest resource rendering, and persistent `SharedPreferences` + internal file + SQLite storage across two separate instances (`Instance A` != `Instance B`).

---

## 6. Stage 0 Gate Decision: `LIMITED GO`

- **Decision:** **`LIMITED GO`**
- **Rationale:** Core APK parsing, SAF import, `DexClassLoader`, public-SDK resource loading, `Instrumentation.newApplication`, logical per-instance storage isolation, and native `.so` extraction are feasible on Android 13 without root or hidden-API exemptions. Full unmodified `Activity` hosting (`StubActivity` -> Guest `Activity`) depends on an isolated `ActivityLifecycleAdapter` whose exact Android 13 / Realme UI behavior **must be empirically proven in Stage 1** using the standalone Guest Fixture APK before building the full engine or UI.
- **Stop Condition:** If Stage 1 proves that no stable `Activity` attachment/delegation path works on Android 13 (`targetSdk = 33`) without prohibited hidden-API exemptions, Stage 1 must stop and re-evaluate `NO-GO` or architectural alternatives.
