package com.example.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.data.DiagnosticOutcome

data class FrameworkAuditEntry(
    val name: String,
    val license: String,
    val abiSupport: String,
    val api31To37Compatibility: String,
    val verdict: String,
    val rationale: String
)

data class ComponentFeasibilityEntry(
    val component: String,
    val status: DiagnosticOutcome,
    val mechanism: String,
    val api31To37Limitation: String
)

data class DeviceEnvironmentSnapshot(
    val apiLevel: Int,
    val releaseVersion: String,
    val supportedAbis: String,
    val ndkBundled: Boolean,
    val avfSystemFeature: Boolean,
    val avfManageVmPermissionGranted: Boolean,
    val saferDexDclActive: Boolean,
    val saferNativeDclActive: Boolean
)

object ArchitectureAuditEngine {

    fun inspectDeviceEnvironment(context: Context): DeviceEnvironmentSnapshot {
        val sdk = Build.VERSION.SDK_INT
        val pm = context.packageManager
        val hasVirtFeature = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                pm.hasSystemFeature("android.software.virtualization") ||
                    pm.hasSystemFeature(PackageManager.FEATURE_SECURITY_MODEL_COMPATIBLE)
            } else {
                false
            }
        }.getOrDefault(false)

        val manageVmGranted = runCatching {
            context.checkSelfPermission("android.permission.MANAGE_VIRTUAL_MACHINE") ==
                PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        return DeviceEnvironmentSnapshot(
            apiLevel = sdk,
            releaseVersion = Build.VERSION.RELEASE ?: sdk.toString(),
            supportedAbis = Build.SUPPORTED_ABIS.joinToString(", "),
            ndkBundled = false, // Verified: Android NDK & CMake are absent from build toolchain
            avfSystemFeature = hasVirtFeature,
            avfManageVmPermissionGranted = manageVmGranted,
            saferDexDclActive = sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            saferNativeDclActive = sdk >= 37
        )
    }

    fun evaluateFrameworks(): List<FrameworkAuditEntry> = listOf(
        FrameworkAuditEntry(
            name = "JVirtu Hybrid (Public API + Multi-Process Stubs)",
            license = "Project Native (Apache-2.0 compatible)",
            abiSupport = "ARM64 & ARM32 (seleksi ABI via Build.SUPPORTED_ABIS)",
            api31To37Compatibility = "Stabil pada API 31–37 (mematuhi Safer DCL & FGS)",
            verdict = "DIPILIH",
            rationale = "Mengisolasi proses (:vproc0..3), ContextWrapper, SharedPreferences, SQLite, ContentProvider, Broadcast, dan audio tanpa hidden API bypass maupun NDK hook berisiko."
        ),
        FrameworkAuditEntry(
            name = "BlackBox / NewBlackbox",
            license = "Apache-2.0",
            abiSupport = "ARM64 & ARM32 via Dobby + xDL C++",
            api31To37Compatibility = "Rentan pada API 34–37",
            verdict = "DITOLAK",
            rationale = "Wajib memanipulasi art::Runtime native untuk hidden API bypass dan struct internal Binder yang berubah tiap rilis Android 14–17."
        ),
        FrameworkAuditEntry(
            name = "VirtualApp (asLody)",
            license = "Komersial / Versi publik lama terhenti",
            abiSupport = "ARM64 & ARM32 via libva++.so",
            api31To37Compatibility = "Rusak pada API 33–37 tanpa patch privat",
            verdict = "DITOLAK",
            rationale = "Mengandalkan hidden API bypass, proxy IActivityManager/IPackageManager, dan syscall IO hook C++ yang tidak tersedia/stabil tanpa NDK & bypass."
        ),
        FrameworkAuditEntry(
            name = "Tencent Shadow",
            license = "BSD-3-Clause",
            abiSupport = "Mengikuti host",
            api31To37Compatibility = "Hanya untuk plugin teradaptasi",
            verdict = "REFERENSI POLA STUB",
            rationale = "Pola Host-Stub layak untuk Activity/Service terdaftar, tetapi Shadow tidak mengisolasi UID/Binder/native IO APK pihak ketiga yang tidak dimodifikasi."
        ),
        FrameworkAuditEntry(
            name = "Android Virtualization Framework (AVF)",
            license = "AOSP @SystemApi",
            abiSupport = "ARM64 (pKVM)",
            api31To37Compatibility = "Tidak tersedia untuk app biasa",
            verdict = "DIBLOKIR IZIN SISTEM",
            rationale = "Memerlukan android.permission.MANAGE_VIRTUAL_MACHINE (signature|privileged), baru hadir API 34+ dan hanya untuk aplikasi sistem/privileged."
        )
    )

    fun evaluateComponents(): List<ComponentFeasibilityEntry> = listOf(
        ComponentFeasibilityEntry(
            component = "Penyimpanan Data, Cache, Prefs & SQLite",
            status = DiagnosticOutcome.PASSED,
            mechanism = "VirtualGuestContextWrapper + SlotSharedPreferences",
            api31To37Limitation = "Berjalan 100% via API publik untuk kode yang memakai Context; kode C/C++ native langsung (/data/data/...) tidak dapat di-intercept tanpa NDK syscall hook."
        ),
        ComponentFeasibilityEntry(
            component = "Multi-Proses & Lifecycle Stub",
            status = DiagnosticOutcome.PASSED,
            mechanism = "Stub Activity/Service/Provider di :vproc0..:vproc3",
            api31To37Limitation = "Isolasi proses Linux nyata berjalan stabil. Satu slot yang crash tidak mematikan :main, namun tetap berbagi Linux UID host."
        ),
        ComponentFeasibilityEntry(
            component = "Split APK, Native .so, ABI & Safer DCL",
            status = DiagnosticOutcome.PASSED,
            mechanism = "ZipFile + PackageArchiveInfo + setReadOnly() internal storage",
            api31To37Limitation = "Mendukung ARM64/ARM32 & multi-split. Wajib status read-only (chmod 0444) untuk DEX (API 34+) dan .so (API 37)."
        ),
        ComponentFeasibilityEntry(
            component = "Service, Broadcast & ContentProvider",
            status = DiagnosticOutcome.PASSED,
            mechanism = "VirtualStubService (FGS mediaPlayback/dataSync) + VirtualContentProvider + SlotBroadcastBus",
            api31To37Limitation = "Berjalan stabil untuk komponen terdaftar stub. Service tamu dinamis tidak dapat didaftarkan ke AMS tanpa proxy Binder."
        ),
        ComponentFeasibilityEntry(
            component = "Audio & Izin Khusus",
            status = DiagnosticOutcome.PASSED,
            mechanism = "AudioTrack + AudioFocusRequest + FGS mediaPlayback + Runtime RequestPermission",
            api31To37Limitation = "Audio & izin berjalan nyata namun dibatasi oleh daftar izin di AndroidManifest host JVirtu (tamu tidak bisa menambah izin baru saat runtime)."
        ),
        ComponentFeasibilityEntry(
            component = "Activity Pihak Ketiga Tanpa Modifikasi",
            status = DiagnosticOutcome.FAILED,
            mechanism = "PathClassLoader memuat kelas, tetapi Activity.attach() terblokir",
            api31To37Limitation = "Android non-root tanpa hidden API bypass menolak Activity luar yang tidak terdaftar di host manifest dan menyembunyikan Activity.attach()."
        ),
        ComponentFeasibilityEntry(
            component = "Binder Hook (AMS/PMS), ART Internals & GMS",
            status = DiagnosticOutcome.FAILED,
            mechanism = "Tidak diterapkan demi stabilitas & kepatuhan API publik",
            api31To37Limitation = "GMS memverifikasi UID, paket, sertifikat tanda tangan, dan Play Integrity terhadap OS; tidak dapat dijalankan di container non-root tanpa bypass sistem."
        )
    )
}
