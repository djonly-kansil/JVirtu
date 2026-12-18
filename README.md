# JVirtu — Non-Root Android 13 Application Virtualization Engine

**Application ID:** `com.jvirtu.virtual`  
**Code Namespace:** `com.example`  
**Target OS:** Android 13 (API 33) — Personal Sideload Engine (`minSdk = 24`, `compileSdk = 36.1`)  
**Tech Stack:** Kotlin, Jetpack Compose (Material Design 3), Gradle Kotlin DSL, `apksig`

---

## Ringkasan / Overview

**JVirtu** adalah aplikasi Host dan runtime virtualisasi Android *in-process* (non-root) untuk mengimpor file APK standalone maupun split-APK melalui **Storage Access Framework (SAF)**, mengelola penyimpanan multi-instance yang terpisah secara logis, serta menjalankan komponen aplikasi Guest (`Application`, `Activity`, `Service`, `BroadcastReceiver`, `ContentProvider`) tanpa memasang masing-masing clone ke Android Package Manager sistem.

---

## Fitur Utama

### 1. SAF APK & Split-APK Importer (`com.example.registry`)
- Parsing binary `AndroidManifest.xml` (`AxmlManifestParser`) untuk mengekstrak metadata paket, `application`, `appComponentFactory`, `launchMode`, komponen (`<activity>`, `<service>`, `<receiver>`, `<provider>`), dan `MAIN/LAUNCHER`.
- Verifikasi sertifikat penandatangan (`SHA-256` via `ApkSignatureVerifier` & `apksig`), kompatibilitas SDK, pencocokan ABI, validasi split APK (`requiredSplitTypes`, `usesSplits`), serta deteksi konflik update/downgrade/signer.
- Pemindaian best-effort aplikasi terpasang (`InstalledAppScanner`) dan ekspor APK uji bawaan (`guest_fixture_poc.apk` dari modul `:guestfixture`).

### 2. Multi-Instance Logical Storage & Backup (`com.example.storage`)
- Pemisahan direktori logis per slot clone (`0`, `1`, `2`, ...) ala DualSpace baik di sandbox internal (`files/virtual/<slotIndex>/<packageName>/`) maupun di penyimpanan eksternal (`/Android/data/com.jvirtu.virtual/virtual/<slotIndex>/<packageName>/{files, cache, media}` serta `sdcard/Android/obb/<packageName>/`) dengan proteksi path-traversal.
- Operasi manajemen instance: **Create Empty Instance**, **Duplicate With Data**, **Rename**, **Badge Color**, **Clear Cache**, **Clear Data**, dan perhitungan ukuran penyimpanan.
- **Backup & Restore ZIP v1** (`BackupRestoreManager`) dengan `backup_manifest.json`, verifikasi checksum `SHA-256`, validasi signer, ZIP-slip guard, dan pemulihan atomik.

### 3. In-Process Runtime & Multi-Stub Virtualization (`com.example.runtime`)
- **Multi-Stub Activity Pool:** `HostAppComponentFactory` (Public SDK API 28+) menukar `StubActivityStandard/2`, `StubActivitySingleTop/2`, `StubActivitySingleTask1..4`, dan `StubActivityTranslucent` secara deterministik per `slotIndex` sebelum `Activity.attach()`.
- **Lifecycle & Context Adapter:** `VirtualActivityAdapter` (`onActivityPreCreated`), `VirtualInstrumentation`, `VirtualGuestContext` (mengalihkan penyimpanan internal, eksternal, OBB, serta `PackageManager`), `GuestApplicationFactory`, `GuestClassLoaderFactory`, `GuestResourceLoader`, dan `TaskStackManager`.
- **Native ABI Extractor:** `NativeLibraryManager` mengekstrak `.so` yang sesuai arsitektur proses aktif (`arm64-v8a` / `armeabi-v7a`).
- **Component Routers:** `VirtualServiceRouter` (`HostStubService`), `VirtualBroadcastRouter`, dan `VirtualProviderRouter` (`HostStubContentProvider`).
- **Performance & Crash Boundary:** `PerformanceManager` (`PERFORMANCE`, `BALANCED`, `BATTERY_SAVING`) dan `CrashBoundary` untuk pencatatan crash per instance.

### 4. Host Dashboard, Permissions & Diagnostics (`com.example.ui`, `compat`, `diagnostics`)
Antarmuka Jetpack Compose dengan 4 tab utama (adaptif `NavigationBar` / `NavigationRail`):
- **Apps:** Impor APK/Splits (SAF), simpan fixture APK, daftar paket & instance, launch/restart/stop, duplikasi, dan status `NOT IN OS PM`.
- **Runtime:** Telemetri perangkat & proses Host, sesi aktif, mode performa, probe jaringan/hardware/GMS, serta *Compatibility Matrix*.
- **Permissions:** Audit izin Host nyata, kebijakan izin logis per-instance (`PermissionBroker`), izin `POST_NOTIFICATIONS` (Android 13), dan notifikasi Host-mediated per instance.
- **Backup & Logs:** Backup/restore ZIP per instance, log runtime terstruktur (`RuntimeLogStore`), dan ekspor paket diagnostik ZIP (`device_profile.txt` + `runtime_logs.txt`).

