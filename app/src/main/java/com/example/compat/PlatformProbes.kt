package com.example.compat

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.runtime.CompatibilityStatus
import kotlin.math.abs

data class NetworkProbeResult(
  val isConnected: Boolean,
  val transportLabel: String,
  val isValidated: Boolean,
  val isMetered: Boolean,
  val note: String,
)

data class HardwareFeatureProbe(
  val featureName: String,
  val systemFeaturePresent: Boolean,
  val hostHasPermission: Boolean,
  val status: CompatibilityStatus,
  val detail: String,
)

data class GmsProbeResult(
  val installed: Boolean,
  val versionName: String?,
  val versionCode: Long?,
  val status: CompatibilityStatus,
  val detail: String,
)

data class CompatibilityMatrixRow(
  val capability: String,
  val category: String,
  val status: CompatibilityStatus,
  val evidence: String,
  val limitation: String,
)

object PlatformProbes {

  fun probeNetwork(context: Context): NetworkProbeResult {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val active = cm?.activeNetwork
    val caps = active?.let { cm.getNetworkCapabilities(it) }
    if (active == null || caps == null) {
      return NetworkProbeResult(
        isConnected = false,
        transportLabel = "Offline / None",
        isValidated = false,
        isMetered = false,
        note = "Guest shares Host UID network stack (no per-instance UID traffic isolation).",
      )
    }
    val transport =
      buildList {
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
      }.ifEmpty { listOf("Other") }.joinToString(" + ")

    val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

    return NetworkProbeResult(
      isConnected = internet,
      transportLabel = transport,
      isValidated = validated,
      isMetered = metered,
      note = "Shared Host UID network stack; Android does not isolate sockets per Guest clone.",
    )
  }

  fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
  }

  fun buildBatterySettingsIntent(): Intent =
    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

  fun probeHardwareCapabilities(context: Context): List<HardwareFeatureProbe> {
    val pm = context.packageManager
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val glVersion = am?.deviceConfigurationInfo?.glEsVersion ?: "unknown"
    val vulkanSupported =
      pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL) ||
        pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)

    return listOf(
      HardwareFeatureProbe(
        featureName = "Camera",
        systemFeaturePresent = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
        hostHasPermission = hasPermission(context, Manifest.permission.CAMERA),
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "Hardware present=${pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)}; Host CAMERA perm not requested by default unless needed.",
      ),
      HardwareFeatureProbe(
        featureName = "Microphone",
        systemFeaturePresent = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE),
        hostHasPermission = hasPermission(context, Manifest.permission.RECORD_AUDIO),
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "AudioRecord/MediaRecorder run under Host UID and Host RECORD_AUDIO grant.",
      ),
      HardwareFeatureProbe(
        featureName = "Location / GPS",
        systemFeaturePresent = pm.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS),
        hostHasPermission = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION),
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "Location calls use Host AppOps/attribution under Host UID.",
      ),
      HardwareFeatureProbe(
        featureName = "Bluetooth",
        systemFeaturePresent = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
        hostHasPermission =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
          else true,
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "BLE/Bluetooth adapters check Host manifest & runtime nearby-device permissions.",
      ),
      HardwareFeatureProbe(
        featureName = "Wi-Fi & Network",
        systemFeaturePresent = pm.hasSystemFeature(PackageManager.FEATURE_WIFI),
        hostHasPermission = hasPermission(context, Manifest.permission.ACCESS_NETWORK_STATE),
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "Host shares network state; ACCESS_NETWORK_STATE granted=${hasPermission(context, Manifest.permission.ACCESS_NETWORK_STATE)}.",
      ),
      HardwareFeatureProbe(
        featureName = "Graphics (GLES / Vulkan)",
        systemFeaturePresent = true,
        hostHasPermission = true,
        status = CompatibilityStatus.PARTIAL,
        detail = "OpenGL ES $glVersion, Vulkan feature=$vulkanSupported (device verified pending RMX315 run).",
      ),
      HardwareFeatureProbe(
        featureName = "Sensors",
        systemFeaturePresent =
          pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER) ||
            pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_GYROSCOPE),
        hostHasPermission = true,
        status = CompatibilityStatus.HOST_MEDIATED,
        detail = "SensorManager reads hardware via Host process.",
      ),
      HardwareFeatureProbe(
        featureName = "WebView Engine",
        systemFeaturePresent = pm.hasSystemFeature(PackageManager.FEATURE_WEBVIEW),
        hostHasPermission = true,
        status = CompatibilityStatus.PARTIAL,
        detail =
          "Android allows WebView.setDataDirectorySuffix() only once before first WebView init per process; multi-instance WebView cookies share Host process.",
      ),
    )
  }

  fun probeGms(context: Context): GmsProbeResult {
    return try {
      val info =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          context.packageManager.getPackageInfo("com.google.android.gms", PackageManager.PackageInfoFlags.of(0L))
        } else {
          @Suppress("DEPRECATION") context.packageManager.getPackageInfo("com.google.android.gms", 0)
        }
      val vCode =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
      val gsfVisible =
        runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo("com.google.android.gsf", PackageManager.PackageInfoFlags.of(0L))
          } else {
            @Suppress("DEPRECATION") context.packageManager.getPackageInfo("com.google.android.gsf", 0)
          }
        }.getOrNull()
      val gmsApkReadable =
        info.applicationInfo?.publicSourceDir?.let { java.io.File(it).canRead() } ?: false

      GmsProbeResult(
        installed = true,
        versionName = info.versionName,
        versionCode = vCode,
        status = CompatibilityStatus.PARTIAL,
        detail =
          "GMS v${info.versionName} ($vCode, apkReadable=$gmsApkReadable) | " +
            "GSF=${gsfVisible?.versionName ?: "not visible"} | " +
            "Per-slot Virtual GMS/GSF isolates CE/DE & createPackageContext; OS Play Integrity/UID checks still see Host (${context.packageName}).",
      )
    } catch (_: Throwable) {
      GmsProbeResult(
        installed = false,
        versionName = null,
        versionCode = null,
        status = CompatibilityStatus.UNSUPPORTED,
        detail = "Google Play Services package not visible or not installed in this environment.",
      )
    }
  }

  fun buildCompatibilityMatrix(): List<CompatibilityMatrixRow> =
    listOf(
      CompatibilityMatrixRow(
        capability = "APK/Split Import & Signature Inspection",
        category = "Registry & Importer",
        status = CompatibilityStatus.WORKING,
        evidence = "Tested on Host JVM & SAF flow (base + config splits, SHA-256 & signer conflict guard).",
        limitation = "Cannot read private APKs of third-party OS apps protected by OS permissions unless exported/shared via SAF.",
      ),
      CompatibilityMatrixRow(
        capability = "Multi-Instance Storage (Files, Prefs, SQLite)",
        category = "Storage Isolation",
        status = CompatibilityStatus.WORKING,
        evidence = "Separate directories per instanceId; duplicate with data, clear cache, clear data verified in unit tests.",
        limitation = "Logical directory isolation only; Host UID process boundary shared across instances.",
      ),
      CompatibilityMatrixRow(
        capability = "Guest Application & Multi-Stub Activity",
        category = "Runtime Core",
        status = CompatibilityStatus.EXPERIMENTAL,
        evidence = "AppComponentFactory + onActivityPreCreated adapter + Standard/SingleTop/SingleTask stub pool.",
        limitation = "Relies on Activity/ContextWrapper reflection without hidden API bypass; not yet verified on physical Realme RMX315 Android 13.",
      ),
      CompatibilityMatrixRow(
        capability = "Guest Resources & Themes",
        category = "Resource Loader",
        status = CompatibilityStatus.PARTIAL,
        evidence = "Uses PackageManager.getResourcesForApplication(ApplicationInfo) with base + split paths.",
        limitation = "Complex overlay styles/OEM dynamic resources may need explicit configuration testing on Android 13.",
      ),
      CompatibilityMatrixRow(
        capability = "Native Library ABI Resolver & Extractor",
        category = "Native Runtime",
        status = CompatibilityStatus.PARTIAL,
        evidence = "Extracts matching ABI .so with ZIP-slip validation and process bitness check.",
        limitation = "Native code calling getuid()/package path directly sees Host UID; 32-bit-only APKs fail in 64-bit Host process.",
      ),
      CompatibilityMatrixRow(
        capability = "Guest Services (Started & Bound)",
        category = "Components",
        status = CompatibilityStatus.HOST_MEDIATED,
        evidence = "VirtualServiceRouter runs Guest Service classes inside active session & HostStubService.",
        limitation = "Owned by Host lifecycle; killed if Host is force-stopped by OS.",
      ),
      CompatibilityMatrixRow(
        capability = "Broadcast Receivers (Dynamic & Static)",
        category = "Components",
        status = CompatibilityStatus.HOST_MEDIATED,
        evidence = "VirtualBroadcastRouter handles dynamic registration + internal action dispatch + RECEIVER_NOT_EXPORTED.",
        limitation = "Protected system broadcasts cannot be forged; static receivers are dispatched internally, not by OS PM.",
      ),
      CompatibilityMatrixRow(
        capability = "Content Providers",
        category = "Components",
        status = CompatibilityStatus.EXPERIMENTAL,
        evidence = "VirtualProviderRouter indexes authorities and delegates query/insert/update/delete via HostStubContentProvider.",
        limitation = "External apps cannot query arbitrary Guest authorities directly because authorities belong to Host manifest.",
      ),
      CompatibilityMatrixRow(
        capability = "Host-Mediated Notifications",
        category = "Platform",
        status = CompatibilityStatus.HOST_MEDIATED,
        evidence = "Unique per-instance channel & notification IDs with FLAG_IMMUTABLE PendingIntent routing.",
        limitation = "Requires POST_NOTIFICATIONS grant on Android 13; notifications show under JVirtu app icon.",
      ),
      CompatibilityMatrixRow(
        capability = "Play Integrity, DRM, Anti-Cheat, Keystore Hardware",
        category = "Security",
        status = CompatibilityStatus.UNSUPPORTED,
        evidence = "Intentional architecture boundary.",
        limitation = "Zero spoofing or bypass implemented; banking/DRM apps verifying APK signature/UID will reject execution.",
      ),
      CompatibilityMatrixRow(
        capability = "Realme RMX315 Android 13 Physical Device",
        category = "Target Verification",
        status = CompatibilityStatus.NOT_TESTED,
        evidence = "Awaiting user sideload & diagnostics export from physical RMX315 device.",
        limitation = "No automated physical RMX315 test environment available in build container.",
      ),
    )

  private fun hasPermission(context: Context, perm: String): Boolean =
    ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
}

