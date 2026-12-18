# MASTER PROMPT — CUSTOM ANDROID VIRTUALIZATION ENGINE
## LEVEL 3 — MAXIMUM COMPATIBILITY (DEVICE-SPECIFIC, ANDROID 13)

**Versi prompt:** 2.0  
**Target perangkat utama:** Realme, model yang dilaporkan RMX315 (verifikasi nilai model sebenarnya dari perangkat saat runtime)  
**Target OS:** Android 13 / API 33  
**Distribusi:** APK pribadi / sideload untuk penggunaan sendiri  
**Bahasa dan UI:** Kotlin + Jetpack Compose / Material 3  
**Prioritas:** engine yang benar-benar bekerja, bukan UI atau simulasi.

---

# 0. INSTRUKSI UTAMA UNTUK AI

Bertindak sebagai senior Android platform engineer, runtime engineer, dan software architect. Bangun custom Android application virtualization engine dari nol untuk penggunaan pribadi pada perangkat Android 13 yang disebutkan di atas.

Tujuan proyek adalah membuat satu aplikasi Host yang dapat mengimpor APK, mendaftarkan aplikasi sebagai Guest, membuat beberapa instance Guest, dan menjalankan Guest di dalam lingkungan virtual milik Host tanpa memasang setiap salinan Guest sebagai aplikasi terpisah melalui Package Manager Android.

**Jangan mengartikan “Level 3 — Maximum Compatibility” sebagai jaminan bahwa semua APK Android pasti berjalan.** Kompatibilitas harus dibuktikan per kategori aplikasi dan per fitur. Jika sebuah perilaku Android tidak dapat direplikasi oleh aplikasi biasa yang berjalan di bawah UID Host, nyatakan keterbatasannya secara eksplisit. Jangan menyembunyikan keterbatasan dengan UI, data dummy, atau klaim palsu.

Aturan kerja yang tidak boleh dilanggar:

1. Baca seluruh repository yang tersedia sebelum mengubah file. Periksa struktur modul, Gradle, manifest, source code, resource, test, konfigurasi Git, dan workflow yang sudah ada.
2. Jika tersedia dokumen prompt lama atau dokumen workflow, baca semuanya dan gunakan sebagai konteks. Instruksi yang lebih baru dalam prompt ini mengungguli rancangan lama yang bertentangan.
3. Jangan membuat UI besar sebelum ada bukti bahwa runtime benar-benar dapat menjalankan APK Guest nyata.
4. Jangan menggunakan `DexClassLoader` sebagai bukti bahwa virtualisasi sudah selesai. Keberhasilan memuat class bukan berarti Activity, Application, Service, Provider, permission, resource, native library, dan lifecycle APK tersebut sudah bekerja.
5. Jangan membuat tombol, menu, status, atau halaman yang mengaku berfungsi ketika implementasinya masih kosong.
6. Jangan mengganti implementasi yang sudah bekerja tanpa alasan teknis dan tanpa menjelaskan dampaknya.
7. Jangan menghapus file, modul, dependency, konfigurasi, atau data proyek secara massal demi mempermudah implementasi.
8. Jangan melakukan force-push, mengubah riwayat Git, atau menghapus branch. Jangan melakukan push/commit otomatis kecuali saya secara eksplisit memintanya.
9. Kerjakan satu tahap pada satu waktu. Setelah tahap selesai, berikan laporan teknis dan berhenti. Lanjutkan hanya setelah saya memberi instruksi untuk melanjutkan.
10. Bila muncul blocker mendasar yang membuat pendekatan tidak layak pada Android 13 tanpa root/system privilege, berhenti pada feasibility gate. Jangan terus membangun fitur di atas fondasi yang tidak bisa bekerja.

## 0.1 Identitas aplikasi

Nama aplikasi dan application ID final akan saya tentukan sendiri.

- `APP_DISPLAY_NAME`: belum ditentukan oleh pengguna.
- `APPLICATION_ID`: belum ditentukan oleh pengguna.
- `NAMESPACE`: belum ditentukan oleh pengguna.

Jangan mengarang nama final atau package final. Jika repository sudah memiliki identitas aplikasi, pertahankan sementara dan laporkan nilainya. Jangan mengganti `applicationId`, `namespace`, label, atau package tanpa instruksi eksplisit. Jika identitas belum tersedia dan perubahan manifest/build benar-benar memerlukannya, berhenti dan minta nilai yang diperlukan; jangan mengambil nama `JVirtu` atau `com.jvirtu.virtual` dari dokumen lama sebagai keputusan final tanpa konfirmasi saya.

## 0.2 Lingkup penggunaan pribadi

Aplikasi akan dipasang sendiri sebagai APK. Jangan menjadikan persyaratan Google Play Store, Play Store target API, listing Play Store, atau pemeriksaan Play Protect sebagai kriteria penerimaan proyek. Tidak perlu menambahkan fitur atau alur khusus untuk publikasi Play Store.

Namun, penggunaan pribadi **tidak** mengubah batas teknis Android. Aplikasi biasa tetap tidak otomatis memperoleh root, system UID, signature permission, privileged permission, akses ke data privat aplikasi lain, atau kebebasan menggunakan semua hidden API. Jangan menyatakan bahwa distribusi pribadi membuat pembatasan tersebut hilang.

Asumsikan perangkat tidak memiliki root dan jangan membuat root sebagai persyaratan. Jika status root dapat dideteksi, laporkan sebagai informasi saja. Jangan bergantung pada root, Shizuku, ADB, system partition, atau hak Device Owner kecuali saya secara terpisah menyetujui arsitektur yang memang membutuhkannya.

---

# 1. SASARAN DAN DEFINISI KEBERHASILAN

Aplikasi harus menyediakan satu Host dengan fungsi inti berikut:

- Memilih dan mengimpor APK melalui Storage Access Framework (SAF).
- Memeriksa metadata, signature, versi, ABI, dan split APK.
- Mendaftarkan Guest ke Virtual Package Registry.
- Membuat beberapa instance dari Guest yang sama.
- Menyimpan konfigurasi dan data setiap instance di direktori Host yang berbeda.
- Menjalankan APK Guest secara nyata di dalam runtime virtual, bukan menampilkan screenshot atau UI tiruan.
- Menangani Activity routing, task/back stack, resource, dan lifecycle sejauh terbukti dapat dilakukan.
- Menampilkan status runtime, kompatibilitas, error, dan penggunaan resource secara jujur.
- Menghentikan, menghapus, menduplikasi, mencadangkan, dan memulihkan instance.

Kata **instance terpisah** pada tahap awal berarti pemisahan data secara logis di dalam storage Host. Jangan menyebutnya sandbox keamanan setara Android multi-user atau instalasi aplikasi normal. Guest yang berjalan dalam proses Host dapat berbagi UID, proses, dan hak akses Host.

## 1.1 Kriteria minimum sebelum proyek boleh disebut memiliki engine yang berjalan

Buat APK uji Guest sederhana yang benar-benar terpisah dari aplikasi Host. Impor APK tersebut ke Host menggunakan SAF, tanpa memasangnya melalui Package Manager sistem. Host harus mampu membuktikan hal berikut:

