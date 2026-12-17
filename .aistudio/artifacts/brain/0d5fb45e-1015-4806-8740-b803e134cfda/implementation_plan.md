# JVirtu — Kloning Multi-Instans Ruang Tunggal (`com.jvirtu.virtual`)

JVirtu beroperasi dalam **satu ruang utama terpadu** (`com.jvirtu.virtual`) yang terinspirasi oleh model `com.ludashi.dualspace`. Pengguna dapat menggandakan aplikasi terpasang maupun akun web secara berulang kali: klon pertama dari sebuah aplikasi ditempatkan di slot `virtual/0`, klon kedua dari aplikasi yang sama otomatis ditempatkan di slot `virtual/1`, klon ketiga di `virtual/2`, dan seterusnya, lengkap dengan struktur penyimpanan virtual nyata serta isolasi sesi per slot.

---

### User Review & Critical Decisions

> [!IMPORTANT]
> Keputusan produk dan teknis berikut telah dikonfirmasi pada tahap klarifikasi:

- **Model Ruang Tunggal & Slot Virtual Berurutan**: JVirtu menggunakan **satu ruang kerja tunggal** (`com.jvirtu.virtual`) tanpa pergantian tab ruang terpisah. Setiap klon dialokasikan ke indeks slot virtual terkecil yang tersedia untuk paket tersebut (`0`, `1`, `2`, dst.) sehingga beberapa klon dari aplikasi yang sama memiliki direktori serta sesi yang terpisah.
- **Tata Letak Beranda**: **Grid langsung semua klon** pada layar utama dengan lencana slot virtual yang jelas (`v0`, `v1`, `v2`), ikon aplikasi/web, dan nama alias khusus.
- **Mekanisme Runtime Non-Root**: **VirtualFS `virtual/N/pkg` nyata dengan Peluncur & WebContainer**. Di tingkat berkas aplikasi, JVirtu membuat dan mengelola direktori fisik `virtual/<slot>/<packageName>/cache`, `files`, serta `sdcard/Android/obb/<packageName>`. Untuk klon web/PWA, setiap slot diikat ke profil AndroidX WebKit `ProfileStore` unik agar cookie dan penyimpanan lokal benar-benar terisolasi. Untuk aplikasi Android native terpasang, peluncur membuka aplikasi target sambil mengelola metadata slot dan direktori virtualnya di dalam sandbox non-root Android 12–17.
- **Aksi Manajemen per Klon**: Setiap kartu klon mendukung menu aksi lengkap (*tekan lama* atau tombol opsi): **Ubah Alias**, **Bersihkan Cache Virtual**, **Buat Pintasan** ke layar utama perangkat, dan **Hapus Klon**.
- **Inspektur Pohon Direktori Virtual**: Tab khusus **Penyimpanan & Isolasi** menyediakan **inspektur pohon direktori interaktif** (`virtual/0/...`, `virtual/1/...`, `sdcard/Android/obb/...`) guna memantau ukuran `cache` & `files` tiap klon serta menjalankan pembersihan selektif.
- **Konfigurasi Toolchain & Signing Terkunci**: Tetap mempertahankan Kotlin `2.5.0`, AGP `9.5.3` (tanpa `org.jetbrains.kotlin.android`), Gradle `9.9.4`, JDK `25`, Compose BOM `2026.12.00`, `minSdk 31`, `targetSdk 37`, `compileSdk 37 (minorApiLevel 1)`, serta workflow GitHub Actions yang langsung menandatangani build menggunakan secrets `ALIAS`, `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, dan `PASSWORD`.

---

### 1. Overview & Core Concept

- **Apa yang Dilakukan**: Mengubah JVirtu menjadi pengelola kloning multi-instans dalam satu ruang kerja. Pengguna dapat menambahkan satu aplikasi berkali-kali (mis. `Facebook Lite #1` pada `virtual/0`, `Facebook Lite #2` pada `virtual/1`, `WhatsApp Web #1` pada `virtual/0`, `WhatsApp Web #2` pada `virtual/1`) dan mengelola tiap klon secara independen.
- **Target Pengguna**: Pengguna yang membutuhkan banyak akun untuk aplikasi yang sama dalam satu daftar peluncur yang ringkas, mudah dipantau, dan memiliki struktur penyimpanan terstruktur seperti Dual Space.
- **Nilai Utama**: Alokasi slot `virtual/0, 1, 2, ...` otomatis per paket, manajemen siklus hidup direktori `cache`/`files` nyata, pintasan layar utama per klon, dan inspektur pohon penyimpanan virtual.

