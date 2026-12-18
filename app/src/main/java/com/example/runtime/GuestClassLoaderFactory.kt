package com.example.runtime

import android.content.Context
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import dalvik.system.DexClassLoader
import java.io.File
import java.util.zip.ZipFile

object GuestClassLoaderFactory {

  fun buildDexPath(baseApkPath: String, splitApkPaths: List<String> = emptyList()): String =
    (listOf(baseApkPath) + splitApkPaths)
      .filter { it.isNotBlank() }
      .distinct()
      .joinToString(File.pathSeparator)

  fun resolveBootParent(hostContext: Context): ClassLoader =
    hostContext.classLoader.parent ?: ClassLoader.getSystemClassLoader()

  /**
   * Creates a dependency-ordered ClassLoader hierarchy:
   * Base APK -> Feature splits (ordered by configForSplit dependency) -> Config splits with DEX.
   * Pure resource/native splits without classes*.dex do not require separate DexClassLoader layers.
   */
  fun create(
    hostContext: Context,
    baseApkPath: String,
    splitApkPaths: List<String>,
    optimizedCodeCacheDir: File,
    nativeLibraryDir: File,
    splitNames: List<String> = emptyList(),
    splitDependencies: Map<String, String> = emptyMap(),
  ): Pair<ClassLoader, AdapterProbeResult> {
    val parent = resolveBootParent(hostContext)
    optimizedCodeCacheDir.mkdirs()
    nativeLibraryDir.mkdirs()

    val baseLoader =
      DexClassLoader(
        baseApkPath,
        optimizedCodeCacheDir.absolutePath,
        nativeLibraryDir.absolutePath,
        parent,
      )

    val orderedSplits = orderSplitsByDependency(splitNames, splitApkPaths, splitDependencies)
    val loadersByName = linkedMapOf<String, ClassLoader>("" to baseLoader)
    var leafLoader: ClassLoader = baseLoader
    var splitDexCount = 0

    orderedSplits.forEach { (splitName, splitPath) ->
      if (splitPath.isBlank() || !File(splitPath).exists()) return@forEach
      val hasDex = apkContainsDex(splitPath)
      if (!hasDex) return@forEach
      val depName = splitDependencies[splitName].orEmpty()
      val splitParent = loadersByName[depName] ?: leafLoader
      val splitOptDir =
        File(optimizedCodeCacheDir, "split_${splitName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}")
          .apply { mkdirs() }
      val splitLoader =
        DexClassLoader(
          splitPath,
          splitOptDir.absolutePath,
          nativeLibraryDir.absolutePath,
          splitParent,
        )
      loadersByName[splitName] = splitLoader
      leafLoader = splitLoader
      splitDexCount++
    }

    val probe =
      AdapterProbeResult(
        component = "DexClassLoader",
        status = CompatibilityStatus.WORKING,
        detail =
          "parent=${parent.javaClass.simpleName}, splitDexLoaders=$splitDexCount, nativeDir=${nativeLibraryDir.name}",
      )
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      component = "GuestClassLoaderFactory",
      event = "CLASSLOADER_CHAIN_READY",
      detail = probe.detail,
    )
    return leafLoader to probe
  }

  internal fun orderSplitsByDependency(
    splitNames: List<String>,
    splitApkPaths: List<String>,
    splitDependencies: Map<String, String>,
  ): List<Pair<String, String>> {
    val pairs =
      splitApkPaths.mapIndexed { idx, path ->
        val name = splitNames.getOrNull(idx) ?: File(path).nameWithoutExtension
        name to path
      }
    val byName = pairs.associateBy { it.first }
    val visited = hashSetOf<String>()
    val result = mutableListOf<Pair<String, String>>()

    fun visit(name: String, visiting: MutableSet<String>) {
      if (name in visited || name in visiting) return
      visiting += name
      val dep = splitDependencies[name]
      if (!dep.isNullOrBlank() && dep in byName) {
        visit(dep, visiting)
      }
      visiting -= name
      visited += name
      byName[name]?.let { result += it }
    }

    pairs.forEach { (name, _) -> visit(name, hashSetOf()) }
    return result
  }

  private fun apkContainsDex(apkPath: String): Boolean {
    return runCatching {
      ZipFile(apkPath).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
          val n = entries.nextElement().name
          if (n == "classes.dex" || n.matches(Regex("classes\\d+\\.dex"))) return true
        }
        false
      }
    }.getOrDefault(false)
  }
}
