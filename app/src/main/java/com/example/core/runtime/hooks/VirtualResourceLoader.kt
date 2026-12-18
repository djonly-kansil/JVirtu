package com.example.core.runtime.hooks

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Field

data class VirtualLoadedResources(
    val packageName: String,
    val apkPath: String,
    val assetManager: AssetManager,
    val resources: Resources,
    val loadedApkInjected: Boolean,
    val splitAssetPaths: List<String> = emptyList(),
)

/**
 * Loads target base + split APK AssetManager/Resources and registers a slot-isolated LoadedApk
 * entry in ActivityThread.mPackages inside `:vK` so cloned Activities and Views resolve authentic
 * layouts, strings, drawables, and themes from the host or imported split APKs.
 */
object VirtualResourceLoader {

    @Volatile
    var activeResources: VirtualLoadedResources? = null
        private set

    @Suppress("DEPRECATION")
    fun loadForPackage(
        baseContext: Context,
        packageName: String,
        apkPath: String,
        appInfo: ApplicationInfo?,
        isolatedClassLoader: ClassLoader,
        dataDirPath: String,
        splitApkPaths: List<String> = emptyList(),
    ): VirtualLoadedResources? {
        var resolvedAssetManager: AssetManager? = null
        var resolvedResources: Resources? = null
        val loadedSplits = mutableListOf<String>()

        val readableSplits = splitApkPaths.filter { it.isNotBlank() && File(it).canRead() }
        if (apkPath.isNotBlank() && File(apkPath).canRead()) {
            runCatching {
                val am = AssetManager::class.java.getDeclaredConstructor().apply {
                    isAccessible = true
                }.newInstance()
                val addAssetPath = AssetManager::class.java.getDeclaredMethod("addAssetPath", String::class.java).apply {
                    isAccessible = true
                }
                val baseCookie = addAssetPath.invoke(am, apkPath) as? Int ?: 0
                if (baseCookie > 0) {
                    readableSplits.forEach { splitPath ->
                        val splitCookie = runCatching { addAssetPath.invoke(am, splitPath) as? Int ?: 0 }.getOrDefault(0)
                        if (splitCookie > 0) {
                            loadedSplits.add(splitPath)
                        }
                    }
                    val baseRes = baseContext.resources
                    resolvedAssetManager = am
                    resolvedResources = Resources(am, baseRes.displayMetrics, baseRes.configuration)
                }
            }
        }

        if (resolvedResources == null) {
            runCatching {
                val pmRes = baseContext.packageManager.getResourcesForApplication(packageName)
                resolvedResources = pmRes
                resolvedAssetManager = pmRes.assets
            }
        }

        val finalRes = resolvedResources ?: return null
        val finalAssets = resolvedAssetManager ?: finalRes.assets
        val injected = injectLoadedApk(
            baseContext = baseContext,
            packageName = packageName,
            appInfo = appInfo,
            resources = finalRes,
            isolatedClassLoader = isolatedClassLoader,
            dataDirPath = dataDirPath,
            splitResDirs = loadedSplits,
        )

        return VirtualLoadedResources(
            packageName = packageName,
            apkPath = apkPath,
            assetManager = finalAssets,
            resources = finalRes,
            loadedApkInjected = injected,
            splitAssetPaths = loadedSplits,
        ).also { activeResources = it }
    }

    fun clear() {
        activeResources = null
    }

    private fun injectLoadedApk(
        baseContext: Context,
        packageName: String,
        appInfo: ApplicationInfo?,
        resources: Resources,
        isolatedClassLoader: ClassLoader,
        dataDirPath: String,
        splitResDirs: List<String>,
    ): Boolean {
        if (packageName == baseContext.packageName) return false
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getDeclaredMethod("currentActivityThread").apply {
                isAccessible = true
            }.invoke(null) ?: return false

            val mPackagesField = atClass.getDeclaredField("mPackages").apply {
                isAccessible = true
            }
            @Suppress("UNCHECKED_CAST")
            val mPackages = mPackagesField.get(currentAt) as? MutableMap<String, WeakReference<Any>>
                ?: return false

            val existing = mPackages[packageName]?.get()
            val loadedApk = existing ?: createLoadedApk(atClass, currentAt, appInfo) ?: return false

            findFieldRecursive(loadedApk.javaClass, "mClassLoader")?.apply {
                isAccessible = true
                set(loadedApk, isolatedClassLoader)
            }
            findFieldRecursive(loadedApk.javaClass, "mResources")?.apply {
                isAccessible = true
                set(loadedApk, resources)
            }
            if (splitResDirs.isNotEmpty()) {
                findFieldRecursive(loadedApk.javaClass, "mSplitResDirs")?.apply {
                    isAccessible = true
                    set(loadedApk, splitResDirs.toTypedArray())
                }
            }
            findFieldRecursive(loadedApk.javaClass, "mDataDir")?.apply {
                isAccessible = true
                set(loadedApk, dataDirPath)
            }
            findFieldRecursive(loadedApk.javaClass, "mDataDirFile")?.apply {
                isAccessible = true
                set(loadedApk, File(dataDirPath))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                findFieldRecursive(loadedApk.javaClass, "mDeviceProtectedDataDirFile")?.apply {
                    isAccessible = true
                    set(loadedApk, File(dataDirPath))
                }
            }

            mPackages[packageName] = WeakReference(loadedApk)
            true
        }.getOrDefault(false)
    }

    private fun createLoadedApk(
        atClass: Class<*>,
        currentAt: Any,
        appInfo: ApplicationInfo?,
    ): Any? {
        if (appInfo == null) return null
        return runCatching {
            val compatClass = Class.forName("android.content.res.CompatibilityInfo")
            val defaultCompat = compatClass.getDeclaredField("DEFAULT_COMPATIBILITY_INFO").apply {
                isAccessible = true
            }.get(null)
            val method = atClass.getDeclaredMethod(
                "getPackageInfoNoCheck",
                ApplicationInfo::class.java,
                compatClass,
            ).apply {
                isAccessible = true
            }
            method.invoke(currentAt, appInfo, defaultCompat)
        }.getOrNull()
    }

    private fun findFieldRecursive(startClass: Class<*>, name: String): Field? {
        var current: Class<*>? = startClass
        while (current != null && current != Any::class.java) {
            val found = runCatching { current.getDeclaredField(name) }.getOrNull()
            if (found != null) return found
            current = current.superclass
        }
        return null
    }
}