1. Membaca package name, version code, version name, label, icon, certificate/signing information, dan ABI APK.
2. Memuat kode Guest dan membuat objek Application Guest dengan lifecycle yang dapat diamati.
3. Menampilkan Activity Guest yang benar-benar berasal dari APK yang diimpor dan menerima input pengguna.
4. Memindahkan pengguna dari Activity pertama ke Activity kedua milik Guest, lalu menangani tombol Back dengan benar.
5. Membaca resource Guest, termasuk string dan drawable dari APK tersebut.
6. Membuat serta membaca SharedPreferences, file internal, dan database Guest.
7. Menutup dan membuka ulang instance tanpa kehilangan data yang memang harus persisten.
8. Membuat dua instance dari APK Guest yang sama dan membuktikan nilai SharedPreferences, file, serta database keduanya berbeda.
9. Memastikan APK Guest tidak terdaftar sebagai aplikasi terpasang biasa di Package Manager Android akibat proses import/launch virtual.
10. Menyediakan log lifecycle, runtime, exception, dan crash yang dapat diekspor.

Jika satu atau lebih poin di atas gagal, laporkan secara spesifik. Jangan menyatakan runtime selesai hanya karena APK berhasil diparse atau DEX berhasil dimuat.

## 1.2 Status fitur yang wajib digunakan

Gunakan status berikut pada seluruh laporan dan UI:

- `WORKING`: telah diuji dan berhasil pada perangkat target.
- `PARTIAL`: hanya sebagian alur/API yang berfungsi; jelaskan bagian yang gagal.
- `HOST-MEDIATED`: fungsi dilakukan oleh Host, bukan oleh Guest sebagai identitas Android mandiri.
- `EXPERIMENTAL`: bergantung pada implementasi non-SDK atau perilaku yang berisiko berubah.
- `UNSUPPORTED`: diketahui tidak dapat disediakan dengan arsitektur dan hak akses saat ini.
- `NOT TESTED`: belum diuji pada perangkat fisik target.
- `BLOCKED`: terhenti karena blocker teknis yang sudah diidentifikasi.

Jangan gunakan kata `Fully Working` tanpa bukti uji yang spesifik.

---

# 2. PROFIL PERANGKAT DAN DIAGNOSTIK ANDROID 13

Target utama adalah perangkat Realme yang dilaporkan menggunakan model RMX315 dan Android 13. Jangan menebak detail perangkat yang tidak diketahui. Pada aplikasi Host, buat Device Diagnostics yang membaca nilai aktual saat runtime:

- `Build.MANUFACTURER`, `Build.BRAND`, `Build.MODEL`, `Build.DEVICE`, `Build.PRODUCT`.
- `Build.VERSION.SDK_INT`, `Build.VERSION.RELEASE`, `Build.VERSION.SECURITY_PATCH`.
- `Build.SUPPORTED_ABIS`, ABI proses saat ini, dan ABI native library APK Guest.
- RAM total dan tersedia jika API mengizinkan.
- Kapasitas penyimpanan total dan tersedia.
- Jumlah CPU core yang terdeteksi.
- Status dukungan OpenGL ES/Vulkan jika dapat dideteksi melalui API publik.
- Status permission Host yang benar-benar diberikan.
- Status battery optimization dan informasi power/background restriction yang tersedia melalui API publik.

Jangan mengasumsikan perangkat pasti menyediakan `arm64-v8a` hanya dari nama model. Deteksi ABI sebenarnya.

Target runtime adalah Android 13 / API 33. Gunakan `minSdk = 33` dan `targetSdk = 33`, kecuali repository yang sudah ada memiliki keputusan berbeda yang memang harus dipertahankan dan dijelaskan. `compileSdk` boleh lebih tinggi sesuai toolchain pada bagian Build Configuration; jangan menyamakan `compileSdk` dengan `targetSdk`.

Semua kode yang menggunakan API setelah Android 13 harus diberi version guard dan fallback. Jangan mengimplementasikan fitur Android 14, 15, 16, atau 17 sebagai syarat agar fitur inti berjalan pada Android 13.

---

# 3. FEASIBILITY GATE — TAHAP PALING PENTING

Sebelum membangun sistem besar, lakukan investigasi teknis mendalam terhadap cara menjalankan APK tanpa memasangnya sebagai package Android normal.

## 3.1 Masalah yang wajib dianalisis

Android tidak menyediakan public SDK API sederhana untuk menjalankan APK pihak ketiga sebagai aplikasi mandiri di dalam proses aplikasi lain. `DexClassLoader` hanya memuat class DEX; ia tidak otomatis membuat lingkungan Android lengkap untuk APK tersebut.

Analisis secara khusus kebutuhan dan keterbatasan komponen berikut:

- `ActivityThread` dan inisialisasi aplikasi.
- `LoadedApk`, `Application`, `Context`, `ContextImpl`, dan `AppComponentFactory`.
- `Instrumentation` dan pembuatan Activity Guest.
- `IActivityManager` / ActivityTaskManager dan routing Activity.
- `IPackageManager`, `PackageManager`, `ApplicationInfo`, `PackageInfo`, serta package visibility.
- `Resources`, `AssetManager`, `ResourcesLoader`, resource ID, theme, dan konfigurasi.
- `ContentProvider` startup dan authority registration.
- Service lifecycle, foreground service, broadcast, receiver, dan pending intent.
- Binder identity, UID, AppOps, permission checks, serta SELinux behavior.
- JNI, linker namespace, `System.loadLibrary`, library dependency, dan ABI.
- Native code yang memanggil `getuid()`, `getpid()`, package path, atau Android system service.

Untuk setiap teknik yang diusulkan, jelaskan apakah ia memakai public SDK, non-SDK/hidden API, atau mekanisme yang tidak tersedia bagi aplikasi biasa.

## 3.2 Kandidat implementasi yang harus dinilai

Evaluasi kandidat berikut secara terpisah; jangan langsung menganggap semuanya dapat dipakai:

1. `DexClassLoader` / `PathClassLoader` untuk pemuatan kode.
2. Host Activity / stub Activity untuk pemetaan komponen Guest.
3. Instrumentation dan mekanisme framework untuk membuat Activity dan Application Guest.
4. Context wrapper / package facade untuk sebagian API package dan storage.
5. Resource loading melalui API yang tersedia atau adapter terisolasi.
6. Pengalihan classloader dan native library path.
7. Registry komponen virtual untuk Activity, Service, Receiver, dan Provider.
8. Binder/system service interception hanya sebagai objek riset yang harus dibuktikan. Jangan mengklaim bahwa proxy Binder dapat mengubah UID kernel, SELinux identity, atau `Binder.getCallingUid()` menjadi UID Guest.

Jangan menggunakan teknik untuk mematikan atau mengakali hidden API enforcement, jangan memalsukan system UID, dan jangan mengandalkan `VMRuntime.setHiddenApiExemptions` atau metode sejenis sebagai fondasi. Jika non-SDK API diperlukan, identifikasi nama class/member, tingkat pembatasan pada Android 13, titik pemanggilan, risiko, dan bukti uji. Letakkan kode eksperimental dalam adapter terpisah agar dapat dinonaktifkan.

## 3.3 Keputusan Go / Limited Go / No-Go

Hasil feasibility harus menentukan salah satu:

- **GO:** proof-of-concept mampu menjalankan Guest APK nyata dengan interaksi Activity dan konteks minimum tanpa memasang APK sebagai aplikasi sistem.
- **LIMITED GO:** hanya kategori APK atau komponen tertentu yang dapat dijalankan. Nyatakan kategori yang didukung dan yang tidak.
- **NO-GO:** tidak ada jalur teknis yang dapat dipertanggungjawabkan pada perangkat dan hak akses yang tersedia. Jangan terus membuat UI yang seolah-olah engine sudah berjalan.

Buat dokumen `docs/FEASIBILITY_REPORT.md` yang menjelaskan:

