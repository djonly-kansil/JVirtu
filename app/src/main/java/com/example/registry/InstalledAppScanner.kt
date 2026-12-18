package com.example.registry

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

/**
 * Optional, best-effort scanner for user-installed launcher apps via PackageManager <queries>.
 * Never attempts to read /data/data/<package>; only checks whether base/split APKs are readable
 * and guides users to SAF import when OS visibility or split access is restricted.
 */
object InstalledAppScanner {

  fun scanLauncherApps(context: Context): List<InstalledAppCandidate> {
    val pm = context.packageManager
    val intent =
      Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
      }

    val resolved =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
      }

    val seenPackages = hashSetOf<String>()
    val candidates = mutableListOf<InstalledAppCandidate>()

    for (ri in resolved) {
      val appInfo = ri.activityInfo?.applicationInfo ?: continue
      val pkgName = appInfo.packageName ?: continue
      if (pkgName == context.packageName || !seenPackages.add(pkgName)) continue

      val basePath = appInfo.publicSourceDir ?: appInfo.sourceDir
      val splits = appInfo.splitPublicSourceDirs?.toList() ?: appInfo.splitSourceDirs?.toList() ?: emptyList()

      val baseFile = basePath?.let { File(it) }
      val baseReadable = baseFile?.exists() == true && baseFile.canRead()
      val allSplitsReadable = splits.all { path -> File(path).let { it.exists() && it.canRead() } }

      val unreadableReason =
        when {
          basePath.isNullOrBlank() -> "No APK path exposed by PackageManager"
          !baseReadable -> "Base APK path unreadable; use SAF Import"
          splits.isNotEmpty() && !allSplitsReadable -> "One or more split APKs unreadable; use SAF Import"
          else -> null
        }

      val pkgInfo =
        runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0L))
          } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(pkgName, 0)
          }
        }.getOrNull()

      val vCode =
        if (pkgInfo != null) {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
          else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        } else {
          0L
        }

      val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(pkgName)
      candidates +=
        InstalledAppCandidate(
          packageName = pkgName,
          label = label,
          versionName = pkgInfo?.versionName ?: "unknown",
          versionCode = vCode,
          sourceApkPath = basePath.orEmpty(),
          splitApkPaths = splits,
          isBaseReadable = baseReadable && allSplitsReadable,
          unreadableReason = unreadableReason,
        )
    }
    return candidates.sortedBy { it.label.lowercase() }
  }
}