---

### 2. User Experience & Visual Design

#### Alur Pengguna Utama (*Key User Flows*)

1. **Beranda Peluncur Kloning (`Peluncur`)**:
   - *Header Cyber Vault* menampilkan identitas ruang tunggal `com.jvirtu.virtual`, jumlah total klon aktif, jumlah slot virtual terpakai (`virtual/0..N`), serta tombol cepat **+ Tambah Klon**.
   - Grid utama langsung menampilkan seluruh aplikasi hasil kloning dan kontainer web dalam satu tampilan dengan lencana slot monospace (`v0`, `v1`, `v2`), nama alias, dan penanda jenis (`APP` / `WEB`).
   - Mengetuk kartu klon akan menjalankan kontainer WebView terisolasi sesuai profil slotnya atau meluncurkan aplikasi perangkat terpasang.
   - Menekan tombol menu opsi (`⋮`) atau menekan lama kartu klon membuka lembar **Aksi Klon**:
     - **Ubah Alias**: Mengganti nama tampilan klon (mis. *"FB Bisnis"*, *"FB Pribadi"*).
     - **Bersihkan Cache Virtual**: Menghapus isi direktori `virtual/<slot>/<packageName>/cache` dan cache profil WebKit terkait tanpa menghapus data `files/` maupun klon di slot lain.
     - **Buat Pintasan**: Memasang pintasan langsung ke layar utama Android (*Pinned Shortcut*) berlabel alias dan tag slot klon tersebut.
     - **Hapus Klon**: Menghapus entri klon, direktori `virtual/<slot>/<packageName>`, dan profil WebKit slot tersebut.

2. **Pemilih Kloning (`Tambah Klon Sheet`)**:
   - **Tab Aplikasi Terpasang**: Memuat daftar aplikasi perangkat yang dapat diluncurkan (pencarian instan) beserta indikator jumlah klon yang sudah dibuat (mis. *"Sudah dikloning 2x"*). Mengetuk **Kloning** otomatis mengalokasikan slot `virtual` berikutnya (`0`, lalu `1`, lalu `2`, dst.) dan menyarankan nama alias `#1`, `#2`, `#3`.
   - **Tab Akun Web / Multi-Akun**: Menyediakan preset populer dan input URL kustom dengan alokasi slot virtual berurutan yang sama (`virtual/0`, `virtual/1`, dst.).

3. **Tab Penyimpanan & Isolasi (`Penyimpanan`)**:
   - **Inspektur Pohon Direktori Virtual**: Menampilkan struktur pohon visual langsung dari direktori data aplikasi (`virtual/0/<pkg>/{cache, files}`, `virtual/1/<pkg>/{cache, files}`, dan `sdcard/Android/obb/<pkg>`) lengkap dengan ukuran berkas aktual, tombol *Perluas/Tutup* per node slot, serta tombol cepat **Bersihkan Cache** per slot atau per paket.
   - **Kontrol Notifikasi & Riwayat Isolasi**: Pengaturan saluran notifikasi per klon/slot (izin `POST_NOTIFICATIONS` + sakelar senyap per klon) serta log aktivitas real-time (alokasi slot, pembersihan cache, peluncuran, pembuatan pintasan).

4. **Kontainer Web Terisolasi (`WebContainer`)**:
   - Membuka sesi web dengan profil WebKit khusus untuk kombinasi `(virtualSlot, packageKey)` sehingga klon `v0` dan klon `v1` dari layanan web yang sama dapat masuk ke dua akun berbeda secara bersamaan.