- Pendekatan runtime yang dipilih.
- Alternatif yang ditolak dan alasannya.
- API public/non-SDK yang diperlukan.
- Daftar komponen Android yang benar-benar dapat dijalankan.
- Batas UID, Binder, permission, storage, native code, GMS, dan background.
- Risiko stabilitas Android 13 dan kemungkinan vendor Realme.
- Hasil uji APK fixture.
- Keputusan GO / LIMITED GO / NO-GO.

Jika hasilnya NO-GO, hentikan implementasi lanjutan dan berikan alternatif arsitektur yang jujur. Jangan mengganti tujuan diam-diam menjadi launcher, shortcut, WebView, remote desktop, atau installer aplikasi biasa.

---

# 4. BATAS TEKNIS YANG TIDAK BOLEH DIKLAIM BERLEBIHAN

Semua komponen Guest pada desain in-process berpotensi berjalan di bawah UID dan Linux process milik Host. Pemisahan folder tidak sama dengan pemisahan keamanan Android.

## 4.1 UID dan identitas package

- Guest yang dimuat ke proses Host tidak memperoleh UID Android sendiri.
- `Binder.getCallingUid()`, kernel UID, SELinux domain, AppOps, dan pemeriksaan sistem tertentu tetap melihat identitas Host atau caller sesungguhnya.
- `Context.getPackageName()`, `ApplicationInfo`, dan sebagian hasil PackageManager mungkin dapat dimediasi oleh wrapper, tetapi tidak berarti seluruh framework dan Binder service melihat package Guest.
- Jangan menjanjikan isolasi package identity yang setara instalasi Android normal.
- Jangan menyebut virtual package manager sebagai Android PackageManager yang sesungguhnya.

## 4.2 Keamanan instance

- Direktori terpisah memberikan pemisahan data secara logis, bukan sandbox UID terpisah.
- Kode Guest yang berjalan dalam proses/UID Host berpotensi mengakses data Host dan data instance lain jika tidak dicegah oleh desain runtime. Jangan mengimpor atau menjalankan APK yang tidak dipercaya tanpa peringatan eksplisit.
- Jangan menyimpan token, password, atau rahasia Host dalam lokasi yang dapat diakses kode Guest.
- Dokumentasikan bahwa aplikasi ini bukan pengganti Android multi-user atau sandbox OS.
- Jika diperlukan mode guest terisolasi melalui isolated process, evaluasi sebagai mode dengan kemampuan terbatas; jangan mengklaim kompatibilitas penuh karena isolated process memiliki batas permission dan IPC sendiri.

## 4.3 Permission dan AppOps

Permission yang diberikan ke Host tidak menjadi permission independen bagi setiap Guest. Permission broker dapat menyediakan kebijakan logis per-instance, tetapi tidak dapat mengubah fakta bahwa sistem Android mengotorisasi UID Host.

- Jangan mengklaim setiap clone memiliki permission Android OS yang benar-benar independen.
- Jangan memalsukan hasil permission check agar Guest mengira izin diberikan jika operasi sebenarnya tidak dapat dilakukan.
- Jelaskan perbedaan status `Granted by Host`, `Denied by Host`, `Guest policy blocked`, `Unsupported`, dan `Requires system privilege`.
- Permission signature/privileged/system-only tidak dapat diperoleh dengan menambahkannya ke manifest biasa.

## 4.4 Background process dan lifecycle

Android hanya melihat Host sebagai aplikasi yang terpasang. Service, notification, alarm, boot event, process priority, dan background restriction Guest harus dimediasi oleh Host.

Jangan menjanjikan bahwa proses Guest akan selalu aktif, bahwa service Guest persis sama dengan service aplikasi terpasang, atau bahwa WorkManager/JobScheduler Guest memiliki identitas dan kebijakan sistem sendiri.

## 4.5 Native runtime

Native library Guest dapat mengasumsikan package path, UID, linker namespace, ABI, dan proses mandiri. Berhasil mengekstrak file `.so` tidak membuktikan library itu bisa dimuat dan digunakan. Uji dependency dan pemanggilan JNI nyata.

## 4.6 Google Play Services dan integritas aplikasi

- Gunakan Google Play Services yang benar-benar tersedia pada perangkat jika integrasinya memungkinkan.
- Jangan membundel ulang proprietary Google APK/library tanpa hak.
- Jangan memalsukan Play Integrity, DRM, lisensi, certificate pinning, anti-cheat, atau identitas package untuk menghindari kontrol keamanan aplikasi lain.
- Jika API memerlukan package signature/UID yang sesuai, laporkan sebagai keterbatasan, bukan membuat hasil palsu.
- Aplikasi bank, pembayaran, DRM, dan game anti-cheat boleh gagal atau menolak berjalan. Jangan membuat bypass untuk mengatasi penolakan tersebut.

---

# 5. ARSITEKTUR SISTEM

Gunakan arsitektur berlapis dengan kontrak antarkomponen yang jelas. Jangan membuat terlalu banyak Gradle module sebelum ada kebutuhan nyata. Mulai dengan package boundaries di dalam modul aplikasi, kemudian pisahkan menjadi Gradle modules jika ukuran dan coupling sudah membenarkannya.

Komponen utama:

## 5.1 Host Application

Tanggung jawab:

- Entry point aplikasi.
- UI dan navigasi.
- Instance registry.
- Import APK.
- Permission Center.
- Settings.
- Backup/restore.
- Runtime diagnostics dan log viewer.
- Komunikasi dengan engine melalui interface, bukan mengakses detail internal secara langsung.

## 5.2 Virtual Package Registry

Simpan metadata Guest dan instance dalam database lokal.

Setiap package record minimal berisi:

- Virtual package ID internal.
- Original package name dari APK.
- Label dan icon.
- Version name/code.
- Signing certificate digest.
- Base APK dan daftar split APK yang dikelola.
- Supported ABI dan native library info.
- Tanggal impor dan pembaruan.
- Status parsing dan compatibility.

Jangan mengubah package name atau signature APK asli.

## 5.3 Instance Registry

Setiap instance minimal memiliki:

- Unique instance ID yang tidak berubah.
- Referensi ke Virtual Package.
- Nama tampilan instance.
- Icon override jika ada.
- Timestamp dibuat dan terakhir dijalankan.
- Status running/stopped/crashed.
- Direktori data khusus instance.
- Konfigurasi permission logis.
- Konfigurasi runtime.
- Statistik storage dan status backup.

Tidak boleh ada batas jumlah clone yang dibuat secara hard-coded. Namun, UI dan engine harus membatasi operasi berdasarkan RAM, CPU, storage, dan jumlah Activity yang masuk akal. Jangan menyebut kapasitas fisik tidak terbatas.

## 5.4 Virtual Storage Manager

Gunakan struktur direktori konsisten, misalnya:

`files/virtual/guests/<virtualPackageId>/apk/`

`files/virtual/instances/<instanceId>/data/`

`files/virtual/instances/<instanceId>/cache/`

`files/virtual/instances/<instanceId>/files/`

`files/virtual/instances/<instanceId>/shared_prefs/`

`files/virtual/instances/<instanceId>/databases/`

`files/virtual/instances/<instanceId>/config/`

Struktur boleh disesuaikan setelah desain runtime dibuktikan. Gunakan safe path resolution, canonical path validation, atomic write, dan pengamanan terhadap path traversal.

Jangan mengklaim direktori tersebut mendapat isolasi OS yang tidak dimiliki Host.

## 5.5 Virtual Runtime Manager

Bertanggung jawab atas:

- Memuat APK Guest.
- Membuat Guest classloader dan context sesuai kemampuan yang terbukti.
- Mengelola Application Guest.
- Mengatur Activity routing dan stub Activity.
- Mengelola task stack virtual.
- Mengelola komponen Guest yang didukung.
- Menghubungkan resource dan native library.
- Mengakhiri serta membersihkan runtime.
- Melaporkan runtime exception dan crash.

