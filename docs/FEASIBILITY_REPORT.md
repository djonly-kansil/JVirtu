# FEASIBILITY REPORT — ANDROID 13 CUSTOM VIRTUALIZATION ENGINE

**Tanggal Audit:** 2026-12-17  
**Tahap:** Tahap 0 — Repository Audit & Device/Platform Feasibility  
**Target Perangkat:** Realme (dilaporkan `RMX315` — wajib diverifikasi saat runtime via `Build.*`), Android 13 (API 33), non-root, distribusi APK pribadi / sideload  
**Keputusan Feasibility Gate:** **LIMITED GO**

---

## 1. Ringkasan Eksekutif

Membangun custom Android application virtualization engine in-process pada **Android 13 (API 33)** tanpa akses root, system UID, atau bypass hidden API (`VMRuntime.setHiddenApiExemptions` dilarang sebagai fondasi) memiliki kelayakan **LIMITED GO**.

- **Yang Layak (Feasible):** Mengimpor APK eksternal melalui SAF, memverifikasi metadata/signature/ABI, memuat kode DEX melalui `DexClassLoader` terisolasi, mengarahkan direktori penyimpanan logis per-instance (`files`, `cache`, `shared_prefs`, `databases`), memuat resource Guest, serta menjalankan `Application` dan `Activity` Guest melalui mekanisme Host Stub + `AppComponentFactory` (API 28+ Public SDK) dan/atau adapter terbatas yang harus dibuktikan secara empiris pada Tahap 1.
- **Yang Terbatas / Eksperimental (Partial / Experimental):** Intersepsi `startActivity` pada APK pihak ketiga yang tidak dimodifikasi (memerlukan pembuktian akses `Instrumentation` / `ContextImpl` di Android 13 `targetSdk = 33` tanpa exemption), `Service` / `BroadcastReceiver` / `ContentProvider` (harus dimediasi oleh komponen stub Host), native `.so` JNI (bergantung pada linker namespace, ABI, dan asumsi path/UID di kode native), serta isolasi `WebView` multi-instance dalam satu proses.
- **Yang Tidak Layak / Dilarang oleh OS (Unsupported / Blocked):** UID kernel/Binder terpisah per Guest, SELinux domain terpisah, permission signature/privileged, bypass Play Integrity / DRM / anti-cheat / certificate pinning, jaminan background execution independen, serta akses langsung ke `/data/data/<package>` milik aplikasi lain.

---

## 2. Audit Repository & Identitas Aplikasi

### 2.1 Struktur Proyek Saat Ini

```text
.
├── .env.example
├── .gitignore
├── metadata.json
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── gradle/
│   ├── libs.versions.toml
│   └── wrapper/gradle-wrapper.properties
└── app/
    ├── .gitignore
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── java/com/example/MainActivity.kt
        │   ├── java/com/example/ui/theme/{Color,Theme,Type}.kt
        │   └── res/{drawable,mipmap-*,values,xml}/...
        ├── test/java/com/example/{ExampleUnitTest,ExampleRobolectricTest}.kt
        └── androidTest/java/com/example/ExampleInstrumentedTest.kt
```

### 2.2 Status Identitas Aplikasi (Section 0.1)

Nilai saat ini dipertahankan sesuai instruksi untuk tidak mengubah identitas tanpa persetujuan eksplisit:

| Properti | Lokasi | Nilai Saat Ini | Status |
| :--- | :--- | :--- | :--- |
| `namespace` | `app/build.gradle.kts` | `com.example` | Placeholder template (belum ditetapkan user) |
| `applicationId` | `app/build.gradle.kts` | `com.example` | Placeholder template (belum ditetapkan user) |
| `app_name` | `app/src/main/res/values/strings.xml` | `My Application` | Placeholder template (belum ditetapkan user) |
| `rootProject.name` | `settings.gradle.kts` | `My Application` | Placeholder template (belum ditetapkan user) |
| `metadata.json` (`name`/`description`) | `metadata.json` | `""` / `""` | Kosong |

