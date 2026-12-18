package com.example.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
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
    val flags = android.content.pm.PackageManager.GET_META_DATA
    val pkgInfo =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        hostContext.packageManager.getPackageArchiveInfo(
          pkg.baseApkPath,
          android.content.pm.PackageManager.PackageInfoFlags.of(flags.toLong()),
        )
      } else {
        @Suppress("DEPRECATION")
        hostContext.packageManager.getPackageArchiveInfo(pkg.baseApkPath, flags)
      }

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
        detail = "strategy=PUBLIC_SDK_GET_RESOURCES_FOR_APP",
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
        detail = "Falling back to experimental AssetManager adapter: ${err.message}",
      )
    }

    // Strategy 2 (Experimental fallback): isolated AssetManager.addAssetPath
    val res = loadViaAssetManagerAdapter(hostContext, pkg.baseApkPath)
    RuntimeLogStore.log(
      level = LogLevel.WARN,
      packageId = pkg.virtualPackageId,
      sessionId = sessionId,
      component = "GuestResourceLoader",
      event = "RESOURCES_LOADED",
      detail = "strategy=EXPERIMENTAL_ASSET_MANAGER_ADAPTER",
    )
    return LoadedGuestResources(
      resources = res,
      applicationInfo = appInfo,
      strategy = "EXPERIMENTAL_ASSET_MANAGER_ADAPTER",
    )
  }

  @SuppressLint("DiscouragedPrivateApi")
  @Suppress("DEPRECATION")
  private fun loadViaAssetManagerAdapter(hostContext: Context, apkPath: String): Resources {
    val assetManager = AssetManager::class.java.getDeclaredConstructor().newInstance()
    val addAssetPath = AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java)
    addAssetPath.isAccessible = true
    val cookie = addAssetPath.invoke(assetManager, apkPath) as Int
    check(cookie != 0) { "AssetManager.addAssetPath returned 0 for $apkPath" }
    val hostRes = hostContext.resources
    return Resources(assetManager, hostRes.displayMetrics, hostRes.configuration)
  }
}