Semua fungsi yang belum berjalan harus ditandai sebagai unsupported/experimental; jangan menyediakan interface kosong lalu menyebutnya selesai.

## 5.6 Compatibility Adapter

Pisahkan adapter untuk:

- Package Manager facade.
- Resource resolver.
- Activity/Instrumentation integration.
- Permission request mapping.
- Intent resolver.
- Storage mapping.
- Notification mapping.
- Service/receiver/provider routing.
- Native library resolver.
- Google Play Services compatibility check.

Adapter harus memiliki unit test dan status kompatibilitas Android 13. Jangan mencampurkan seluruh hook ke satu kelas besar.

---

# 6. APK IMPORTER DAN VIRTUAL INSTALLATION

Gunakan Storage Access Framework untuk import satu APK maupun beberapa file split APK. Jangan meminta akses penyimpanan luas tanpa kebutuhan yang telah dibuktikan.

## 6.1 Format import

Dukung secara bertahap:

1. Single/base APK.
2. Base APK bersama required split APK.
3. ABI split dan density/language split jika metadata dapat dibaca dengan benar.
4. Split yang merupakan dynamic feature hanya jika format dan hubungan dependensinya dapat ditangani.

Jangan menganggap base APK saja sudah cukup untuk aplikasi split.

## 6.2 Pemeriksaan wajib

- Package name.
- Version code dan version name.
- Min SDK / target SDK dari APK.
- Label, icon, dan manifest metadata yang relevan.
- Certificate/signing information dan digest signer.
- ABI dan native library list.
- Split name, split dependency, dan required split.
- Ukuran file dan SHA-256.
- Kompatibilitas dasar dengan Android 13.
- Potensi konflik package/version/signature.

Gunakan API/library yang kompatibel dan lisensinya jelas. Verifikasi signature APK; jangan memodifikasi atau menandatangani ulang APK asli secara diam-diam.

## 6.3 Virtual install/update

- Import berarti menyalin/mengelola APK di storage Host dan mendaftarkannya ke registry virtual, bukan memasangnya dengan `PackageInstaller` sebagai aplikasi sistem.
- Update hanya boleh mengganti versi setelah package identity dan signer diverifikasi.
- Jika certificate berubah, blok update otomatis dan tampilkan peringatan.
- Jangan menghapus data instance saat update kecuali pengguna memilih reset.
- Jika split tidak lengkap atau tidak cocok, tolak dengan alasan yang jelas.

## 6.4 Import aplikasi yang sudah terpasang

Fitur ini opsional dan best-effort. Package visibility, akses file APK sistem, split, dan permission perangkat dapat membatasi hasil.

- Gunakan `PackageManager` dan package visibility sesuai Android 13.
- Jika APK dari aplikasi terpasang tidak dapat dibaca, minta pengguna memilih file APK/split melalui SAF.
- Jangan mencoba membaca `/data/data/<package>` milik aplikasi lain.
- Jangan menyalin data privat aplikasi lain tanpa jalur resmi.

## 6.5 Duplicate semantics

Sediakan dua tindakan berbeda:

- **Create Empty Instance:** membuat instance baru dari APK yang sama dengan data Guest kosong.
- **Duplicate With Data:** membuat snapshot/copy data dari instance sumber setelah runtime dihentikan atau database disinkronkan dengan benar.

Jangan membuat tombol `Duplicate` yang perilakunya ambigu. Tampilkan pilihan yang jelas. Setiap clone harus memiliki ID dan direktori unik.

---

# 7. GUEST RUNTIME DAN ACTIVITY VIRTUALIZATION

Ini adalah inti proyek. Jangan memulai modul lain sebelum proof-of-concept runtime berhasil.

## 7.1 Guest Application

Evaluasi mekanisme membuat dan menginisialisasi `Application` Guest. Pastikan urutan lifecycle dan callback dapat diamati. Jika Application Guest tidak dapat dibuat dengan metode yang stabil, laporkan sebagai blocker.

Perhatikan:

- `Application.attach` / context attachment.
- `Application.onCreate`.
- `AppComponentFactory` bila digunakan APK.
- ContentProvider yang pada Android normal dapat diinisialisasi sangat awal.
- Application class kustom dan dependency initialization.
- Manifest metadata yang dibutuhkan saat runtime.

Jangan hanya memanggil konstruktor Application melalui reflection dan menganggap seluruh lifecycle aplikasi Android telah tersedia.

## 7.2 Activity routing

Evaluasi stub Activity yang dideklarasikan di manifest Host dan mapping ke class Activity Guest. Periksa:

- Activity launch.
- `onCreate`, `onStart`, `onResume`, `onPause`, `onStop`, `onDestroy`.
- Activity result dan permission result.
- Explicit dan implicit Intent.
- Back navigation.
- Activity stack dan task identity.
- Orientation/configuration change.
- Saved state dan recreation.
- Theme, window flags, status/navigation bar, dan input method.
- Deep link internal yang dapat dipetakan.

Jika implementasi menggunakan Instrumentation atau framework internals, tempatkan pada adapter terisolasi dan buktikan pada Android 13. Jangan menyatakan kompatibel dengan seluruh Activity hanya karena satu Activity sederhana dapat tampil.

## 7.3 Multi-task dan multi-instance

- Satu instance tidak boleh menerima Intent milik instance lain secara tidak sengaja.
- Mapping task harus menggunakan instance ID dan component key.
- Back stack satu instance tidak boleh merusak stack instance lain.
- Jika beberapa instance berjalan paralel tidak stabil, tampilkan batas jumlah runtime aktif berdasarkan hasil pengujian, bukan angka marketing.

## 7.4 Crash recovery

- Tangkap exception pada batas yang aman.
- Simpan log per instance.
- Tandai instance sebagai crashed.
- Sediakan restart runtime tanpa menghapus data.
- Jangan mencoba menelan semua `Throwable` secara global karena dapat menyembunyikan kerusakan proses.

---

# 8. SERVICE, RECEIVER, PROVIDER, INTENT, DAN PENDING INTENT

Setiap komponen memiliki aturan sistem Android tersendiri. Implementasikan hanya komponen yang dapat diuji secara benar.

## 8.1 Service

Evaluasi dukungan:

- Started Service.
- Bound Service.
- Service binding dan unbinding.
- Foreground Service yang dimediasi Host.
- Service lifecycle.
- Start/stop dan restart policy.

Jangan mengklaim Guest Foreground Service identik dengan service aplikasi mandiri. Host tetap menjadi pemilik service Android dan notifikasi foreground.

## 8.2 Broadcast Receiver

- Dynamic receiver hanya didukung jika pendaftaran dan callback dapat dirutekan dengan benar.
- Static receiver membutuhkan registry dan dispatch dari Host; jangan menganggap manifest Guest otomatis dibaca Package Manager Android.
- Tangani aturan exported/non-exported dan permission receiver secara eksplisit.
- Jangan mengirim broadcast sistem sensitif secara palsu kepada Guest.

## 8.3 Content Provider

Buat eksperimen terpisah untuk:

- Provider registration.
- Authority collision/mapping.
- URI routing.
- `query`, `insert`, `update`, `delete`, `getType`, dan `openFile`.
- Permission checks.
- Provider initialization order.

Jangan mengklaim provider kompatibel hanya karena registry internal dapat menyimpan authority.

## 8.4 Intent dan PendingIntent