/**
 * Stage 9.2 Host-Mediated Notification Broker.
 * Creates logical per-instance NotificationChannels & notification IDs so alerts from
 * Instance A do not overwrite or cancel Instance B notifications.
 */
object VirtualNotificationBroker {
  const val EXTRA_NOTIFY_INSTANCE_ID = "com.example.jvirtu.EXTRA_NOTIFY_INSTANCE_ID"

  fun hasNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    } else {
      NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
  }

  fun channelIdForInstance(instanceId: String): String = "jvirtu_guest_$instanceId"

  fun notificationIdForInstance(instanceId: String, tag: Int = 1): Int =
    (abs(instanceId.hashCode()) % 50_000) * 10 + (tag and 0x7) + 100

  fun postInstanceNotification(
    context: Context,
    packageId: String,
    instanceId: String,
    instanceName: String,
    title: String,
    body: String,
    tag: Int = 1,
  ): Result<Int> = runCatching {
    require(hasNotificationPermission(context)) {
      "POST_NOTIFICATIONS permission not granted on Host."
    }
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channelId = channelIdForInstance(instanceId)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel =
        NotificationChannel(
          channelId,
          "Virtual Instance: $instanceName",
          NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
          description = "Host-mediated notifications routed from $instanceId"
        }
      nm.createNotificationChannel(channel)
    }

    val notifId = notificationIdForInstance(instanceId, tag)
    val clickIntent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_NOTIFY_INSTANCE_ID, instanceId)
      }
    val pendingIntent =
      PendingIntent.getActivity(
        context,
        notifId,
        clickIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val notification =
      NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("[$instanceName] $title")
        .setContentText(body)
        .setAutoCancel(true)
        .setContentIntent(pendingIntent)
        .build()

    nm.notify(notifId, notification)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = packageId,
      instanceId = instanceId,
      component = "VirtualNotificationBroker",
      event = "HOST_MEDIATED_NOTIFICATION_POSTED",
      detail = "channel=$channelId notifId=$notifId",
    )
    notifId
  }

  fun cancelInstanceNotifications(context: Context, instanceId: String) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    for (tag in 0..7) {
      nm.cancel(notificationIdForInstance(instanceId, tag))
    }
  }
}
