# JVirtu — Tahap 7: Engine Virtualisasi Inti, Split APK, Isolasi Sinyal Slot, & Aksi Cepat Ruang

Tahap 7 memperdalam kompatibilitas *Core Virtualization Engine* agar mendukung **instalasi dan eksekusi Split APK penuh** (baik dari aplikasi host Android App Bundle maupun impor berkas `.apk` / `.apks` langsung ke slot), menjamin **isolasi data, `SharedPreferences`, identitas, dan eksekusi multi-instance independen** di `:v0`..`:v19`, memblokir **kebocoran sinyal *Broadcast*, *Alarm*, dan *JobScheduler* lintas slot**, serta menambahkan **kontrol ringkas Rename Ruang, Stop Slot, Impor APK/Split APK, dan Pintasan** pada tab Ruang.

---

### User Review & Critical Decisions

> [!IMPORTANT]
> Seluruh arah rancangan di bawah mengikuti prioritas dan konfirmasi Anda pada sesi klarifikasi Tahap 7.

- **Confirmed Decision 1 — Prioritas Engine Inti, Multi-Instance & Split APK**: Tahap 7 memprioritaskan ketangguhan mesin virtualisasi per slot—meliputi dukungan `splitSourceDirs` dan ekstraksi ABI/DEX/Resources lintas split APK, impor paket `.apk`/`.apks` langsung ke ruang virtual, serta isolasi `SharedPreferences`, konteks, dan identitas antar-instance.
- **Confirmed Decision 2 — Isolasi Ketat Sinyal & Tugas Latar Belakang Per Slot**: *Broadcast*, *JobScheduler* (`job-list.ini`), dan *AlarmManager* ditandai serta disaring ketat per `userId` sehingga sinyal atau jadwal latar belakang di `Virtual 0` tidak pernah bocor atau menimpa `Virtual 1`.
- **Confirmed Decision 3 — Kontrol Ringkas di Tab Ruang**: Tab **Ruang** mendapat tombol **Ubah Nama Ruang** (*Rename*), aksi cepat **Impor APK / Split APK** ke slot aktif, **Stop Slot** (menghentikan seluruh proses aktif di ruang terpilih), serta **Buat Pintasan** per klon.

---

### 1. Overview & Core Concept

- **What It Does**:
  - **Dukungan Split APK & Impor Paket**: Pemindai host membaca seluruh jalur `base.apk` + `splitSourceDirs` (`config.arm64_v8a`, `config.xxhdpi`, modul fitur) saat mengkloning aplikasi dari sistem, sekaligus menyediakan penginstal paket virtual untuk berkas `.apk` atau bundel `.apks`/`.zip` yang dipilih pengguna via pemilih dokumen sistem (SAF) langsung ke ruang virtual tanpa harus terpasang di OS host.
  - **Eksekusi Multi-Instance Stabil**: `DexClassLoader` dan `VirtualResourceLoader` memuat seluruh daftar jalur split APK secara berurutan, sementara `VirtualContextWrapper` mengunci `SharedPreferences` per `(userId, packageName)` agar dua instance aplikasi yang sama di `Virtual 0` dan `Virtual 1` tidak pernah berbagi preferensi, sesi login, ataupun cache.
  - **Isolasi Sinyal & Latar Belakang**: Proxy `IActivityManager` (untuk `registerReceiver` / `sendBroadcast`), `IJobScheduler`, dan `IAlarmManager` memberi tag `userId` pada *intent* internal klon dan memisahkan ID tugas terjadwal di `job-list.ini` per slot.
  - **Kontrol Ringkas Tab Ruang**: Pengguna dapat mengganti label ruang, memasang APK/Split APK ke ruang aktif, menghentikan semua proses dalam satu ruang sekaligus, atau menyematkan pintasan peluncuran slot ke layar utama.
- **Target Audience / Persona**: Pengguna yang menjalankan banyak akun aplikasi modern (termasuk aplikasi Android App Bundle / Split APK) secara paralel dengan kebutuhan isolasi penuh dan manajemen ruang cepat.
- **Key Value**: Menghilangkan kegagalan muat sumber daya/native library pada aplikasi Split APK serta memastikan sinyal latar belakang dan penyimpanan preferensi antar-instance benar-benar kedap.

