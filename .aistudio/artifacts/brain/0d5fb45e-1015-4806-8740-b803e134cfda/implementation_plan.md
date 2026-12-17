# JVirtu — Peluncur Ruang Ganda & Multi-Akun Terisolasi

JVirtu adalah aplikasi manajemen ruang terpisah (*dual space*) ringan berbahasa Indonesia yang terinspirasi dari pengalaman Parallel Space. Pengguna dapat mengelola beberapa profil ruang independen, menggandakan peluncur aplikasi terpasang maupun kontainer akun web terisolasi (multi-akun dengan sesi & cookie terpisah), serta mengatur isolasi notifikasi dan data antar ruang dengan perpindahan instan tanpa kunci.

---

### User Review & Critical Decisions

> [!IMPORTANT]
> Keputusan utama berikut telah dikonfirmasi pada tahap klarifikasi dan menjadi landasan desain serta arsitektur JVirtu:

- **Bahasa Antarmuka**: **Bahasa Indonesia** secara menyeluruh pada seluruh label navigasi, status ruang, pengaturan isolasi, dan dialog aksi.
- **Pendekatan Ruang & Kloning**: **Hibrida — Peluncur Aplikasi & Kontainer Akun Web Terisolasi**. Di perangkat Android non-root, aplikasi terpasang diluncurkan melalui intent sistem dengan konteks label/ruang JVirtu, sedangkan akun web & PWA (seperti WhatsApp Web, Telegram Web, Instagram, X, Gmail, atau tautan kustom) berjalan di kontainer `WebView` terisolasi menggunakan AndroidX WebKit `ProfileStore` sehingga setiap ruang memiliki cookie, penyimpanan lokal, dan cache yang benar-benar terpisah.
- **Arah Visual**: **Cyber Vault Gelap** (*dark-first*) dengan aksen **Biru Elektrik (`#00D1FF`)** dan permukaan obsidian berlapis, dipadukan dengan lencana warna identitas unik per ruang.
- **Keamanan & Perpindahan Ruang**: **Tanpa Kunci (Akses Cepat Langsung)** agar pengguna dapat berpindah antar ruang (*Utama*, *Kerja*, *Privat*, atau ruang kustom) secara instan dalam satu ketukan.
- **Konfigurasi Toolchain & CI/CD Terkunci**:
  - **Application ID**: `com.jvirtu.virtual` | **SDK**: `minSdk 31`, `targetSdk 37`, `compileSdk 37 (minorApiLevel 1)`
  - **Toolchain**: Kotlin `2.5.0`, AGP `9.5.3` (built-in Kotlin tanpa `org.jetbrains.kotlin.android`), Gradle `9.9.4`, JDK `25`, Compose BOM `2026.12.00` + Material 3 (`org.jetbrains.kotlin.plugin.compose` `2.5.0`).
  - **Signing & CI**: Dukungan GitHub Secrets (`ALIAS`, `PASSWORD`, `KEYSTORE_PASSWORD`, `KEYSTORE_BASE64`) serta workflow `.github/workflows/build-apk.yml` dengan runner `ubuntu-26.04`, `actions/checkout@v7`, `actions/setup-java@v6` (Temurin 25), `gradle/actions/setup-gradle@v6` (Gradle 9.9.4), perintah `gradle assembleDebug`, dan `actions/upload-artifact@v7`.

> [!NOTE]
> Jika lingkungan build lokal kontainer memiliki versi SDK/Gradle bawaan yang berbeda dari target CI `ubuntu-26.04`, konfigurasi versi tetap dipertahankan persis sesuai spesifikasi proyek agar build GitHub Actions berjalan akurat tanpa modifikasi versi.

---

### 1. Overview & Core Concept

- **Apa yang Dilakukan**: JVirtu menyediakan *launcher* ruang ganda yang memisahkan identitas penggunaan perangkat ke dalam beberapa ruang (*Space*) independen. Setiap ruang memiliki daftar aplikasi hasil kloning, akun web multi-sesi, aturan isolasi notifikasi, dan ringkasan penyimpanan data tersendiri.
- **Target Pengguna**: Pengguna yang membutuhkan pemisahan akun kerja dan pribadi, pengelola beberapa akun media sosial/pesan di satu perangkat, serta pengguna yang menginginkan ruang terorganisir tanpa beban emulator OS penuh.
- **Nilai Utama**: Ringan, hemat baterai, perpindahan ruang instan satu ketukan, serta isolasi sesi web nyata menggunakan profil terpisah di tingkat WebView.