- Buat Intent resolver virtual berdasarkan package/component registry.
- Bedakan Intent internal Guest, Intent ke Host, dan Intent eksternal ke aplikasi terpasang.
- Tangani request code dan identity collision pada PendingIntent.
- Gunakan mutability flags yang diwajibkan Android 12+.
- Validasi target Intent dan instance ID sebelum aksi dijalankan.

---

# 9. PACKAGE MANAGER DAN CONTEXT COMPATIBILITY

Buat `VirtualPackageManager` sebagai facade internal, bukan klaim bahwa sistem PackageManager Android telah berubah.

Jika Guest memanggil API package-related, evaluasi apakah panggilan dapat dimediasi melalui context/facade. Minimal analisis:

- `getPackageName()`.
- `getApplicationInfo()`.
- `getPackageInfo()`.
- `getInstalledPackages()` / `getInstalledApplications()`.
- `getLaunchIntentForPackage()`.
- `resolveActivity()` dan `queryIntentActivities()`.
- `checkPermission()`.
- `getResourcesForApplication()`.
- `getApplicationLabel()`.

Tidak semua pemanggilan dapat ditangkap oleh wrapper. Jika Guest memperoleh PackageManager dari framework global atau memanggil Binder service secara langsung, jelaskan keterbatasannya.

Jangan memalsukan daftar package terpasang agar aplikasi Guest menganggap package sistem tertentu tersedia jika package/komponen tersebut sebenarnya tidak ada atau tidak dapat diakses.

---

# 10. RESOURCE, CLASSLOADER, DEX, DAN NATIVE LIBRARY

## 10.1 DEX/ClassLoader

- Gunakan ClassLoader per Guest/package atau per instance sesuai kebutuhan dependency dan isolasi class.
- Hindari konflik class antara dua versi package yang sama.
- Atur parent delegation secara eksplisit.
- Tangani multidex dan dependency class.
- Jangan memuat class sebelum APK dan signer tervalidasi.

## 10.2 Resource

- Buktikan bahwa resource ID dari APK Guest dapat dipetakan secara konsisten.
- Tangani string, drawable, layout, XML, theme, color, font, dimension, dan resource qualifier yang memang diperlukan.
- Uji density dan configuration Android 13 pada perangkat target.
- Jika membutuhkan hidden AssetManager API, isolasi dan laporkan tingkat kestabilannya.

## 10.3 Native library

- Deteksi ABI perangkat dan ABI APK melalui metadata aktual.
- Prioritaskan ABI yang tersedia dan kompatibel.
- Ekstrak library ke direktori package/version yang benar.
- Validasi dependency `.so` dan urutan loading.
- Uji `System.loadLibrary` dari kode Guest sebenarnya.
- Tangani linker error dan native crash dengan log yang informatif.
- Jangan mengklaim dukungan armeabi-v7a atau arm64-v8a sebelum diuji pada perangkat target.
- Jangan mengubah UID, linker namespace, atau proses sistem melalui klaim yang tidak dapat dibuktikan.

---

# 11. PERMISSION CENTER DAN HARDWARE ACCESS

Buat Permission Center yang menampilkan izin Host dan kebijakan virtual per instance. Beri penjelasan bahwa kebijakan virtual bukan permission sandbox independen milik Android.

## 11.1 Aturan deklarasi permission