---

### 2. User Experience & Visual Design

- **Key User Flows**:
  1. **Ubah Nama Ruang**: Di kartu ruang aktif tab **Ruang**, pengguna mengetuk ikon pensil di samping nama ruang, memasukkan label baru (misalnya *Akun Kerja*), dan label diperbarui langsung pada pemilih slot serta berkas profil ruang.
  2. **Instal APK / Split APK ke Ruang**: Dari baris aksi cepat di tab **Ruang**, pengguna mengetuk **Instal APK**, memilih satu atau beberapa berkas `.apk` atau arsip `.apks` lewat pemilih sistem, lalu JVirtu memvalidasi paket, menyalin base + split APK ke root internal paket virtual, memindai ABI, dan mendaftarkannya langsung ke slot aktif.
  3. **Kelola Multi-Instance & Sinyal**: Klon berbasis Split APK menampilkan lencana ringkas jumlah split (mis. `Split x3`); menekan **Luncurkan** membuka instance terisolasi lengkap dengan `SharedPreferences` khusus slot, sementara **Stop Slot** menghentikan semua proses `:vK` dan tugas terjadwal di ruang tersebut.
  4. **Buat Pintasan Slot**: Dari kartu klon, pengguna dapat mengetuk aksi pintasan untuk menyematkan shortcut langsung ke `Virtual <slot>` melalui `ShortcutManagerCompat`.
- **Visual Identity & Theme**:
  - Konsisten dengan tema **Obsidian Telemetry Console** M3 (kartu gelap obsidian, aksen cyan/emerald terverifikasi, ikon Material Symbols *outlined* untuk aksi sekunder dan *filled* untuk aksi utama, target sentuh minimal `48.dp`).
  - Baris aksi cepat ditempatkan rapi di bawah kartu telemetri ruang aktif sebagai chip aksi berjarak lega (`8.dp` grid) agar tab **Ruang** tetap bersih dan mudah dipindai.
- **Interactive Feedback & Motion**:
  - Dialog ringkas *Rename Ruang* dengan validasi nama tidak kosong, indikator progres saat memproses impor Split APK, dan *snackbar* status setelah setiap operasi selesai.

---

### 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Kloning & Eksekusi Multi-Jalur untuk Split APK (`DexPathList` + `AssetManager`)**:
  - *Chosen Approach*: Menyimpan daftar terurut `splitApkPaths` per paket di `package.ini` dan `packages.ini`, menyalin berkas APK yang diimpor ke root internal `app/<pkg>/`, lalu menggabungkan seluruh jalur APK dengan `File.pathSeparator` ke `DexClassLoader` serta memanggil `addAssetPath` untuk setiap split di `VirtualResourceLoader`.
  - *Why*: Sebagian besar aplikasi modern di Android 10–15 didistribusikan sebagai App Bundle (Split APK); memuat `base.apk` saja menyebabkan `Resources.NotFoundException` atau `UnsatisfiedLinkError` untuk pustaka native di `split_config.arm64_v8a.apk`.
  - *Alternatives Considered*: Hanya membaca `applicationInfo.sourceDir`, yang akan gagal pada aplikasi multi-split.
- **Decision 2 — Impor APK via Android SAF (`OpenMultipleDocuments`) Tanpa Izin Penyimpanan Luas**:
  - *Chosen Approach*: Memanfaatkan pemilih dokumen standar Android (SAF) agar pengguna dapat memilih `.apk` tunggal, banyak berkas APK (base + splits), atau bundel `.apks` lokal untuk dipasang ke ruang virtual.
  - *Why*: Bebas dari izin penyimpanan luas (`READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`) dan mematuhi kebijakan privasi Android modern.
  - *Alternatives Considered*: Meminta izin akses seluruh penyimpanan berkas, yang berisiko ditolak oleh kebijakan Play dan sistem Android 11–15.