---

### 2. User Experience & Visual Design

#### Alur Pengguna Utama (*Key User Flows*)

1. **Launcher Ruang Ganda (Beranda)**:
   - Pengguna disambut oleh *header* **Space Switcher** horizontal di bagian atas (menampilkan ruang aktif dengan indikator pulsa biru elektrik, jumlah aplikasi terkloning, serta tombol cepat untuk menambah ruang baru).
   - Kartu status **Vault Telemetry** menampilkan ringkasan isolasi ruang aktif: status jaringan/sesi terpisah, status notifikasi (Aktif / Disenyapkan), dan kapasitas cache ruang tersebut.
   - Grid **Aplikasi & Kontainer Web** menampilkan ikon aplikasi dengan lencana mini ruang (*badge* nomor/warna ruang). Mengetuk ikon akan:
     - Membuka kontainer **WebView Terisolasi** berprofil unik untuk akun web/PWA.
     - Meluncurkan aplikasi perangkat terpasang sambil mencatat riwayat sesi ruang di JVirtu.
   - Tombol aksi utama (**+ Tambah ke Ruang**) membuka lembar pemilih untuk menambahkan aplikasi terpasang atau membuat kontainer akun web baru.

2. **Katalog Tambah Aplikasi & Akun Web (*Clone Sheet / Picker*)**:
   - **Tab Aplikasi Terpasang**: Menampilkan daftar aplikasi perangkat yang dapat diluncurkan (dengan pencarian instan) beserta indikator jika sudah digandakan di ruang lain.
   - **Tab Akun Web / Multi-Akun**: Menyediakan *preset* populer (WhatsApp Web, Telegram, Instagram, X, Discord, Gmail) dan input URL kustom dengan nama alias khusus ruang (mis. *"IG Bisnis"*, *"WA Kerja"*).

3. **Kontainer Akun Web Terisolasi (*Isolated Web Space Viewer*)**:
   - Tampilan penuh bebas gangguan dengan *top bar* tipis bertanda nama ruang & URL aktif, tombol muat ulang, pengalih mode desktop/mobile, serta tombol **Hapus Cookie Ruang Ini** tanpa memengaruhi ruang lain.

4. **Pusat Isolasi Data & Notifikasi (*Isolasi Tab*)**:
   - Mengatur **Mode Senyap per Ruang** (memblokir atau menunda notifikasi ruang yang sedang dijeda), menyalakan saluran notifikasi khusus per ruang (dengan izin `POST_NOTIFICATIONS` untuk Android 13+), melihat log aktivitas notifikasi terisolasi, serta membersihkan cache/data WebView per ruang secara selektif.

5. **Manajer Ruang & Pengaturan (*Ruang Tab*)**:
   - Membuat ruang baru (nama, ikon simbolik, warna aksen ruang), mengubah nama ruang, menjeda ruang (*Hibernate Space*), atau mereset/menghapus ruang beserta seluruh data profil WebKit terkait.

#### Identitas Visual & Tema (*Cyber Vault Aesthetic*)

- **Arah Estetika**: *Cyber Vault* gelap presisi tinggi — permukaan obsidian dalam dengan garis batas halus (*hairline borders*), gradien radial lembut biru elektrik pada kartu ruang aktif, dan kontras tipografi yang tajam.
- **Palet Warna (Material 3 Dark Tokens)**:
  - `background`: `#070B12` (Obsidian Deep)
  - `surface`: `#0D1420` (Vault Slate) | `surfaceVariant`: `#141E30`
  - `primary`: `#00D1FF` (Electric Cyan) | `onPrimary`: `#001F29`
  - `secondary`: `#4F7BFF` (Cobalt Pulse) | `tertiary`: `#10E5B2` (Isolation Emerald)
  - `error`: `#FF4D6D` (Alert Crimson) | `outline`: `#22314A`
- **Tipografi & Hierarki**:
  - *Display & Judul*: **Space Grotesk** — tegas, geometris, berkarakter teknologi.
  - *Body & Label*: **Plus Jakarta Sans** — bersih, mudah dipindai dalam Bahasa Indonesia.
  - *Kode/Telemetri & Badge Ruang*: **JetBrains Mono** — angka metrik ruang, status profil WebKit, dan tag ruang.