- Deklarasikan hanya permission yang benar-benar diperlukan oleh fitur Host.
- Jangan meminta semua permission saat startup.
- Gunakan SAF untuk file import/backup.
- Jangan menambahkan permission SMS, call log, contacts, location, camera, microphone, atau phone hanya untuk membuat daftar permission terlihat lengkap.
- Hardware permission diminta saat fitur yang memerlukannya benar-benar dipakai.
- Evaluasi `POST_NOTIFICATIONS`, `INTERNET`, `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, dan `RECEIVE_BOOT_COMPLETED` hanya berdasarkan kebutuhan implementasi nyata.
- Gunakan `QUERY_ALL_PACKAGES` hanya jika fitur pencarian aplikasi terpasang benar-benar membutuhkan visibilitas luas. Jika tidak, gunakan package visibility `<queries>` atau SAF.
- Hindari `MANAGE_EXTERNAL_STORAGE`; jangan menganggapnya bisa membuka data privat aplikasi lain atau melewati pembatasan Android/data.

## 11.2 Kategori permission

Untuk setiap izin yang relevan, tampilkan:

- Nama permission/capability.
- Fungsi.
- Status Host: granted/denied/not applicable.
- Status kebijakan instance.
- Apakah memerlukan persetujuan pengguna.
- Apakah dapat diteruskan secara nyata ke Guest.
- Batas teknis dan fallback.

## 11.3 Hardware capability

Evaluasi secara terpisah:

- Camera.
- Microphone.
- Location/GPS.
- Bluetooth.
- Nearby Wi-Fi.
- Sensors.
- Contacts dan calendar.
- Media/file picker.
- Telephony/SMS hanya jika saya meminta fitur tersebut secara spesifik.

Jika akses dilakukan oleh Host, beri status `HOST-MEDIATED`. Jangan mengklaim Guest mempunyai permission OS sendiri.

## 11.4 Special access

Fitur overlay, usage access, exact alarm, dan battery optimization bersifat opsional. Jangan meminta akses berikut hanya demi mempertahankan Guest berjalan:

- `SYSTEM_ALERT_WINDOW`.
- `PACKAGE_USAGE_STATS`.
- `SCHEDULE_EXACT_ALARM`.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.

Tampilkan pengaturan dan penjelasan hanya jika ada fitur nyata yang membutuhkannya. Jangan menggunakan accessibility service sebagai jalan pintas untuk melewati batasan Android.

## 11.5 Permission yang tidak tersedia untuk aplikasi biasa

Jangan meminta atau mengklaim berhasil memperoleh permission signature/system/privileged seperti:

- `INSTALL_PACKAGES`.
- `INJECT_EVENTS`.
- `INTERACT_ACROSS_USERS`.
- `FORCE_STOP_PACKAGES`.
- `WRITE_SECURE_SETTINGS`.
- `READ_PRIVILEGED_PHONE_STATE`.
- Permission khusus system UID.

Jika fitur membutuhkan hak tersebut, beri status `UNSUPPORTED` atau `REQUIRES SYSTEM PRIVILEGE`.

---

# 12. NETWORK, NOTIFICATION, ALARM, ACCOUNT, KEYSTORE, DAN WEBVIEW

## 12.1 Network

Guest yang berjalan dalam proses Host pada dasarnya menggunakan jaringan dan permission proses Host. Jangan membuat fitur bernama `Host-to-Guest Network Routing` seolah-olah Guest berada pada jaringan/proses Android terpisah.

Implementasikan:

- Network availability detection.
- Error reporting.
- Per-instance policy logis jika trafik dapat diidentifikasi secara andal.
- Pengujian koneksi dari kode Guest.

Jangan menjanjikan pemisahan jaringan per UID atau per clone tanpa arsitektur OS-level yang benar-benar ada.

## 12.2 Notification

Host dapat membuat notification channel dan memetakan notifikasi Guest ke identitas instance.

- Notification ID dan channel ID harus unik secara logis per instance.
- Click action harus diarahkan kembali ke instance yang tepat.
- Validasi PendingIntent dan request code.
- Update/cancel harus tidak menghapus notifikasi instance lain.
- Nyatakan bahwa notifikasi dibuat oleh Host (`HOST-MEDIATED`).

Jangan memakai Notification Listener sebagai pengganti notification routing internal.

## 12.3 Alarm dan scheduling

Gunakan WorkManager/JobScheduler untuk pekerjaan Host yang memang sesuai. Alarm exact hanya untuk fungsi yang benar-benar memerlukan ketepatan waktu dan setelah persyaratan izin Android 13 diperiksa.

Jangan menjanjikan scheduler Guest identik dengan scheduler aplikasi terpasang atau dapat berjalan ketika Host dihentikan paksa.

## 12.4 AccountManager

Account yang dikelola sistem terkait identitas Host dan layanan Android yang sebenarnya. Jangan mengklaim setiap Guest memiliki account namespace Android independen. Laporkan fitur account sebagai terbatas kecuali ada bukti implementasi lain.

## 12.5 Android Keystore

Android Keystore pada Host tidak otomatis menciptakan security principal terpisah untuk setiap instance. Alias per-instance boleh digunakan untuk pengelolaan logis, tetapi jangan mengklaim isolasi UID/Keystore setara aplikasi terpasang. Dokumentasikan konsekuensinya.

## 12.6 WebView

WebView memiliki aturan data directory dan proses sendiri. Evaluasi batas `WebView.setDataDirectorySuffix()` pada satu proses dan waktu inisialisasinya. Jangan menjanjikan beberapa WebView Guest memiliki cookie/data directory yang benar-benar independen jika semuanya berjalan dalam satu proses yang sama dan API tidak mendukungnya.

---

# 13. MULTI-INSTANCE DAN DATA MANAGEMENT

Setiap instance harus memiliki data logis tersendiri. Implementasikan:

- Create Empty Instance.
- Duplicate With Data.
- Rename.
- Change icon.
- Launch.
- Stop.
- Restart.
- Clear data.
- Clear cache.
- Backup.
- Restore.
- Delete instance.
- Delete virtual package bila tidak lagi dipakai instance mana pun.

Semua aksi destruktif harus meminta konfirmasi yang jelas.

## 13.1 Backup/restore

Definisikan format arsip versi, misalnya ZIP dengan manifest metadata:

- Format version.
- Virtual package ID dan original package name.
- Guest version dan signer digest.
- Instance ID dan nama instance.
- Daftar file beserta ukuran/hash.
- Informasi APK/split yang disertakan.
- Waktu backup.

Backup harus konsisten terhadap database. Hentikan atau sinkronkan runtime sebelum menyalin file/database. Restore harus memvalidasi path, hash, ukuran, version, dan package identity. Gunakan temporary directory dan atomic move untuk mencegah data setengah pulih.

Berikan opsi menyertakan APK atau hanya data. Jangan menggabungkan data beberapa instance ke satu backup tanpa pilihan pengguna.

---

# 14. PERFORMANCE DAN RESOURCE MANAGER

Prioritaskan kestabilan dan efisiensi pada perangkat target. Jangan melakukan benchmark palsu.

Implementasikan:

- Lazy initialization.
- On-demand class/resource loading.
- Cache yang dapat dibersihkan.
- Memory monitoring.
- Runtime process/session monitoring.
- CPU/time profiling yang tidak invasif.
- Leak detection sejauh memungkinkan.
- Cleanup saat instance dihentikan.
- Database access yang efisien.
- Batas runtime aktif berdasarkan kemampuan aktual perangkat.

Sediakan tiga mode dengan perilaku nyata:

**Performance**
- Mengurangi penghentian instance idle jika RAM memadai.
- Memprioritaskan kelancaran interaksi selama Host aktif.
- Tidak menjanjikan prioritas OS yang tidak dapat diberikan aplikasi biasa.

**Balanced**
- Menjalankan instance saat dibutuhkan.
- Membersihkan cache dan session yang idle sesuai kebijakan.
- Menjadi mode default.

**Battery Saving**
- Menghentikan/mengurangi runtime idle lebih cepat.
- Mengurangi pekerjaan berkala yang tidak penting.
- Tidak menjalankan service atau wake lock tanpa kebutuhan nyata.

Jangan mengklaim aplikasi selalu berjalan di latar belakang. Sediakan panduan pengaturan baterai perangkat hanya jika diperlukan; gunakan intent/settings resmi dan jangan mengarang nama menu khusus Realme yang belum diverifikasi.

---

# 15. USER INTERFACE

Gunakan Kotlin, Jetpack Compose, dan Material 3. UI harus ringan, informatif, dan mengikuti status engine yang sebenarnya.

UI boleh dikembangkan setelah proof-of-concept runtime lulus feasibility gate.

Halaman yang direncanakan:

1. **Home / Virtual Apps** — daftar Guest dan instance, status runtime, serta tombol Import APK.
2. **Import APK** — pilih APK/split, tampilkan hasil analisis, signature, ABI, dan warning.
3. **Guest Detail** — informasi aplikasi, versi, split, kompatibilitas, dan daftar instance.
4. **Instance Manager** — create empty, duplicate with data, rename, launch, stop, restart, delete.
5. **Runtime Monitor** — instance aktif, status, RAM perkiraan, waktu berjalan, dan crash state.
6. **Permission Center** — permission Host dan kebijakan logis per instance.
7. **Compatibility Report** — daftar komponen WORKING/PARTIAL/HOST-MEDIATED/EXPERIMENTAL/UNSUPPORTED/NOT TESTED.
8. **Logs & Diagnostics** — log per Guest/instance dan ekspor laporan.
9. **Backup & Restore** — arsip per instance dan validasi restore.
10. **Settings** — performance mode, theme, storage, logging, dan pengaturan runtime.

Setiap menu hanya ditampilkan sebagai aktif jika fungsinya sudah tersedia. Jika belum, beri label `Not implemented` atau sembunyikan dari build yang digunakan, jangan membuat tombol palsu.

---

# 16. TEST FIXTURE DAN STRATEGI PENGUJIAN

Buat Guest Fixture APK khusus untuk menguji runtime. Fixture ini adalah APK uji terpisah yang diimpor ke Host, bukan bagian dari Guest yang dipasang sebagai aplikasi normal.

## 16.1 Fixture tahap awal

Buat aplikasi Guest sederhana yang memiliki:

- Application class dengan log lifecycle.
- Activity pertama dengan teks dan tombol interaktif.
- Activity kedua yang dapat dibuka melalui Intent.
- String/drawable/resource dari APK Guest.
- Counter yang tersimpan dalam SharedPreferences.
- File internal yang dapat ditulis/dibaca.
- SQLite database sederhana.
- Tombol untuk membaca identitas/context yang tersedia dan menampilkan hasilnya.
- Tombol untuk menampilkan status package/resources yang Guest lihat.

## 16.2 Fixture tahap lanjutan

Setelah tahap awal berhasil, tambahkan secara bertahap:

- Service.
- Dynamic BroadcastReceiver.
- Static receiver.
- ContentProvider.
- Notification.
- Runtime permission.
- Camera/microphone/location test hanya dengan persetujuan pengguna.
- Native JNI library untuk ABI yang memang tersedia.
- WebView.
- Google Play Services probe tanpa spoofing.
- Split APK fixture.

## 16.3 Test multi-instance

1. Impor satu APK fixture.
2. Buat Instance A dan Instance B dengan data kosong.
3. Jalankan A, ubah counter menjadi nilai tertentu, tulis file dan database.
4. Jalankan B, ubah counter ke nilai berbeda.
5. Hentikan keduanya dan buka kembali.
6. Pastikan data A dan B tetap berbeda.
7. Uji Duplicate With Data dan pastikan hasil copy sesuai pilihan pengguna.
8. Hapus B dan pastikan data A tetap utuh.

## 16.4 Pengujian perangkat fisik

GitHub Actions atau emulator tidak membuktikan kompatibilitas pada Realme RMX315 Android 13. Sediakan Diagnostics/Export Test Report di dalam aplikasi agar saya dapat menjalankan test pada HP dan mengirimkan log hasilnya.

Pisahkan hasil:

- Unit test.
- Instrumentation/emulator test.
- GitHub build test.
- Real-device test pada RMX315 Android 13.

Jangan menandai real-device test berhasil jika AI tidak menerima log atau bukti uji dari perangkat tersebut.

---

# 17. ROADMAP PENGEMBANGAN WAJIB

Urutan ini mengutamakan bukti engine, bukan tampilan.

## Tahap 0 — Repository Audit & Device/Platform Feasibility

- Baca repository dan semua konfigurasi.
- Identifikasi toolchain aktual.
- Audit target Android 13 / API 33.
- Analisis batas public API dan non-SDK.
- Buat `docs/FEASIBILITY_REPORT.md`.
- Hasil: GO / LIMITED GO / NO-GO.
- Jangan membuat UI besar.

## Tahap 1 — Guest APK Proof of Concept

- Buat Guest Fixture APK paling sederhana.
- Import lewat SAF.
- Parse metadata dan signer.
- Buktikan pemuatan class saja dan secara terpisah buktikan Application/Activity nyata.
- Buktikan interaksi, pindah Activity, Back, resource, dan penyimpanan.
- Catat API/hook yang diperlukan.
- Jika gagal, berhenti dan laporkan blocker.

## Tahap 2 — Runtime Foundation

- Implementasikan runtime session.
- Guest classloader/context/application.
- Lifecycle instrumentation sesuai keputusan feasibility.
- Runtime log dan crash boundary.
- Buat test otomatis untuk komponen yang telah terbukti.

## Tahap 3 — Virtual Package Registry & APK Importer

- Registry package.
- APK metadata/signature/split/ABI validation.
- Install/update virtual.
- Package conflict handling.
- Import progress dan error recovery.

## Tahap 4 — Virtual Storage & Instance Registry

- Unique instance ID.
- Data directory terpisah.
- SharedPreferences/files/database mapping.
- Create Empty Instance.
- Duplicate With Data.
- Clear data/cache.

## Tahap 5 — Activity, Intent & Task Virtualization

- Stub routing.
- Guest Activity lifecycle.
- Multiple Activity.
- Explicit/implicit Intent yang didukung.
- Activity result.
- Back stack dan configuration changes.

## Tahap 6 — Resource & Native Runtime

- Resource loading.
- Native extraction.
- ABI resolver.
- JNI fixture.
- Native error diagnostics.

## Tahap 7 — Service, Receiver, Provider

- Implementasikan masing-masing komponen secara bertahap.
- Jangan menandai komponen lain selesai karena salah satu komponen berhasil.
- Tambahkan fixture dan test tersendiri.

## Tahap 8 — Package/Context/Permission Compatibility

- Package facade.
- Context wrapper.
- Permission Center.
- Permission broker.
- AppOps dan signature permission limitation report.

## Tahap 9 — Network, Notification & Background

- Network diagnostics.
- Host-mediated notification.
- Foreground service Host bila diperlukan.
- Scheduling dan restart behavior yang realistis.

## Tahap 10 — Hardware & Google Services Compatibility

- Hardware passthrough yang dapat diuji.
- Google Play Services check.
- Unsupported API reporting.
- Tanpa spoofing, DRM/anti-cheat bypass, atau signature bypass.

## Tahap 11 — Multi-Instance & Resource Manager

- Dua atau lebih instance aktif sesuai kemampuan.
- Resource cleanup.
- Runtime monitoring.
- Performance/Balanced/Battery Saving mode.

## Tahap 12 — Main UI & Instance Manager

- Bangun UI final berdasarkan fitur yang benar-benar tersedia.
- Semua status terhubung ke data/runtime sesungguhnya.
- Tidak boleh ada dummy status.

## Tahap 13 — Security, Backup & Restore

- Path safety.
- Import warning.
- Data handling.
- Backup/restore validation.
- Dokumentasi batas isolasi UID.

## Tahap 14 — Compatibility & Stability Testing

- Uji seluruh Guest Fixture.
- Uji APK nyata yang saya sediakan.
- Uji multi-instance.
- Uji restart Host/perangkat.
- Uji crash recovery.
- Uji konsumsi RAM/CPU/storage.
- Kumpulkan bukti pada RMX315 Android 13.

## Tahap 15 — Final Debug APK & Technical Report

- Pastikan build berhasil dengan workflow yang sudah ada.
- Jangan mengubah workflow.
- Sediakan APK artifact sesuai workflow.
- Buat laporan fitur WORKING/PARTIAL/HOST-MEDIATED/EXPERIMENTAL/UNSUPPORTED/NOT TESTED.
- Buat catatan instalasi dan pengujian di perangkat.
- Jangan menyebutnya Release APK jika artifact yang dibangun adalah `assembleDebug`.

---

# 18. BUILD CONFIGURATION DAN GITHUB ACTIONS

Konfigurasi toolchain berikut berasal dari dokumen workflow yang saya sediakan. Pertahankan nilai tersebut kecuali build membuktikan ada konflik nyata. Jangan mengubah versi diam-diam.

- Kotlin: `2.5.0`.
- Android Gradle Plugin: `9.5.3`.
- Gradle: `9.9.4`.
- JDK: `25`.
- Jetpack Compose BOM: `2026.12.00`.
- UI: Jetpack Compose + Material 3.
- Build scripts: Kotlin DSL.
- Dependency catalog: `gradle/libs.versions.toml`.
- `compileSdk`: Android API `37.1`, gunakan DSL yang sesuai versi AGP yang ditetapkan: `compileSdk { version = release(37) { minorApiLevel = 1 } }`.
- `minSdk`: `33`.
- `targetSdk`: `33`.

Catatan penting: compileSdk 37.1 hanya menentukan API compile-time. Target runtime aplikasi tetap Android 13 / API 33 untuk perangkat yang dituju. Jangan menaikkan targetSdk ke 37 hanya karena compileSdk menggunakan API 37.1.

## 18.1 Kotlin dan Compose

- Ikuti konfigurasi AGP 9.5.3 yang telah disediakan.
- Jangan menambahkan `org.jetbrains.kotlin.android` bila repository/workflow memang memakai built-in Kotlin AGP 9.
- Gunakan Compose compiler plugin `org.jetbrains.kotlin.plugin.compose` versi `2.5.0` sesuai konfigurasi yang kompatibel.
- Aktifkan Compose pada `buildFeatures`.
- Gunakan Compose BOM `2026.12.00` dan Material 3.
- Jangan memasang versi individual Compose library yang bertentangan dengan BOM tanpa alasan teknis.
- Jika kombinasi AGP/Kotlin/Compose ternyata menghasilkan error, tunjukkan error asli dan dokumentasikan konflik. Jangan mengganti toolchain sendiri.

## 18.2 Workflow GitHub Actions

Workflow build dikelola terpisah oleh saya. Jangan membuat, mengganti, atau mengedit `.github/workflows/build-apk.yml` kecuali saya memintanya secara eksplisit.

Konfigurasi workflow yang harus diasumsikan:

- Runner: `ubuntu-26.04`.
- `actions/checkout@v7`.
- `actions/setup-java@v6` dengan Temurin JDK 25.
- `gradle/actions/setup-gradle@v6` dengan Gradle `9.9.4`.
- Build command: `gradle assembleDebug` tanpa Gradle Wrapper.
- Upload artifact: `actions/upload-artifact@v7`.

Jika workflow yang benar-benar ada di repository berbeda dari konfigurasi di atas, jangan mengeditnya. Laporkan perbedaan dan tunggu instruksi.

Jangan menganggap workflow otomatis menjalankan unit test, lint, connected test, atau real-device test jika perintah tersebut tidak ada di file workflow. Jika perlu test tambahan, buat test source dan laporkan perintahnya secara terpisah tanpa mengubah workflow.

## 18.3 Keystore dan signing

Dokumen workflow menyebut GitHub Secrets:

- `ALIAS`
- `PASSWORD`
- `KEYSTORE_PASSWORD`
- `KEYSTORE_BASE64`

Namun workflow yang dijelaskan menjalankan `assembleDebug`. Jangan menyatakan secret tersebut telah digunakan atau APK telah ditandatangani dengan release keystore jika workflow tidak benar-benar melakukan decode keystore dan mengaktifkan signing config.

Jangan mengubah mekanisme signing/workflow pada tahap ini. Dalam laporan build, nyatakan secara eksplisit apakah artifact adalah debug-signed atau release-signed berdasarkan konfigurasi yang benar-benar aktif. Jangan pernah mencetak nilai secret ke log.

## 18.4 Dependency dan native build

- Gunakan dependency minimum yang dibutuhkan.
- Periksa lisensi dan pemeliharaan dependency.
- Hindari library virtualisasi pihak ketiga sebagai engine utama.
- Library umum untuk parsing APK, hashing, database, coroutine, dan testing boleh digunakan setelah evaluasi.
- Tambahkan NDK/CMake hanya jika proof-of-concept menunjukkan komponen native benar-benar diperlukan.
- Jangan menambahkan ABI yang tidak dibutuhkan atau tidak dapat diuji.
- Jangan mengubah konfigurasi NDK/ABI tanpa menjelaskan ukuran dan dampaknya.

---

# 19. KEAMANAN, PRIVASI, DAN ATURAN IMPLEMENTASI

- Jangan ada telemetry tersembunyi.
- Jangan mengirim APK, data Guest, file, log, atau identifier perangkat ke server eksternal tanpa persetujuan eksplisit.
- Jangan menjalankan APK Guest secara otomatis setelah import tanpa tindakan pengguna.
- Tampilkan package name, signer digest, dan peringatan sebelum menjalankan Guest yang tidak dikenal.
- Jangan menjalankan script arbitrary yang berasal dari APK.
- Jangan menonaktifkan verifikasi signature.
- Jangan mengubah isi APK asli.
- Jangan melakukan privilege escalation.
- Jangan memalsukan UID, permission, certificate, DRM, Play Integrity, atau status anti-cheat.
- Jangan mengakses data privat aplikasi lain.
- Jangan menggunakan Accessibility sebagai mekanisme injection atau bypass.
- Jangan menambahkan permission sensitif ke manifest hanya untuk menghindari error yang belum dipahami.
- Jangan menyimpan private key, password, token, atau secret di source code, resource, atau log.

Jika Guest yang diimpor berpotensi membaca data Host karena berjalan pada UID yang sama, jelaskan hal tersebut sebelum pengguna menjalankan Guest. Jangan menyebut container ini sebagai security sandbox penuh.

---

# 20. DOKUMENTASI DAN DIAGNOSTICS

Buat dokumentasi bertahap:

- `README.md` — tujuan, kebutuhan, cara build, batas kompatibilitas.
- `docs/ARCHITECTURE.md` — diagram dan alur Host/Guest.
- `docs/FEASIBILITY_REPORT.md` — hasil feasibility gate.
- `docs/COMPATIBILITY_MATRIX.md` — dukungan setiap komponen.
- `docs/DEVICE_TEST_GUIDE.md` — prosedur test pada RMX315 Android 13.
- `docs/SECURITY_LIMITATIONS.md` — batas UID, permission, storage, dan Guest code trust.
- `docs/BUILD_REPORT.md` — hasil build serta konfigurasi yang dipakai.

Log minimal harus mencakup:

- Timestamp.
- Guest package ID.
- Instance ID.
- Runtime session ID.
- Component/class yang dipanggil.
- Lifecycle event.
- Exception type dan stack trace yang relevan.
- Native loader error bila ada.
- Build/device information yang tidak sensitif.

Sediakan tombol Export Diagnostics untuk membuat ZIP log/report tanpa data pribadi Guest secara default. Tanyakan sebelum memasukkan database, file, atau APK Guest ke dalam ekspor.

---

# 21. FORMAT LAPORAN SETIAP TAHAP

Setelah setiap tahap, berikan laporan dengan format wajib berikut:

## STAGE REPORT

**Stage:** [nomor dan nama]

**DECISION:** GO / LIMITED GO / NO-GO / CONTINUE

**IMPLEMENTED**
- Daftar fitur dan file yang benar-benar selesai.

**TESTED**
- Test yang dijalankan.
- Perangkat/OS/API atau environment test.
- Langkah pengujian.
- Hasil PASS/FAIL.
- Bukti log atau output yang relevan.

**NOT TESTED**
- Fitur yang belum diuji dan alasan.

**PARTIAL / EXPERIMENTAL**
- Fungsi yang hanya bekerja sebagian atau bergantung pada non-SDK API.

**NOT IMPLEMENTED**
- Daftar fungsi yang belum dibuat.

**BLOCKERS**
- Kendala teknis, batasan Android, dependency, atau masalah build.

**FILES CHANGED**
- Daftar file yang ditambah/diubah/dihapus beserta alasan.

**BUILD RESULT**
- Perintah build.
- Hasil build dan error asli jika gagal.
- Lokasi artifact yang benar-benar dihasilkan.

**DEVICE TEST RESULT**
- PASS / FAIL / NOT TESTED pada Realme RMX315 Android 13.
- Jangan mengarang hasil perangkat fisik.

**NEXT STAGE**
- Pekerjaan berikutnya yang diperlukan.

Setelah laporan, berhenti. Jangan memulai tahap berikutnya secara otomatis.

---

# 22. INSTRUKSI MULAI

Mulai sekarang dengan **Tahap 0 — Repository Audit & Device/Platform Feasibility**.

Urutan kerja pertama:

1. Baca seluruh repository dan file instruksi yang tersedia.
2. Catat struktur proyek serta konfigurasi build saat ini.
3. Pastikan tidak ada konflik identitas aplikasi. Jangan mengganti nama/package.
4. Audit toolchain dan workflow tanpa mengedit workflow.
5. Analisis arsitektur virtualisasi Android 13 secara teknis, terutama Application/ActivityThread/Instrumentation/PackageManager/UID/Binder/Resources/Service/Provider/native runtime.
6. Tentukan apa yang bisa dilakukan dengan public SDK, apa yang memerlukan non-SDK API, dan apa yang tidak mungkin dilakukan oleh aplikasi biasa pada perangkat target.
7. Rancang Guest Fixture minimum untuk membuktikan runtime.
8. Tulis `docs/FEASIBILITY_REPORT.md` dan berikan Stage Report.

**Jangan mulai dengan membuat Home UI, daftar clone palsu, tombol import yang hanya menyimpan nama file, atau dashboard performance dummy.** Bukti runtime adalah prioritas nomor satu.

Tujuan akhir proyek adalah custom Android virtualization engine yang bekerja sebaik mungkin pada Android 13 perangkat target, dengan multi-instance, data management, APK import, Activity/runtime integration, native compatibility, permission mediation, notification handling, dan laporan kompatibilitas yang jujur. Keberhasilan ditentukan oleh APK Guest nyata yang berhasil diuji, bukan jumlah fitur yang tertulis di UI.