> **Catatan:** Perubahan `applicationId`, `namespace`, dan `app_name` ditunda sampai pengguna menetapkan nilai final (`APP_DISPLAY_NAME`, `APPLICATION_ID`, `NAMESPACE`).

---

## 3. Audit Toolchain, Build Configuration, & Signing

### 3.1 Perbandingan Konfigurasi Aktual vs Spesifikasi Prompt (Section 18)

| Komponen | Nilai Aktual Repository / Container | Spesifikasi Master Prompt (Sec. 18) | Catatan Audit |
| :--- | :--- | :--- | :--- |
| **Android Gradle Plugin** | `9.1.1` (`libs.versions.toml`) | `9.5.3` | Dipertahankan `9.1.1` karena telah teruji kompatibel di environment build container. |
| **Kotlin** | `2.4.21` (`libs.versions.toml`) | `2.5.0` | Built-in Kotlin AGP 9 + Compose plugin `2.4.21` aktif. |
| **Gradle** | `9.3.1` (`gradle-wrapper.properties` & runtime `./gradlew`) | `9.9.4` (via `setup-gradle` di CI) | Build container memakai `9.3.1`. |
| **JDK** | `21.0.13.1` (Temurin 21) | `25` (Temurin 25 di CI) | Container build memakai JDK 21; `compileOptions` Java 11. |
| **Compose BOM** | `2024.09.00` | `2026.12.00` | Dipertahankan sementara agar tidak memecah kompatibilitas dependency template. |
| **`compileSdk`** | `36.1` (`release(36) { minorApiLevel = 1 }`) | `37.1` | Menggunakan DSL minor API level yang kompatibel dengan AGP 9.1.1. |
| **`minSdk`** | `24` | `33` | Belum diubah pada Tahap 0; perlu konfirmasi user sebelum mengubah ke `33` agar tidak melanggar kompatibilitas environment. |
| **`targetSdk`** | `36` | `33` | **Penting:** Template default memakai `targetSdk = 36`, sedangkan target runtime Android 13 membutuhkan evaluasi `targetSdk = 33` (termasuk dampak hidden API & Android 14+ DCL/broadcast restrictions). |
| **GitHub Actions Workflow** | **Tidak ditemukan** (`.github/workflows/build-apk.yml` tidak ada di repo) | Ada di repo terpisah | Tidak dibuat/diedit sesuai aturan Section 18.2. |

### 3.2 Audit Keystore & GitHub Secrets

Berdasarkan lampiran tangkapan layar GitHub Repository Secrets pengguna, terdapat 4 secret berikut:
- `ALIAS`
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `PASSWORD`

Sedangkan `app/build.gradle.kts` saat ini mendefinisikan `signingConfigs`:
- **`debugConfig`**: memakai `${rootDir}/debug.keystore` (`android` / `androiddebugkey` / `android`).
- **`release`**: memakai env `KEYSTORE_PATH` (fallback `${rootDir}/my-upload-key.jks`), `STORE_PASSWORD`, `keyAlias = "upload"`, dan `KEY_PASSWORD`.