- **Gaya Komponen & Layout**:
  - Edge-to-edge penuh (`enableEdgeToEdge()`) dengan pengelolaan `WindowInsets` yang rapi pada `Scaffold` dan `NavigationBar`.
  - Seluruh elemen interaktif mematuhi ukuran target sentuh minimum `48.dp`.
  - Animasi transisi ruang menggunakan *spring animation* (`< 300ms`) dan kartu semi-transparan dengan elevasi tonal.
  - Aset visual statis pendukung (ikon peluncur adaptif JVirtu dan ilustrasi header/empty-state Cyber Vault) diintegrasikan secara native.

---

### 3. Key Product Decisions & Trade-Offs

1. **Isolasi Multi-Profil Berbasis AndroidX WebKit `ProfileStore` + Peluncur Terkelola**
   - *Pilihan*: Menggabungkan `androidx.webkit` `ProfileStore` untuk isolasi sesi web nyata dan `PackageManager` (`<queries>` intent launcher) untuk aplikasi native.
   - *Alasan*: Pada perangkat non-root modern (Android 12–17), aplikasi pihak ketiga tidak dapat menduplikasi APK secara paksa tanpa modifikasi biner atau Device Owner. `ProfileStore` memberikan isolasi cookie, cache, dan storage 100% nyata untuk multi-akun web/PWA tanpa risiko keamanan.
   - *Alternatif yang Ditolak*: Emulator VM penuh (berat, boros RAM) atau manipulasi APK (melanggar kebijakan integritas sistem Play Store).

2. **Persistensi Lokal dengan Room Database + KSP**
   - *Pilihan*: Menyimpan konfigurasi ruang, daftar aplikasi terkloning, aturan isolasi notifikasi, dan entri akun web menggunakan Room Database lokal dengan KSP dan `Flow`.
   - *Alasan*: Data ruang virtual bersifat privat dan spesifik terhadap perangkat pengguna tanpa kebutuhan sinkronisasi cloud/akun login.

3. **Izin Minimalis & Kepatuhan Kebijakan Android**
   - *Pilihan*: Menggunakan deklarasi `<queries>` untuk `ACTION_MAIN` + `CATEGORY_LAUNCHER` alih-alih izin luas `QUERY_ALL_PACKAGES`, serta meminta `POST_NOTIFICATIONS` hanya saat pengguna mengaktifkan notifikasi status/pengingat ruang.
   - *Alasan*: Mematuhi prinsip *least-privilege* dan kebijakan Google Play.

4. **Koeksistensi Konfigurasi Signing AI Studio & GitHub Actions**
   - *Pilihan*: Mempertahankan `debugConfig` untuk pratinjau/build lokal sambil mengonfigurasi `release` signing config agar membaca variabel lingkungan GitHub Secrets (`ALIAS`, `PASSWORD`, `KEYSTORE_PASSWORD`, serta dekode `KEYSTORE_BASE64` di workflow CI).
   - *Alasan*: Menjamin build otomatis di GitHub Actions (`ubuntu-26.04`, `gradle assembleDebug`) maupun rilis bertanda tangan berjalan mulus tanpa memutus kompatibilitas lingkungan lokal.

---

### 4. Technical Architecture & Data Strategy

#### Diagram Arsitektur Sistem

```
┌───────────────────────────────────────────────────────────────────────────┐
│                        Lapisan UI (Jetpack Compose M3)                    │
│  ┌─────────────────┐   ┌──────────────────┐   ┌────────────────────────┐  │
│  │  Launcher Ruang │   │  Pusat Isolasi   │   │   Manajer Ruang &      │  │
│  │  (Beranda Grid) │   │  Data & Notif    │   │   Pemilih Aplikasi/Web │  │
│  └────────┬────────┘   └────────┬─────────┘   └───────────┬────────────┘  │
│           │                     │                         │               │
│           └─────────────────────┼─────────────────────────┘               │
│                                 ▼                                         │
│                   ┌───────────────────────────┐                           │
│                   │  Kontainer Web Terisolasi  │                           │
│                   │  (WebView + ProfileStore) │                           │
│                   └─────────────┬─────────────┘                           │
└─────────────────────────────────┼─────────────────────────────────────────┘
                                  ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                   Lapisan State & Logika (MVVM + StateFlow)               │
│  ┌──────────────────────┐   ┌──────────────────────┐   ┌───────────────┐  │
│  │   JVirtuViewModel    │   │  AppDiscoveryHelper  │   │ Notification  │  │
│  │  (Space & Clone UI)  │   │  (PackageManager)    │   │ Isolation Mgr │  │
│  └──────────┬───────────┘   └──────────┬───────────┘   └───────┬───────┘  │
└─────────────┼──────────────────────────┼───────────────────────┼──────────┘
              ▼                          ▼                       ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                    Lapisan Data & Sistem Android                          │
│  ┌──────────────────────────────────┐  ┌───────────────────────────────┐  │
│  │  SpaceRepository (Room + Flow)   │  │  WebKit ProfileStore Engine   │  │
│  │  - SpaceProfileEntity            │  │  - Profil terpisah per SpaceId│  │
│  │  - ClonedAppEntity               │  │  - Cookie & WebStorage isolasi│  │
│  │  - IsolationEventEntity          │  └───────────────────────────────┘  │
│  └──────────────────────────────────┘                                     │
└───────────────────────────────────────────────────────────────────────────┘
```

