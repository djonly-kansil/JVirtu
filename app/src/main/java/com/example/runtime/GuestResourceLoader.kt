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
import java.io.File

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

    val existingSplits =
      pkg.splitApkPaths
        .filter { it.isNotBlank() && File(it).exists() }
        .distinct()

    val appInfo =
      ApplicationInfo(pkgInfo?.applicationInfo ?: ApplicationInfo()).apply {
        packageName = pkg.packageName
        sourceDir = pkg.baseApkPath
        publicSourceDir = pkg.baseApkPath
        if (existingSplits.isNotEmpty()) {
          splitSourceDirs = existingSplits.toTypedArray()
          splitPublicSourceDirs = existingSplits.toTypedArray()
          splitNames =
            if (pkg.splitNames.size == existingSplits.size) pkg.splitNames.toTypedArray()
            else existingSplits.map { File(it).nameWithoutExtension }.toTypedArray()
        }
        dataDir = instanceDataDir
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
          deviceProtectedDataDir = instanceDataDir
        }
        className = pkg.applicationClassName
      }

    val allExpectedPaths =
      (listOf(pkg.baseApkPath) + existingSplits)
        .filter { it.isNotBlank() && File(it).exists() }
        .distinct()

    // Strategy 1 (Public SDK): PackageManager.getResourcesForApplication(ApplicationInfo)
    runCatching {
      val res = hostContext.packageManager.getResourcesForApplication(appInfo)
      val missingSplits = findMissingAssetPaths(res.assets, allExpectedPaths)
      if (missingSplits.isEmpty()) {
        RuntimeLogStore.log(
          level = LogLevel.INFO,
          packageId = pkg.virtualPackageId,
          sessionId = sessionId,
          component = "GuestResourceLoader",
          event = "RESOURCES_LOADED",
          detail =
            "strategy=PUBLIC_SDK_GET_RESOURCES_FOR_APP splits=${existingSplits.size} verifiedPaths=${allExpectedPaths.size}",
        )
        return LoadedGuestResources(
          resources = res,
          applicationInfo = appInfo,
          strategy = "PUBLIC_SDK_GET_RESOURCES_FOR_APP",
        )
      }
      RuntimeLogStore.log(
        level = LogLevel.WARN,
        packageId = pkg.virtualPackageId,
        sessionId = sessionId,
        component = "GuestResourceLoader",
        event = "SPLITS_MISSING_IN_PUBLIC_RESOURCES",
        detail = "missing=${missingSplits.size}/${allExpectedPaths.size}; rebuilding full multi-split AssetManager",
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

    // Strategy 2 (Fallback across base + ALL split paths)
    val res = loadViaAssetManagerAdapter(hostContext, allExpectedPaths)
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = pkg.virtualPackageId,
      sessionId = sessionId,
      component = "GuestResourceLoader",
      event = "RESOURCES_LOADED",
      detail = "strategy=MULTI_PATH_ASSET_MANAGER_ADAPTER paths=${allExpectedPaths.size}",
    )
    return LoadedGuestResources(
      resources = res,
      applicationInfo = appInfo,
      strategy = "MULTI_PATH_ASSET_MANAGER_ADAPTER",
    )
  }

  private fun findMissingAssetPaths(assetManager: AssetManager, expectedPaths: List<String>): List<String> {
    if (expectedPaths.size <= 1) return emptyList()
    val loadedPaths = inspectLoadedApkPaths(assetManager) ?: return emptyList()
    val loadedCanon = loadedPaths.mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
    return expectedPaths.filter { expected ->
      val canon = runCatching { File(expected).canonicalPath }.getOrDefault(expected)
      expected !in loadedPaths && canon !in loadedCanon
    }
  }

  @SuppressLint("PrivateApi")
  private fun inspectLoadedApkPaths(assetManager: AssetManager): Set<String>? {
    return runCatching {
      val getApkAssets = AssetManager::class.java.getDeclaredMethod("getApkAssets")
      getApkAssets.isAccessible = true
      val apkAssets = getApkAssets.invoke(assetManager) as? Array<*> ?: return null
      val paths = linkedSetOf<String>()
      apkAssets.forEach { entry ->
        if (entry != null) {
          val getAssetPath = entry.javaClass.getDeclaredMethod("getAssetPath")
          getAssetPath.isAccessible = true
          (getAssetPath.invoke(entry) as? String)?.let { paths += it }
        }
      }
      paths
    }.getOrNull()
  }

  @SuppressLint("DiscouragedPrivateApi", "PrivateApi")
  @Suppress("DEPRECATION")
  private fun loadViaAssetManagerAdapter(hostContext: Context, apkPaths: List<String>): Resources {
    val hostRes = hostContext.resources
    val assetManager = AssetManager::class.java.getDeclaredConstructor().newInstance()

    // Prefer addAssetPath across all base + split APKs; fall back to ApkAssets.loadFromPath + setApkAssets on API 28+
    val addAssetPath =
      runCatching {
        AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java).apply {
          isAccessible = true
        }
      }.getOrNull()

    var addedWithMethod = false
    if (addAssetPath != null) {
      val methodOk =
        runCatching {
          apkPaths.forEachIndexed { idx, path ->
            val cookie = addAssetPath.invoke(assetManager, path) as Int
            check(cookie != 0) {
              "AssetManager.addAssetPath returned 0 for ${if (idx == 0) "base" else "split"} APK: $path"
            }
          }
          true
        }.getOrDefault(false)
      addedWithMethod = methodOk
    }

    if (!addedWithMethod && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val apkAssetsClass = Class.forName("android.content.res.ApkAssets")
      val loadFromPath =
        apkAssetsClass.getDeclaredMethod("loadFromPath", String::class.java).apply {
          isAccessible = true
        }
      val loaded =
        apkPaths.map { path -> loadFromPath.invoke(null, path)!! }
      val typedArray = java.lang.reflect.Array.newInstance(apkAssetsClass, loaded.size)
      loaded.forEachIndexed { i, item -> java.lang.reflect.Array.set(typedArray, i, item) }
      val setApkAssets =
        AssetManager::class.java.getDeclaredMethod(
          "setApkAssets",
          typedArray.javaClass,
          Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
      setApkAssets.invoke(assetManager, typedArray, false)
      return Resources(assetManager, hostRes.displayMetrics, hostRes.configuration)
    }

    if (!addedWithMethod) {
      error("Android ${Build.VERSION.SDK_INT} could not mount AssetManager paths for Guest APKs")
    }
    return Resources(assetManager, hostRes.displayMetrics, hostRes.configuration)
  }
}
