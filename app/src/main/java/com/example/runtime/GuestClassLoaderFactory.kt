package com.example.runtime

import android.content.Context
import dalvik.system.DexClassLoader
import java.io.File

object GuestClassLoaderFactory {

  fun buildDexPath(baseApkPath: String, splitApkPaths: List<String> = emptyList()): String =
    (listOf(baseApkPath) + splitApkPaths)
      .filter { it.isNotBlank() }
      .distinct()
      .joinToString(File.pathSeparator)

  fun resolveBootParent(hostContext: Context): ClassLoader =
    hostContext.classLoader.parent ?: ClassLoader.getSystemClassLoader()

  fun create(
    hostContext: Context,
    baseApkPath: String,
    splitApkPaths: List<String>,
    optimizedCodeCacheDir: File,
    nativeLibraryDir: File,
  ): Pair<ClassLoader, AdapterProbeResult> {
    val dexPath = buildDexPath(baseApkPath, splitApkPaths)
    val parent = resolveBootParent(hostContext)
    optimizedCodeCacheDir.mkdirs()
    nativeLibraryDir.mkdirs()

    val loader =
      DexClassLoader(
        dexPath,
        optimizedCodeCacheDir.absolutePath,
        nativeLibraryDir.absolutePath,
        parent,
      )
    val probe =
      AdapterProbeResult(
        component = "DexClassLoader",
        status = CompatibilityStatus.WORKING,
        detail = "parent=${parent.javaClass.simpleName}, nativeDir=${nativeLibraryDir.name}",
      )
    return loader to probe
  }
}