**Temuan Ketidaksesuaian & Aturan:**
1. Nama env variable pada `signingConfigs.release` (`KEYSTORE_PATH`, `STORE_PASSWORD`, `keyAlias = "upload"`, `KEY_PASSWORD`) tidak sama dengan nama GitHub Secrets pada lampiran (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `ALIAS`, `PASSWORD`).
2. Tidak ada file `my-upload-key.jks` maupun `.github/workflows/build-apk.yml` di repository saat ini.
3. Sesuai instruksi Tahap 0 (Section 18.3) serta aturan konfigurasi AI Studio (`signingConfigs` di `app/build.gradle.kts` tidak boleh diubah/dihapus sembarangan), mekanisme signing tidak diubah pada Tahap 0.
4. Build `assembleDebug` menghasilkan APK **debug-signed** (`debugConfig`), bukan release-signed. Untuk release-signing menggunakan 4 secret di atas pada CI eksternal, workflow GitHub Actions harus mendekode `KEYSTORE_BASE64` ke file `.jks` dan memetakan variabel environment (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`, dan alias bila diselaraskan atas izin eksplisit).

---

## 4. Analisis Teknis Virtualisasi Android 13 (API 33) Non-Root

### 4.1 Batas Fundamental Proses & UID

Semua komponen Guest dalam model in-process berjalan di dalam proses Linux milik Host (atau sub-proses `:guestN` yang tetap dimiliki UID Host):
- **Linux UID & SELinux:** `android.os.Process.myUid()`, `Binder.getCallingUid()`, dan label SELinux tetap milik Host.
- **Permission OS:** Hanya permission yang dideklarasikan di `AndroidManifest.xml` Host dan disetujui pengguna untuk Host yang berlaku di level kernel/system_server.
- **Package Visibility & System Services:** `ActivityTaskManagerService`, `PackageManagerService`, `AppOpsService`, dan `NotificationManagerService` di `system_server` selalu melihat identitas Host.

### 4.2 Matriks Analisis Komponen & API (Public SDK vs Non-SDK / Restricted)

| Komponen / Sub-sistem | Mekanisme yang Dievaluasi | Klasifikasi API (Android 13) | Kelayakan & Risiko |
| :--- | :--- | :--- | :--- |
| **APK Parsing & Signature** | `PackageManager.getPackageArchiveInfo(path, GET_SIGNING_CERTIFICATES / ...)` + `ZipFile` + `MessageDigest` SHA-256 | **Public SDK** | **WORKING (Desain)**. Tidak memasang APK ke sistem. Split APK dapat diparse dari `AndroidManifest.xml` / manifest parser. |
| **DEX / Code Loading** | `dalvik.system.DexClassLoader` / `PathClassLoader` per Guest/instance dengan parent `ClassLoader` terisolasi | **Public SDK** | **WORKING (Desain)**. APK harus disalin ke storage internal Host dan diset read-only untuk ketahanan ke depan. |
| **Application Guest** | Instansiasi kelas `Application` Guest via `ClassLoader`, pemanggilan `attach(Context)` & `onCreate()` | **Campuran:** konstruksi & `onCreate()` **Public**; `Application.attach(Context)` adalah **`@hide` / Non-SDK** (atau `Instrumentation.newApplication(cl, className, context)` adalah **Public SDK**!) | **PARTIAL / EXPERIMENTAL**. `Instrumentation.newApplication(ClassLoader, String, Context)` adalah **Public SDK** (memanggil `attach(context)` secara internal!). Risiko: `Context` yang diberikan menentukan apakah `getPackageName()`/`getFilesDir()` terisolasi. |
| **Activity Routing & Launch** | **Opsi 1 (Dipilih untuk PoC):** Host `StubActivity` di `AndroidManifest.xml` + `AppComponentFactory.instantiateActivity(cl, className, intent)` (API 28+) | **Public SDK** (`AppComponentFactory` sejak API 28) | **EXPERIMENTAL (Kandidat Utama)**. `ActivityThread` memanggil `HostAppComponentFactory.instantiateActivity` sebelum `Activity.attach()`. Jika mengembalikan instance `GuestActivity`, framework Android memanggil `Activity.attach()`, membuat `Window`, `Token`, `Configuration`, dan lifecycle secara legal tanpa hidden API! **Batasan:** `ContextImpl` awal milik Host; resource ID & `startActivity` lanjutan dari dalam Guest butuh adapter. |
| **Activity Routing (Intersepsi `startActivity` Guest)** | **Opsi 2 (Adapter Terisolasi):** Override `ActivityThread.mInstrumentation` atau `ContextWrapper.startActivity` | `Activity.startActivity` via `ContextWrapper`: **Public** (jika Guest memakai wrapper). `ActivityThread.currentActivityThread()` / `mInstrumentation`: **Non-SDK (`@UnsupportedAppUsage`)** | **EXPERIMENTAL / BERISIKO**. Jika `targetSdk = 33` dan metode `ActivityThread` tertentu masuk `blocked`/`max-target-*` list tanpa `VMRuntime.setHiddenApiExemptions`, refleksi akan gagal. Wajib diuji empiris pada Tahap 1 dalam adapter terisolasi. |
| **IActivityTaskManager / Binder Hook** | Proxy `ActivityTaskManager.getService()` / `Singleton.mInstance` | **Non-SDK (`@hide` / blocked)** | **DITOLAK SEBAGAI FONDASI**. Banyak field/interface `IActivityTaskManager` masuk daftar terlarang pada Android 10–13 dan berisiko tinggi crash pada ROM OEM (Realme ColorOS). |
| **Resource Loading** | **Opsi A:** `PackageManager.getResourcesForApplication(ApplicationInfo)` dengan `sourceDir` = path APK Guest.<br>**Opsi B:** `ResourcesLoader` + `ResourcesProvider.loadFromApk` (API 30+).<br>**Opsi C:** Refleksi `AssetManager()` + `addAssetPath()`. | **Opsi A & B:** **Public SDK**.<br>**Opsi C:** **Non-SDK (`@UnsupportedAppUsage`)**. | **PARTIAL / EXPERIMENTAL**. `ResourcesLoader` mudah mengalami bentrok package ID `0x7f` dengan resource Host. `getResourcesForApplication(ApplicationInfo)` berpotensi menghasilkan `Resources` terpisah untuk Guest — perlu uji nyata di Tahap 1 untuk inflasi layout XML & theme `AppCompat`. |
| **Virtual Storage (`files`, `cache`, `shared_prefs`, `databases`)** | `ContextWrapper` yang menimpa `getFilesDir()`, `getCacheDir()`, `getDir()`, `openFileOutput/Input()`, `getSharedPreferences()`, `openOrCreateDatabase()`, `getDatabasePath()`, `getDataDir()` | **Public SDK** (`ContextWrapper` & `SQLiteDatabase` / `ContextImpl` delegation) | **WORKING (Untuk API Context standar)**. **Batasan:** Kode native C/C++ yang melakukan syscall `open("/data/data/<guestPkg>/...")` secara langsung tanpa `Context` tidak otomatis ter-redirect tanpa syscall/seccomp/libc hook (tidak layak non-root). |
| **Service & Foreground Service** | Proxy `StubService` milik Host di manifest + routing lifecycle (`onCreate`, `onStartCommand`, `onBind`) | **HOST-MEDIATED** (Public SDK di sisi Host) | **PARTIAL / HOST-MEDIATED**. Identitas service & notifikasi foreground selalu milik Host. Kebijakan Doze/ColorOS tetap mengikat proses Host. |
| **BroadcastReceiver** | Dynamic: delegasi ke `Context.registerReceiver` Host dengan `RECEIVER_EXPORTED`/`NOT_EXPORTED` (wajib Android 13!). Static: registry internal Host. | **Public SDK** (untuk dynamic & dispatch internal) | **PARTIAL / HOST-MEDIATED**. Android 13 mewajibkan flag exported pada dynamic receiver (`targetSdk = 33`). Broadcast sistem global ke static receiver Guest tidak otomatis dipicu OS jika Guest tidak terpasang. |
| **ContentProvider** | Proxy `StubContentProvider` Host dengan authority terpetakan (`<host>.virtual.provider.<id>`) | **HOST-MEDIATED** | **PARTIAL / EXPERIMENTAL**. Authority asli Guest tidak dapat didaftarkan dinamis ke `PackageManagerService`; aplikasi eksternal tidak akan menemukan authority Guest, dan kode internal Guest hanya tersambung jika `ContentResolver` dimediasi. |
| **Native Library (`.so` / JNI)** | Deteksi ABI (`Build.SUPPORTED_ABIS` vs entri `lib/<abi>/*.so` di APK), ekstrak ke dir instance/package, set `librarySearchPath` pada `DexClassLoader` | **Public SDK** (`DexClassLoader`) | **PARTIAL**. Berhasil untuk `.so` standar yang hanya bergantung pada NDK public libs & path dari JNI `Context`. Gagal jika `.so` bergantung pada `/data/data/<pkg>` hardcoded, `getuid()` spesifik, atau hidden linker namespace. |
| **WebView Multi-Instance** | `WebView.setDataDirectorySuffix(suffix)` | **Public SDK** (API 28+) | **PARTIAL / TERBATAS**. `setDataDirectorySuffix` hanya boleh dipanggil **sekali per proses sebelum inisialisasi WebView pertama**. Dua instance dalam **satu proses** tidak bisa memakai suffix berbeda; isolasi penuh memerlukan multi-process Host (`android:process=":guest1"`, `":guest2"`). |
| **Google Play Services / Integrity** | Probe ketersediaan `GoogleApiAvailability` pada perangkat | **Public SDK** | **LIMITED / UNSUPPORTED untuk API terikat signature**. API GMS yang memverifikasi `packageName` + SHA-1/SHA-256 signing certificate terhadap proses caller akan menolak Host. Tidak boleh ada spoofing. |

### 4.3 Analisis Risiko Spesifik Android 13 & Vendor Realme (ColorOS)

1. **Android 13 (`API 33`) Changes:**
   - `Context.registerReceiver()` mewajibkan `RECEIVER_EXPORTED` atau `RECEIVER_NOT_EXPORTED` untuk app `targetSdk >= 33`.
   - Runtime permission baru `POST_NOTIFICATIONS` wajib untuk menampilkan notifikasi Host-mediated.
   - `PackageManager` flags migrasi ke `PackageInfoFlags` / `ApplicationInfoFlags` (API 33).
   - Pengetatan pembatasan hidden API dibandingkan Android 9–11.
2. **Perilaku ROM Realme / ColorOS:**
   - Manajemen RAM dan pembatasan background agresif (App Quick Freeze / Battery Optimization) dapat menghentikan proses Host dan seluruh sesi Guest di dalamnya saat layar mati.
   - Variasi implementasi OEM pada `ActivityThread` / `WindowManager` membuat ketergantungan pada field internal framework rawan `NoSuchFieldException` — sehingga jalur `AppComponentFactory` + `ContextWrapper` jauh lebih aman dibanding hooking `ActivityThread.H`.

---

## 5. Pendekatan Arsitektur yang Dipilih & Alternatif yang Ditolak

### 5.1 Pendekatan Dipilih (Untuk Uji PoC Tahap 1)

1. **Host Stub Pool + `AppComponentFactory` (API 28+ Public SDK):**
   - Host mendeklarasikan sejumlah `StubActivity` (berbagai launchMode) dan `StubProcessActivity` di `AndroidManifest.xml`.
   - `AppComponentFactory` mencegat instansiasi `StubActivity` dan (bila sesi virtual aktif valid) mengembalikan instance kelas `Activity` milik Guest yang dimuat lewat `DexClassLoader`, atau `HostShellActivity` jika Guest memakai wrapper/konteks terkelola.
2. **VirtualContextWrapper + Storage Redirection:**
   - Membungkus `Context` untuk `Application` dan `Activity` Guest agar `getPackageName()`, `getApplicationInfo()`, `getFilesDir()`, `getCacheDir()`, `getSharedPreferences()`, `openOrCreateDatabase()`, dan `getResources()` mengarah ke direktori serta resource milik instance tersebut.
3. **Adapter Terisolasi untuk Intersepsi Lanjutan:**
   - Setiap hook non-SDK (mis. jika `ActivityThread.mInstrumentation` diperlukan untuk mencegat `startActivity` internal Guest yang memanggil `Activity.startActivity` langsung tanpa wrapper) diletakkan pada adapter terpisah dengan fallback yang aman dan logging eksplisit tanpa `setHiddenApiExemptions`.

### 5.2 Alternatif yang Ditolak

- **`VMRuntime.setHiddenApiExemptions` / JNI hidden-API bypass:** Ditolak (dilarang oleh Section 3.2; rentan crash dan tidak dapat dijadikan fondasi jangka panjang).
- **Hanya `DexClassLoader` + pemanggilan fungsi biasa / UI tiruan:** Ditolak (tidak membuktikan lifecycle `Application`, `Activity`, `Resources`, back stack, dan storage Guest).
- **Modifikasi/re-signing APK Guest secara diam-diam:** Ditolak (melanggar integritas & keamanan Section 6.2 dan 19).
- **Root / Shizuku / ADB / Device Owner dependency:** Ditolak (target adalah aplikasi biasa non-root).

---

## 6. Rancangan Minimum Guest Fixture APK (Tahap 1)

Untuk membuktikan kriteria minimum Section 1.1 secara objektif, pada Tahap 1 akan dibuat satu **APK Guest terpisah** (tidak dibundel ke classloader Host) yang diimpor via SAF ke Host, berisi:

1. **`FixtureApplication` (`android.app.Application`):** Mencatat event `onCreate()` ke log internal/memori agar urutan startup `Application` sebelum `Activity` dapat dibuktikan.
2. **`FixtureMainActivity`:**
   - Menampilkan string dan drawable yang berasal **dari resource APK Guest itu sendiri** (`R.string.*`, `R.drawable.*`).
   - Menampilkan hasil inspeksi konteks runtime Guest (`packageName`, `filesDir`, `cacheDir`, `classLoader`, `application class`).
   - Kontrol interaktif:
     - Counter `SharedPreferences` (tombol Increment + Save).
     - Tulis/baca file internal (`filesDir/fixture_note.txt`).
     - Tulis/baca SQLite (`SQLiteOpenHelper` di `databases/fixture.db`).
     - Tombol navigasi ke `FixtureSecondActivity` via explicit `Intent`.
3. **`FixtureSecondActivity`:**
   - Menerima extra dari `Intent`, menampilkan teks konfirmasi, dan mendukung navigasi Back ke `FixtureMainActivity`.

**Skenario Bukti Tahap 1:**
- Impor APK fixture via SAF tanpa install melalui Package Manager Android.
- Verifikasi metadata, signer digest, ABI.
- Jalankan Instance A (ubah counter/file/DB), hentikan, jalankan lagi -> data persisten.
- Buat Instance B dari APK yang sama -> ubah counter/file/DB ke nilai berbeda -> buktikan data Instance A & B terpisah dan APK tidak muncul di daftar aplikasi terpasang OS.

---

## 7. Audit Test Environment & Hasil Pengujian Baseline

Pengujian baseline dijalankan pada workspace saat ini:
- `compile_applet` (Gradle build): **PASS** (`Build succeeded - the applet is compiled`).
- `./gradlew :app:testDebugUnitTest`: **PARTIAL / FAIL (1 dari 2 test gagal)**:
  - `ExampleUnitTest`: **PASS**.
  - `ExampleRobolectricTest`: **FAIL** — `MavenArtifactFetcher` gagal mengunduh artifact Robolectric SDK 36 (`java.io.IOException` pada `HttpURLConnection`) karena environment container tidak memiliki akses unduh Maven saat test runtime / cache SDK Robolectric belum tersedia.

---

## 8. Keputusan Feasibility Gate: **LIMITED GO**

Proyek **diizinkan lanjut ke Tahap 1 (Proof of Concept)** dengan status **LIMITED GO**:
- Fokus Tahap 1 semata-mata membangun APK Guest Fixture terpisah dan membuktikan **eksekusi nyata** `Application`, `Activity` (2 screen + Back), `Resources`, `SharedPreferences`, file internal, dan `SQLite` untuk 2 instance terpisah.
- Belum membangun UI dashboard lengkap sebelum bukti runtime Tahap 1 lulus pada build dan siap diuji pada perangkat target Realme RMX315 Android 13.
- Jika pada Tahap 1 ditemukan bahwa `AppComponentFactory` + `Resources` + `ContextWrapper` tidak mampu merender `Activity` Guest nyata atau `Instrumentation` diblokir total tanpa jalur public SDK yang layak, status akan ditinjau ulang sebagai **BLOCKED / NO-GO**.