#### Identitas Visual & Tema (*Cyber Vault Aesthetic*)

- **Tema & Warna**: Mempertahankan tema gelap **Cyber Vault** (`#070B12` Obsidian Deep, `#0D1420` Vault Slate, aksen utama `#00D1FF` Electric Cyan, `#4F7BFF` Cobalt Pulse, dan `#10E5B2` Isolation Emerald). Setiap indeks slot virtual (`v0`, `v1`, `v2`, dst.) mendapat lencana warna pembeda halus agar klon ke-1 dan ke-2 dari aplikasi yang sama mudah dikenali sekilas.
- **Tipografi**: *Space Grotesk* untuk judul, *Plus Jakarta Sans* untuk isi teks Bahasa Indonesia, dan *JetBrains Mono* untuk jalur direktori `virtual/0/...` serta lencana slot `v0`/`v1`.
- **Aksesibilitas & Tata Letak**: `enableEdgeToEdge()`, pengelolaan `WindowInsets`, target sentuh minimum `48.dp`, dan animasi transisi yang responsif.

---

### 3. Key Product Decisions & Trade-Offs

1. **Satu Ruang Utama dengan Alokasi Slot Per-Paket (`0, 1, 2, ...`)**
   - *Pilihan*: Menghapus manajemen multi-ruang terpisah dan menggantinya dengan satu ruang `com.jvirtu.virtual` di mana setiap penggandaan paket mendapat indeks `virtualUserId` berurutan (`0`, `1`, `2`, ...).
   - *Alasan*: Menyamai pola kerja `com.ludashi.dualspace` secara tepat—pengguna fokus menggandakan aplikasi sebanyak yang dibutuhkan tanpa harus mengelola banyak ruang terlebih dahulu.

2. **VirtualFS Fisik Nyata (`dataDir/virtual/<slot>/<pkg>`) + WebKit `ProfileStore`**
   - *Pilihan*: Membuat dan mengelola folder fisik nyata (`cache`, `files`, dan `sdcard/Android/obb`) menggunakan API penyimpanan internal Android, dikombinasikan dengan profil WebKit terisolasi untuk akun web.
   - *Alasan*: Memberikan struktur direktori dan pembersihan cache per slot yang autentik serta dapat diperiksa langsung di inspektur pohon, sambil tetap mematuhi kebijakan keamanan Android 12–17 (tanpa eksekusi kode dinamis `.dex`/`.so` eksternal).

3. **Pintasan Layar Utama via `ShortcutManagerCompat`**
   - *Pilihan*: Menggunakan `ShortcutManagerCompat.requestPinShortcut` dengan intent deep-link ke ID klon JVirtu.
   - *Alasan*: Bekerja tanpa izin tambahan di Android 12–17 dan memungkinkan pengguna meluncurkan klon tertentu langsung dari launcher sistem HP.

---

### 4. Technical Architecture & Data Strategy

#### Diagram Arsitektur Sistem