---

## Struktur Proyek

```text
.
├── .github/workflows/
│   └── build-apk.yml              # CI build, offline unit tests, & release APK signing
├── app/
│   ├── build.gradle.kts           # Konfigurasi app Host (:guestfixture otomatis dibundel ke assets)
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   └── java/com/example/
│       │       ├── MainActivity.kt
│       │       ├── HostApplication.kt
│       │       ├── PocViewModel.kt
│       │       ├── registry/      # AXML parser, APK inspector, validator, repository
│       │       ├── storage/       # VirtualStorageManager, VirtualSharedPreferences, BackupRestoreManager
│       │       ├── runtime/       # AppComponentFactory, ClassLoader, Stubs, Routers, CrashBoundary
│       │       ├── compat/        # VirtualPackageManagerFacade, PermissionBroker, PlatformProbes
│       │       ├── diagnostics/   # DeviceProfileReader, RuntimeLogStore
│       │       └── ui/            # Screens, dialogs, dan Material 3 theme
│       └── test/java/com/example/ # Unit tests (ExampleUnitTest, Stage1..Stage4To13UnitTest, dll.)
├── guestfixture/                  # Modul APK Guest PoC terpisah (com.jvirtu.fixture.poc)
├── docs/                          # Dokumentasi teknis lengkap
│   ├── ARCHITECTURE.md
│   ├── BUILD_REPORT.md
│   ├── COMPATIBILITY_MATRIX.md
│   ├── DEVICE_TEST_GUIDE.md
│   ├── FEASIBILITY_REPORT.md
│   └── SECURITY_LIMITATIONS.md
├── gradle/
│   └── libs.versions.toml
├── build.gradle.kts
├── settings.gradle.kts
└── .env.example
```

---

## Build, Pengujian, & Signing

### Build Lokal
1. Jika menggunakan variabel lingkungan / API key, siapkan `.env` dari `.env.example` (atau panel Secrets).
2. Task `:app` secara otomatis mem-build `:guestfixture:assembleDebug` dan menyalin hasilnya ke `assets/fixtures/guest_fixture_poc.apk`.

```bash
# Build Debug APK
./gradlew :app:assembleDebug

# Jalankan seluruh offline JVM unit test
./gradlew :app:testDebugUnitTest \
  --tests "com.example.ExampleUnitTest" \
  --tests "com.example.Stage1CoreUnitTest" \
  --tests "com.example.Stage2RuntimeUnitTest" \
  --tests "com.example.Stage3ImporterUnitTest" \
  --tests "com.example.Stage4To13UnitTest"
```

> **Catatan Robolectric:** `ExampleRobolectricTest` memerlukan unduhan artefak `android-all` dari Maven Central sehingga tidak dijalankan pada lingkungan build offline.

### CI Release Build (GitHub Actions)
Workflow `.github/workflows/build-apk.yml` menjalankan pengujian unit offline lalu mem-build `:app:assembleRelease` menggunakan Temurin JDK 25 dan Gradle `9.9.4`. Signing Release membutuhkan 4 **GitHub Repository Secrets**:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `ALIAS`
- `PASSWORD`

---

## Batasan Keamanan & Kompatibilitas

JVirtu berjalan **in-process tanpa akses root atau system privileges**:
- **Shared Host UID:** Seluruh kode Guest dieksekusi di bawah UID Linux milik Host (`Process.myUid()`). Pemisahan direktori bersifat logis pada lapisan `Context`, **bukan** sandbox multi-user OS/SELinux.
- **Kepercayaan APK:** Jangan mengimpor atau menjalankan APK yang tidak tepercaya karena kode DEX berjalan di VM yang sama dengan Host.
- **Layanan Sistem & Integritas:** Tidak ada bypass hidden API (`VMRuntime.setHiddenApiExemptions`), signature spoofing, atau bypass Play Integrity/DRM. Aplikasi perbankan, DRM, anti-cheat, atau izin signature/privileged tidak didukung.

---

## Dokumentasi Lanjutan

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — Batas arsitektur per layer dan alur peluncuran Guest.
- [`docs/COMPATIBILITY_MATRIX.md`](docs/COMPATIBILITY_MATRIX.md) — Status dukungan komponen Android 13 secara jujur.
- [`docs/SECURITY_LIMITATIONS.md`](docs/SECURITY_LIMITATIONS.md) — Model ancaman dan batasan isolasi non-root.
- [`docs/DEVICE_TEST_GUIDE.md`](docs/DEVICE_TEST_GUIDE.md) — Panduan verifikasi langsung di perangkat fisik Android 13.
- [`docs/BUILD_REPORT.md`](docs/BUILD_REPORT.md) — Detail toolchain, signing, dan workflow CI.
- [`docs/FEASIBILITY_REPORT.md`](docs/FEASIBILITY_REPORT.md) — Laporan kelayakan teknis Android 13 non-root.
