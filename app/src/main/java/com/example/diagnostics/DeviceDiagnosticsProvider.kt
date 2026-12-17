package com.example.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.example.core.model.DeviceDiagnosticsInfo
import java.io.File

class DeviceDiagnosticsProvider(private val context: Context) {

  fun collect(): DeviceDiagnosticsInfo {
    val am = context.getSystemService(ActivityManager::class.java)
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)

    val statFs = StatFs(Environment.getDataDirectory().path)
    val totalStorage = statFs.blockCountLong * statFs.blockSizeLong
    val availStorage = statFs.availableBlocksLong * statFs.blockSizeLong

    val pm = context.packageManager
    val glEsVersion = am?.deviceConfigurationInfo?.glEsVersion ?: "unknown"
    val supportsVulkan = pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)

    val powerManager = context.getSystemService(PowerManager::class.java)
    val ignoringBatteryOpt = powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    val backgroundRestricted = am?.isBackgroundRestricted ?: false

    val permsToCheck = listOf(
      Manifest.permission.INTERNET,
      Manifest.permission.ACCESS_NETWORK_STATE,
      Manifest.permission.POST_NOTIFICATIONS,
      Manifest.permission.FOREGROUND_SERVICE,
    )
    val permMap = permsToCheck.associateWith { perm ->
      ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    val suExists = listOf(
      "/system/bin/su",
      "/system/xbin/su",
      "/sbin/su",
      "/vendor/bin/su",
    ).any { File(it).exists() }

    val supportedAbis = Build.SUPPORTED_ABIS.toList()
    val primaryAbi = supportedAbis.firstOrNull() ?: "unknown"

    return DeviceDiagnosticsInfo(
      manufacturer = Build.MANUFACTURER,
      brand = Build.BRAND,
      model = Build.MODEL,
      device = Build.DEVICE,
      product = Build.PRODUCT,
      sdkInt = Build.VERSION.SDK_INT,
      release = Build.VERSION.RELEASE,
      securityPatch = Build.VERSION.SECURITY_PATCH,
      supportedAbis = supportedAbis,
      primaryProcessAbi = primaryAbi,
      totalRamBytes = memInfo.totalMem,
      availableRamBytes = memInfo.availMem,
      lowMemory = memInfo.lowMemory,
      totalStorageBytes = totalStorage,
      availableStorageBytes = availStorage,
      cpuCoreCount = Runtime.getRuntime().availableProcessors(),
      glEsVersion = glEsVersion,
      supportsVulkanHardwareLevel = supportsVulkan,
      ignoringBatteryOptimizations = ignoringBatteryOpt,
      backgroundRestricted = backgroundRestricted,
      hostPermissions = permMap,
      suBinaryDetectedInfoOnly = suExists,
    )
  }
}