```
┌───────────────────────────────────────────────────────────────────────────┐
│                     Antarmuka Pengguna (Jetpack Compose M3)               │
│  ┌───────────────────────────┐   ┌─────────────────────────────────────┐  │
│  │  Peluncur Ruang Tunggal   │   │  Inspektur Penyimpanan & Isolasi    │  │
│  │  - Grid Klon (v0, v1, v2) │   │  - Pohon virtual/0, virtual/1, obb  │  │
│  │  - Lembar Aksi per Klon   │   │  - Kontrol Notif & Log Aktivitas    │  │
│  │  - Pemilih Tambah Klon    │   │                                     │  │
│  └─────────────┬─────────────┘   └──────────────────┬──────────────────┘  │
│                └──────────────────┬─────────────────┘                     │
│                                   ▼                                       │
│                    ┌──────────────────────────────┐                       │
│                    │   Kontainer Web Terisolasi   │                       │
│                    │   (WebView + Slot Profile)   │                       │
│                    └──────────────┬───────────────┘                       │
└───────────────────────────────────┼───────────────────────────────────────┘
                                    ▼
┌───────────────────────────────────────────────────────────────────────────┐
│                   Lapisan State & Logika (MVVM + StateFlow)               │
│  ┌─────────────────────────────────────────────────────────────────────┐  │
│  │                          JVirtuViewModel                            │  │
│  │  Alokasi Slot Otomatis • Manajemen Aksi Klon • Deep-Link Shortcut   │  │
│  └───────┬──────────────────────────┬───────────────────────────┬──────┘  │
└──────────┼──────────────────────────┼───────────────────────────┼─────────┘
           ▼                          ▼                           ▼
┌──────────────────────┐  ┌────────────────────────┐  ┌─────────────────────┐
│   CloneRepository    │  │   VirtualFsManager     │  │ WebKit ProfileStore │
│   (Room + Flow)      │  │ - virtual/<slot>/<pkg> │  │ & ShortcutCompat    │
│ - ClonedAppEntity    │  │   ├── cache            │  │ - Sesi web per slot │
│ - IsolationLogEntity │  │   └── files            │  │ - Pinned Shortcuts  │
│                      │  │ - sdcard/Android/obb   │  │ - Notif per slot    │
└──────────────────────┘  └────────────────────────┘  └─────────────────────┘
```

#### Model Data & State Inti

- **`ClonedAppEntity`**: Menyimpan `id`, `virtualSlot` (`0`, `1`, `2`, ...), `entryType` (`NATIVE_APP` / `WEB_CONTAINER`), `packageKey` (nama paket Android atau kunci domain web, mis. `com.facebook.lite` atau `web.whatsapp.com`), `displayName` (alias yang bisa diubah), `targetUrl`, `isNotificationsMuted`, `launchCount`, dan `lastLaunchedAt`.
- **`IsolationLogEntity`**: Mencatat peristiwa kloning baru (`virtual/<slot>/<pkg>`), perubahan alias, pembersihan cache slot, pembuatan pintasan, dan status notifikasi.
- **`VirtualTreeNode` (Model Inspektur Memori)**: Representasi hierarki direktori fisik `virtual/<slot>/<pkg>/{cache, files}` dan `sdcard/Android/obb/<pkg>` beserta ukuran byte aktual yang dipindai di `Dispatchers.IO`.

#### Pemetaan Interaksi & Transisi State

- **Menambah Klon Berulang**: Saat pengguna mengkloning `com.facebook.lite`, `CloneRepository` memeriksa slot yang sudah terpakai untuk `packageKey = "com.facebook.lite"` → memilih bilangan bulat terkecil `>= 0` yang belum terpakai (`0`, lalu `1`, lalu `2`) → `VirtualFsManager` membuat folder fisik `virtual/<slot>/com.facebook.lite/{cache, files}` dan `sdcard/Android/obb/com.facebook.lite` → item muncul di grid utama berlabel `v0` / `v1`.
- **Aksi pada Klon**:
  - *Ubah Alias* → memperbarui `displayName` di Room → kartu grid otomatis terbarui.
  - *Bersihkan Cache Virtual* → menghapus isi folder `cache/` di slot klon tersebut & membersihkan cache WebKit profil terkait → ukuran penyimpanan di inspektur pohon ikut diperbarui.
  - *Buat Pintasan* → memanggil `ShortcutManagerCompat.requestPinShortcut` dengan `Intent` menuju `MainActivity` membawa ekstra ID klon; saat dibuka dari pintasan layar utama, JVirtu langsung meluncurkan atau membuka kontainer web klon tersebut.
  - *Hapus Klon* → menghapus entri Room, menghapus folder `virtual/<slot>/<pkg>` (serta `virtual/<slot>` jika kosong dan `obb/<pkg>` jika tidak ada slot lain yang memakainya), dan menghapus profil WebKit slot tersebut.
