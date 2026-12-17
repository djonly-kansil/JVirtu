package com.example.diagnostics

import com.example.core.model.CompatibilityReportItem
import com.example.core.model.CompatibilityStatus
import com.example.runtime.ActivityAttachTelemetry
import com.example.runtime.RuntimeSessionSnapshot

object CompatibilityCatalog {

  fun buildMatrix(
    activeSessions: List<RuntimeSessionSnapshot>,
    lastTelemetry: ActivityAttachTelemetry?,
  ): List<CompatibilityReportItem> {
    val hasLiveActivityTelemetry = lastTelemetry != null
    val hasBlockedFields = lastTelemetry?.blockedOrMissingFields?.isNotEmpty() == true
    val activityStatus = when {
      !hasLiveActivityTelemetry -> CompatibilityStatus.NOT_TESTED
      hasBlockedFields -> CompatibilityStatus.PARTIAL
      else -> CompatibilityStatus.EXPERIMENTAL
    }
    val activityEvidence = if (lastTelemetry != null) {
      "Observed attach: ${lastTelemetry.attachedFields.size} fields ok; blocked=${lastTelemetry.blockedOrMissingFields}"
    } else {
      "Pending runtime launch on target Android 13 device (RMX315)."
    }

    val hasNativeLibSession = activeSessions.any { it.extractedNativeLibs.isNotEmpty() }

    return listOf(
      CompatibilityReportItem(
        id = "saf_apk_importer",
        subsystem = "SAF Single & Split APK Import / Verification",
        status = CompatibilityStatus.WORKING,
        mechanism = "Storage Access Framework + PackageInfoFlags + SigningInfo SHA-256 + ZipFile ABI scan",
        limitation = "Requires complete required splits; blocks certificate-mismatched updates.",
        verifiedSource = "Unit/Robolectric verified; ready for physical RMX315 test.",
      ),
      CompatibilityReportItem(
        id = "dex_classloader",
        subsystem = "Guest DEX ClassLoading (DexClassLoader)",
        status = CompatibilityStatus.WORKING,
        mechanism = "Read-only APK DexClassLoader with isolated bootClassLoader parent",
        limitation = "Prevents Host AndroidX collisions; requires Android 13 readable private storage.",
        verifiedSource = "Public SDK verified in Robolectric & Android runtime engine.",
      ),
      CompatibilityReportItem(
        id = "instance_storage",
        subsystem = "Per-Instance Storage, SharedPreferences & SQLite",
        status = CompatibilityStatus.WORKING,
        mechanism = "GuestContextWrapper + InstanceSharedPreferences XML + isolated databasesDir",
        limitation = "Logical folder separation under Host UID; native libc hardcoded /data/data paths are not hooked.",
        verifiedSource = "Verified via unit/Robolectric multi-instance isolation tests.",
      ),
      CompatibilityReportItem(
        id = "guest_resources",
        subsystem = "Guest Resources & Theme Loading",
        status = CompatibilityStatus.PARTIAL,
        mechanism = "PackageManager.getResourcesForApplication + ResourcesLoader/ResourcesProvider fallback",
        limitation = "Handles strings, drawables, layouts, dimensions; AppCompat/Material3 custom themes may vary.",
        verifiedSource = "Public SDK API 30+/33; real-device RMX315 test pending.",
      ),
      CompatibilityReportItem(
        id = "guest_application",
        subsystem = "Guest Application Lifecycle",
        status = CompatibilityStatus.PARTIAL,
        mechanism = "Instrumentation.newApplication + callApplicationOnCreate",
        limitation = "Custom AppComponentFactory or early ContentProvider bootstrap order can differ from OS zygote.",
        verifiedSource = "Public SDK Instrumentation API.",
      ),
      CompatibilityReportItem(
        id = "guest_activity",
        subsystem = "Guest Activity & Multi-Activity Back Stack",
        status = activityStatus,
        mechanism = "StubActivityHost0/:guest0/:guest1 + ActivityLifecycleAdapter + startActivityFromChild",
        limitation = "Uses isolated reflection for Window/Token binding without VMRuntime hidden-API exemptions.",
        verifiedSource = activityEvidence,
      ),
      CompatibilityReportItem(
        id = "virtual_pm",
        subsystem = "VirtualPackageManager Facade",
        status = CompatibilityStatus.HOST_MEDIATED,
        mechanism = "GuestContextWrapper.getPackageManager() facade",
        limitation = "Does not alter Binder calling UID or global PackageManagerService.",
        verifiedSource = "Unit tested; Binder callers still see com.jvirtu.virtual.",
      ),
      CompatibilityReportItem(
        id = "services_receivers",
        subsystem = "Services & BroadcastReceivers",
        status = CompatibilityStatus.HOST_MEDIATED,
        mechanism = "VirtualServiceManager + HostProxyService + VirtualBroadcastDispatcher",
        limitation = "Not registered in system manifest; subject to Host lifecycle & Android 13 background limits.",
        verifiedSource = "Engine mediation implemented; real-device probe pending.",
      ),
      CompatibilityReportItem(
        id = "content_providers",
        subsystem = "Guest ContentProviders (Intra-Instance)",
        status = CompatibilityStatus.EXPERIMENTAL,
        mechanism = "ContentResolver.wrap(CompositeGuestContentProvider)",
        limitation = "Intra-instance authorities only; external apps cannot query Guest authorities.",
        verifiedSource = "Public SDK ContentResolver.wrap.",
      ),
      CompatibilityReportItem(
        id = "native_jni",
        subsystem = "Native .so Extraction & ABI Matching",
        status = if (hasNativeLibSession) CompatibilityStatus.PARTIAL else CompatibilityStatus.NOT_TESTED,
        mechanism = "AbiNativeResolver matching Build.SUPPORTED_ABIS -> nativeLibDir",
        limitation = "No libc syscall/fopen hooking; JNI libraries verifying APK path/UID will fail.",
        verifiedSource = "Extraction tested; real .so JNI execution on RMX315 NOT TESTED.",
      ),
      CompatibilityReportItem(
        id = "notifications",
        subsystem = "Host-Mediated Notifications",
        status = CompatibilityStatus.HOST_MEDIATED,
        mechanism = "Per-instance notification channels & PendingIntent routing",
        limitation = "Requires Host POST_NOTIFICATIONS grant on Android 13; owned by com.jvirtu.virtual.",
        verifiedSource = "API 33 notification channel & PendingIntent mutability rules applied.",
      ),
      CompatibilityReportItem(
        id = "webview",
        subsystem = "WebView Multi-Instance Data Isolation",
        status = CompatibilityStatus.PARTIAL,
        mechanism = "JVirtuApplication WebView.setDataDirectorySuffix per :guest0 / :guest1 process",
        limitation = "Isolated across Host, :guest0, and :guest1 (up to 3 distinct WebView suffixes).",
        verifiedSource = "Per-process suffix configured in JVirtuApplication.onCreate().",
      ),
      CompatibilityReportItem(
        id = "permissions_uid",
        subsystem = "OS UID Sandbox & Independent Permissions",
        status = CompatibilityStatus.UNSUPPORTED,
        mechanism = "Single Host Linux UID (com.jvirtu.virtual) + Logical PermissionBroker",
        limitation = "Clones share Host UID, SELinux label, and OS grants; privileged/signature permissions unavailable.",
        verifiedSource = "Android 13 platform security boundary.",
      ),
      CompatibilityReportItem(
        id = "gms_integrity_drm",
        subsystem = "Play Integrity, DRM, Banking & Anti-Cheat",
        status = CompatibilityStatus.UNSUPPORTED,
        mechanism = "Real device GMS availability check only (zero spoofing)",
        limitation = "Apps checking package signature/UID via GMS or Play Integrity will legitimately fail.",
        verifiedSource = "Policy & Android security architecture.",
      ),
    )
  }
}