#### Model Data & State Inti

- **`SpaceProfile`**: ID unik, nama ruang (*Utama*, *Kerja*, *Privat*, dll.), kode warna aksen ruang, indeks ikon, status aktif/jeda (*hibernated*), status senyap notifikasi, serta nama profil WebKit terikat (`jvirtu_space_<id>`).
- **`ClonedEntry`**: ID entri, referensi `spaceId` (foreign key cascade), tipe (`NATIVE_APP` atau `WEB_CONTAINER`), nama tampilan/alias, `packageName` (untuk aplikasi terpasang) atau `targetUrl` (untuk kontainer web), jumlah peluncuran, dan stempel waktu terakhir dibuka.
- **`IsolationLog`**: Catatan lokal per ruang mengenai pembersihan sesi, status isolasi notifikasi, dan perpindahan ruang untuk transparansi privasi di tab Isolasi.

#### Pemetaan Interaksi & Transisi State

- **Memilih / Berpindah Ruang**: Mengetuk chip ruang pada *Space Switcher* memperbarui `activeSpaceId` di ViewModel → `Flow` dari Room otomatis memancarkan daftar `ClonedEntry` ruang tersebut → UI Launcher beranimasi menampilkan aplikasi milik ruang terpilih tanpa jeda kunci.
- **Menambah Aplikasi / Akun Web**: Pengguna membuka lembar tambah → memilih aplikasi terpasang (dari hasil `PackageManager` asinkron di `Dispatchers.IO`) atau mengisi preset/URL web → disimpan ke Room → langsung muncul di grid ruang aktif.
- **Membuka Kontainer Web**: Mengetuk item `WEB_CONTAINER` menavigasi ke layar WebView → memeriksa dukungan `WebViewFeature.MULTI_PROFILE` → mengikat `WebViewCompat.setProfile(webView, spaceProfile.webkitProfileName)` → memuat URL dengan sesi terpisah sepenuhnya dari ruang lain.
- **Membersihkan Data / Mengatur Notifikasi Ruang**: Pengguna mengetuk *Bersihkan Data Web* pada suatu ruang → memanggil penghapusan cookie/storage pada `Profile` terkait di `ProfileStore` (tanpa menyentuh profil ruang lain) dan mencatat log di `IsolationLog`. Pengaturan notifikasi mengelola Notification Channel per ruang dan menampilkan status jeda/aktif.

#### Strategi Build & CI/CD

- **Gradle Version Catalog & Konvensi Kotlin**: Mengonfigurasi AGP `9.5.3` (tanpa plugin `org.jetbrains.kotlin.android`), Kotlin `2.5.0`, `org.jetbrains.kotlin.plugin.compose` `2.5.0`, Compose BOM `2026.12.00`, Gradle `9.9.4`, JDK `25`, serta `minSdk 31`, `targetSdk 37`, `compileSdk { version = release(37) { minorApiLevel = 1 } }`.
- **Workflow GitHub Actions (`.github/workflows/build-apk.yml`)**: Berjalan di `ubuntu-26.04` dengan `actions/checkout@v7`, `actions/setup-java@v6` (Temurin 25), `gradle/actions/setup-gradle@v6` (`gradle-version: 9.9.4`), mendekode `KEYSTORE_BASE64` saat tersedia, menjalankan `gradle assembleDebug`, dan mengunggah APK via `actions/upload-artifact@v7`.