- **Decision 3 — Penandaan & Penyaringan Sinyal Ketat Per `userId` (`Job`, `Alarm`, `Broadcast`)**:
  - *Chosen Approach*: Menambahkan atribut pemilik slot (`userId`) pada pendaftaran *JobScheduler* di `job-list.ini`, memetakan ulang ID *Job* & tag *Alarm* per `(userId, packageName, originalId)`, serta membungkus `BroadcastReceiver`/pengiriman broadcast internal agar broadcast milik `Virtual 0` diblokir oleh filter slot `Virtual 1`.
  - *Why*: Mencegah dua klon dari aplikasi pesan/sosial yang sama saling memicu sinkronisasi silang atau menimpa alarm/pekerjaan latar belakang satu sama lain.
  - *Alternatives Considered*: Berbagi jadwal `JobScheduler` dan `BroadcastReceiver` apa adanya di bawah UID host JVirtu, yang akan menimbulkan tabrakan ID job dan kebocoran *intent* antar-ruang.

---

### 4. Technical Architecture & Data Strategy *(Technical Reference)*

#### Arsitektur Engine Inti, Split APK, & Isolasi Sinyal Slot

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                    Tab Ruang (Kontrol Ringkas Tahap 7)                      │
│  [Rename Ruang]  [Instal APK / Split APK]  [Stop Slot]  [Pintasan Klon]     │
└──────────────────────────┬─────────────────────────────┬────────────────────┘
                           │                             │
                           ▼                             ▼
┌────────────────────────────────────┐   ┌────────────────────────────────────┐
│  VirtualApkInstaller (Base+Splits) │   │  VirtualEnvironmentManager         │
│  • Baca splitSourceDirs host / SAF │   │  • renameSpace(userId, newLabel)   │
│  • Ekstrak .apks & ABI per split   │   │  • Persistensi metadata split APK  │
│  • Simpan ke app/<pkg>/ internal   │   │  • ShortcutManagerCompat slot pin  │
└──────────────────────────┬─────────┘   └────────────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│           Runtime Multi-Instance Terisolasi (:v0 .. :v19) — Tahap 7         │
│                                                                             │
│  1. VirtualClassLoader & Split Resource Injection                           │
│     • DexClassLoader(base.apk : split_1.apk : split_2.apk, optDir, libDirs) │
│     • AssetManager.addAssetPath() untuk base + seluruh split APK            │
│     • VirtualContextWrapper SharedPreferences terkunci: jv_u<slot>_<pkg>    │
│                                                                             │
│  2. VirtualBackgroundIsolation (Strict Per-Slot Boundary)                   │
│     • Broadcast Router: segel intent internal dengan slot userId & filter   │
│     • JobScheduler Hook: hash jobId per slot + simpan ke job-list.ini       │
│     • AlarmManager Hook: tag pending operation & cancel penuh saat Stop     │
└─────────────────────────────────────────────────────────────────────────────┘
```

#### Data Model & State

- **InstalledHostApp & PersistedPackageMeta Extension**: Ditambah `splitApkPaths: List<String>` untuk melacak berkas split APK selain `apkPath` utama.
- **VirtualJobRecord**: `userId`, `packageName`, `originalJobId`, `virtualJobId`, `serviceClass`, `intervalMillis`, `updatedAt` untuk persistensi di `job-list.ini`.
- **UI State Extension (`JVirtuUiState`)**: Menambahkan status aksi impor APK (`isImportingApk`) serta aksi `renameSpace`, `importApkToActiveSpace`, `stopActiveSpaceProcesses`, dan `pinCloneShortcut`.

#### Interactive Component & State Mapping

- **Tombol Ubah Nama Ruang**: Membuka dialog input nama -> validasi teks -> `renameSpace(userId, label)` memperbarui `userlist.xml`, `<userId>.xml`, dan menyegarkan daftar slot.
- **Tombol Instal APK / Split APK**: Memicu pemilih dokumen multi-berkas (`.apk`, `.apks`, `.zip`) -> menyalin & mengurai metadata paket secara asinkron di IO dispatcher -> otomatis mendaftarkan klon ke ruang aktif dan menyegarkan daftar klon + aturan path native.
- **Tombol Stop Slot**: Memanggil `forceStopSpace(activeUserId)` untuk menghentikan seluruh proses `:vK`, membatalkan notifikasi slot, serta membatalkan jadwal *Job/Alarm* milik ruang aktif.
- **Aksi Pintasan Klon**: Mengemas `VirtualLaunchRequest` ke intent pintasan yang disematkan ke peluncur perangkat agar satu ketukan dari Home Screen langsung membuka klon pada slot dan mode jendela pilihannya.
