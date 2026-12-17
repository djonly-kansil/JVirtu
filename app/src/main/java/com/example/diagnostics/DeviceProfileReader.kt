package com.example.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.Process
import android.os.StatFs
import java.io.File

data class DeviceProfile(
  val manufacturer: String,
  val brand: String,
  val model: String,
  val device: String,
  val product: String,
  val sdkInt: Int,
  val release: String,
  val securityPatch: String,
  val supportedAbis: List<String>,
  val processAbi: String,
  val cpuCores: Int,
  val totalRamMb: Long,
  val availableRamMb: Long,
  val totalStorageMb: Long,
  val availableStorageMb: Long,
  val hostPackageName: String,
  val hostUid: Int,
  val rootBinaryDetected: Boolean,
)

object DeviceProfileReader {
  fun read(context: Context): DeviceProfile {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)

    val statFs = StatFs(Environment.getDataDirectory().absolutePath)
    val totalStorageMb = statFs.totalBytes / (1024L * 1024L)
    val availStorageMb = statFs.availableBytes / (1024L * 1024L)

    val processAbi =
      if (Process.is64Bit()) {
        Build.SUPPORTED_64_BIT_ABIS.firstOrNull() ?: "64-bit"
      } else {
        Build.SUPPORTED_32_BIT_ABIS.firstOrNull() ?: "32-bit"
      }

    val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/vendor/bin/su")
    val hasSu = suPaths.any { File(it).exists() }

    return DeviceProfile(
      manufacturer = Build.MANUFACTURER,
      brand = Build.BRAND,
      model = Build.MODEL,
      device = Build.DEVICE,
      product = Build.PRODUCT,
      sdkInt = Build.VERSION.SDK_INT,
      release = Build.VERSION.RELEASE ?: "unknown",
      securityPatch = Build.VERSION.SECURITY_PATCH ?: "unknown",
      supportedAbis = Build.SUPPORTED_ABIS.toList(),
      processAbi = processAbi,
      cpuCores = Runtime.getRuntime().availableProcessors(),
      totalRamMb = memInfo.totalMem / (1024L * 1024L),
      availableRamMb = memInfo.availMem / (1024L * 1024L),
      totalStorageMb = totalStorageMb,
      availableStorageMb = availStorageMb,
      hostPackageName = context.packageName,
      hostUid = Process.myUid(),
      rootBinaryDetected = hasSu,
    )
  }

  fun isPackageInstalledInOs(context: Context, packageName: String): Boolean {
    return try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(
          packageName,
          PackageManager.PackageInfoFlags.of(0L),
        )
      } else {
        @Suppress("DEPRECATION") context.packageManager.getPackageInfo(packageName, 0)
      }
      true
    } catch (_: PackageManager.NameNotFoundException) {
      false
    } catch (_: Exception) {
      false
    }
  }
}
