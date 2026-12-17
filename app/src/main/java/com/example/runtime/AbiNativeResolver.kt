package com.example.runtime

import android.os.Build
import com.example.storage.VirtualStorageManager
import java.io.File
import java.util.zip.ZipFile

data class NativeResolutionReport(
  val selectedAbi: String?,
  val nativeLibraryDir: File,
  val extractedLibraries: List<String>,
  val deviceSupportedAbis: List<String>,
  val apkAvailableAbis: List<String>,
  val warnings: List<String>,
)

class AbiNativeResolver(private val storage: VirtualStorageManager) {

  fun prepareNativeLibraries(
    virtualPackageId: String,
    apkFiles: List<File>,
    deviceAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
  ): NativeResolutionReport {
    val availableByAbi = linkedMapOf<String, MutableList<Pair<File, String>>>()

    for (apk in apkFiles) {
      if (!apk.exists()) continue
      runCatching {
        ZipFile(apk).use { zip ->
          val entries = zip.entries()
          while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            val name = entry.name
            if (!entry.isDirectory && name.startsWith("lib/") && name.endsWith(".so")) {
              val parts = name.split("/")
              if (parts.size >= 3) {
                val abi = parts[1]
                availableByAbi.getOrPut(abi) { mutableListOf() } += apk to name
              }
            }
          }
        }
      }
    }

    val apkAbis = availableByAbi.keys.toList()
    val selectedAbi = deviceAbis.firstOrNull { it in availableByAbi.keys }
    val warnings = mutableListOf<String>()
    val targetAbiFolder = selectedAbi ?: deviceAbis.firstOrNull() ?: "noarch"
    val nativeDir = storage.getGuestNativeDir(virtualPackageId, targetAbiFolder)

    if (apkAbis.isNotEmpty() && selectedAbi == null) {
      warnings += "No APK native ABI $apkAbis matches device ABIs $deviceAbis."
      return NativeResolutionReport(
        selectedAbi = null,
        nativeLibraryDir = nativeDir,
        extractedLibraries = emptyList(),
        deviceSupportedAbis = deviceAbis,
        apkAvailableAbis = apkAbis,
        warnings = warnings,
      )
    }

    val extracted = mutableListOf<String>()
    if (selectedAbi != null) {
      val entriesForAbi = availableByAbi[selectedAbi].orEmpty()
      for ((apk, entryName) in entriesForAbi) {
        val libName = entryName.substringAfterLast('/')
        val outFile = storage.resolveSafeChild(nativeDir, libName)
        runCatching {
          ZipFile(apk).use { zip ->
            val zipEntry = zip.getEntry(entryName) ?: return@use
            if (!outFile.exists() || outFile.length() != zipEntry.size) {
              zip.getInputStream(zipEntry).use { input ->
                val bytes = input.readBytes()
                storage.atomicWriteBytes(outFile, bytes)
              }
              outFile.setExecutable(true, false)
              outFile.setReadable(true, false)
            }
            extracted += libName
          }
        }.onFailure { err ->
          warnings += "Failed extracting $entryName: ${err.message}"
        }
      }
    }

    return NativeResolutionReport(
      selectedAbi = selectedAbi,
      nativeLibraryDir = nativeDir,
      extractedLibraries = extracted.distinct(),
      deviceSupportedAbis = deviceAbis,
      apkAvailableAbis = apkAbis,
      warnings = warnings,
    )
  }
}
