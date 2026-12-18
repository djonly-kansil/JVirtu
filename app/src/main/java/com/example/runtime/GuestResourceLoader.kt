package com.example.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.VirtualPackageRecord

data class LoadedGuestResources(
  val resources: Resources,
  val applicationInfo: ApplicationInfo,
  val strategy: String,
)

object GuestResourceLoader {

  fun load(
    hostContext: Context,
    pkg: VirtualPackageRecord,
    instanceDataDir: String,
    sessionId: String,
  ): LoadedGuestResources {
    val flags = PackageManager.GET_META_DATA
    val pkgInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          hostContext.packageManager.getPackageArchiveInfo(
            pkg.baseApkPath,
            PackageManager.PackageInfoFlags.of(flags.toLong()),
          )
        } else {
          @Suppress("DEPRECATION")
          hostContext.packageManager.getPackageArchiveInfo(pkg.baseApkPath, flags)
        }
      }.getOrNull()

    val appInfo =
      ApplicationInfo(pkgInfo?.applicationInfo ?: ApplicationInfo()).apply {
        packageName = pkg.packageName
        sourceDir = pkg.baseApkPath
        publicSourceDir = pkg.baseApkPath
        if (pkg.splitApkPaths.isNotEmpty()) {
          splitSourceDirs = pkg.splitApkPaths.toTypedArray()
          splitPublicSourceDirs = pkg.splitApkPaths.toTypedArray()
        }
        dataDir = instanceDataDir
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
          deviceProtectedDataDir = instanceDataDir
        }
        className = pkg.applicationClassName
      }

    // Strategy 1 (Public SDK): PackageManager.getResourcesForApplication(ApplicationInfo)
    runCatching {
      val res = hostContext.packageManager.getResourcesForApplication(appInfo)
      RuntimeLogStore.log(
        level = LogLevel.INFO,
        packageId = pkg.virtualPackageId,
        sessionId = sessionId,
        component = "GuestResourceLoader",
        event = "RESOURCES_LOADED",
        detail = "strategy=PUBLIC_SDK_GET_RESOURCES_FOR_APP splits=${pkg.splitApkPaths.size}",
      )
      return LoadedGuestResources(
        resources = res,
        applicationInfo = appInfo,
        strategy = "PUBLIC_SDK_GET_RESOURCES_FOR_APP",
      )
    }.onFailure { err ->
      RuntimeLogStore.log(
        level = LogLevel.WARN,
        packageId = pkg.virtualPackageId,
        sessionId = sessionId,
        component = "GuestResourceLoader",
        event = "PUBLIC_RESOURCES_FAILED",
        detail = "Falling back to multi-path AssetManager adapter: ${err.message}",
      )
    }

    // Strategy 2 (Fallback across base + ALL split paths with Android 13+ vs legacy handling)
    val allPaths = (listOf(pkg.baseApkPath) + pkg.splitApkPaths).filter { it.isNotBlank() }.distinct()
    val res = loadViaAssetManagerAdapter(hostContext, allPaths)
    RuntimeLogStore.log(
      level = LogLevel.WARN,
      packageId = pkg.virtualPackageId,
      sessionId = sessionId,
      component = "GuestResourceLoader",
      event = "RESOURCES_LOADED",
      detail = "strategy=EXPERIMENTAL_ASSET_MANAGER_ADAPTER paths=${allPaths.size}",
    )
    return LoadedGuestResources(
      resources = res,
      applicationInfo = appInfo,
      strategy = "EXPERIMENTAL_ASSET_MANAGER_ADAPTER",
    )
  }

  @SuppressLint("DiscouragedPrivateApi")
  @Suppress("DEPRECATION")
  private fun loadViaAssetManagerAdapter(hostContext: Context, apkPaths: List<String>): Resources {
    val assetManager = AssetManager::class.java.getDeclaredConstructor().newInstance()
    val addAssetPath =
      runCatching {
        AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java).apply {
          isAccessible = true
        }
      }.getOrElse { err ->
        throw IllegalStateException(
          "Android ${Build.VERSION.SDK_INT} blocked AssetManager.addAssetPath fallback: ${err.message}",
          err,
        )
      }

    apkPaths.forEachIndexed { idx, path ->
      val cookie = addAssetPath.invoke(assetManager, path) as Int
      check(cookie != 0) {
        "AssetManager.addAssetPath returned 0 for ${if (idx == 0) "base" else "split"} APK: $path"
      }
    }
    val hostRes = hostContext.resources
    return Resources(assetManager, hostRes.displayMetrics, hostRes.configuration)
  }
}
