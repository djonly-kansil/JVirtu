package com.example.runtime

import android.os.Build
import android.os.Process
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.VirtualPackageRecord
import com.example.storage.VirtualStorageManager
import java.io.File
import java.util.zip.ZipFile

data class NativeExtractionResult(
  val selectedAbi: String?,
  val extractedDir: File,
  val extractedLibraries: List<String>,
  val probeResult: AdapterProbeResult,
  val warnings: List<String>,
)

/**
 * Stage 6 Native Runtime & ABI Extractor.
 * Resolves the highest-priority compatible ABI matching the active Host process bitness,
 * extracts .so files safely into files/virtual/guests/<pkgId>/lib/<abi>/, and records diagnostics.
 */
object NativeLibraryManager {

  fun selectBestAbi(
    availableAbisInApk: Set<String>,
    deviceSupportedAbis: List<String>,
    processIs64Bit: Boolean,
  ): Pair<String?, List<String>> {
    if (availableAbisInApk.isEmpty()) {
      return null to emptyList()
    }
    val warnings = mutableListOf<String>()
    val bitnessAbis =
      if (processIs64Bit) {
        deviceSupportedAbis.filter { it == "arm64-v8a" || it == "x86_64" || it == "riscv64" }
      } else {
        deviceSupportedAbis.filter { it == "armeabi-v7a" || it == "armeabi" || it == "x86" }
      }

    val chosen = bitnessAbis.firstOrNull { it in availableAbisInApk }
    if (chosen == null) {
      val processKind = if (processIs64Bit) "64-bit" else "32-bit"
      warnings +=
        "Host process is $processKind (${bitnessAbis.joinToString()}), but APK only provides native ABIs: ${availableAbisInApk.sorted().joinToString()}. dlopen() in Host process will fail with UnsatisfiedLinkError."
    }
    return chosen to warnings
  }

  fun prepareNativeLibraries(
    pkg: VirtualPackageRecord,
    storageManager: VirtualStorageManager,
    sessionId: String,
    instanceId: String,
  ): NativeExtractionResult {
    val processIs64Bit = runCatching { Process.is64Bit() }.getOrDefault(true)
    val supportedAbis = Build.SUPPORTED_ABIS.toList()
    val apkFiles =
      (listOf(pkg.baseApkPath) + pkg.splitApkPaths)
        .map { File(it) }
        .filter { it.exists() && it.isFile }

    val availableAbis = sortedSetOf<String>()
    apkFiles.forEach { apk ->
      runCatching {
        ZipFile(apk).use { zip ->
          val entries = zip.entries()
          while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (name.startsWith("lib/") && name.endsWith(".so")) {
              val parts = name.split('/')
              if (parts.size == 3 && parts[1].isNotBlank()) {
                availableAbis.add(parts[1])
              }
            }
          }
        }
      }
    }

    val rootNativeDir = storageManager.guestNativeDir(pkg.virtualPackageId)
    if (availableAbis.isEmpty()) {
      return NativeExtractionResult(
        selectedAbi = "noarch",
        extractedDir = rootNativeDir,
        extractedLibraries = emptyList(),
        probeResult =
          AdapterProbeResult(
            component = "NativeRuntime",
            status = CompatibilityStatus.WORKING,
            detail = "Pure DEX APK (no native .so libraries)",
          ),
        warnings = emptyList(),
      )
    }

    val (selectedAbi, warnings) = selectBestAbi(availableAbis, supportedAbis, processIs64Bit)
    if (selectedAbi == null) {
      RuntimeLogStore.log(
        level = LogLevel.WARN,
        packageId = pkg.virtualPackageId,
        instanceId = instanceId,
        sessionId = sessionId,
        component = "NativeLibraryManager",
        event = "ABI_MISMATCH_PROCESS_BITNESS",
        detail = warnings.joinToString(" | "),
      )
      return NativeExtractionResult(
        selectedAbi = null,
        extractedDir = rootNativeDir,
        extractedLibraries = emptyList(),
        probeResult =
          AdapterProbeResult(
            component = "NativeRuntime",
            status = CompatibilityStatus.BLOCKED,
            detail = warnings.firstOrNull() ?: "No matching ABI for process bitness",
          ),
        warnings = warnings,
      )
    }

    val abiDir = storageManager.resolveChildSafe(rootNativeDir, selectedAbi).apply { mkdirs() }
    val extractedNames = mutableListOf<String>()
    val prefix = "lib/$selectedAbi/"

    val result = runCatching {
      apkFiles.forEach { apk ->
        ZipFile(apk).use { zip ->
          val entries = zip.entries()
          while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory || !entry.name.startsWith(prefix) || !entry.name.endsWith(".so")) {
              continue
            }
            val soName = entry.name.removePrefix(prefix)
            if (soName.contains('/') || soName.contains('\\') || soName.contains("..")) {
              throw SecurityException("Rejected unsafe native library entry: ${entry.name}")
            }
            val destFile = storageManager.resolveChildSafe(abiDir, soName)
            if (!destFile.exists() || destFile.length() != entry.size) {
              zip.getInputStream(entry).use { input ->
                destFile.outputStream().use { out -> input.copyTo(out) }
              }
              destFile.setExecutable(true, true)
              destFile.setReadable(true, false)
            }
            extractedNames += soName
          }
        }
      }
    }

    return result.fold(
      onSuccess = {
        val uniqueLibs = extractedNames.distinct().sorted()
        RuntimeLogStore.log(
          level = LogLevel.INFO,
          packageId = pkg.virtualPackageId,
          instanceId = instanceId,
          sessionId = sessionId,
          component = "NativeLibraryManager",
          event = "NATIVE_LIBS_EXTRACTED",
          detail = "abi=$selectedAbi count=${uniqueLibs.size} libs=${uniqueLibs.joinToString()}",
        )
        NativeExtractionResult(
          selectedAbi = selectedAbi,
          extractedDir = abiDir,
          extractedLibraries = uniqueLibs,
          probeResult =
            AdapterProbeResult(
              component = "NativeRuntime",
              status = CompatibilityStatus.PARTIAL,
              detail = "Extracted ${uniqueLibs.size} .so for $selectedAbi (linker dependencies tested only when Guest invokes System.loadLibrary)",
            ),
          warnings = warnings,
        )
      },
      onFailure = { err ->
        RuntimeLogStore.log(
          level = LogLevel.ERROR,
          packageId = pkg.virtualPackageId,
          instanceId = instanceId,
          sessionId = sessionId,
          component = "NativeLibraryManager",
          event = "NATIVE_EXTRACTION_FAILED",
          detail = err.message ?: "Native library extraction error",
          throwable = err,
        )
        NativeExtractionResult(
          selectedAbi = selectedAbi,
          extractedDir = abiDir,
          extractedLibraries = emptyList(),
          probeResult =
            AdapterProbeResult(
              component = "NativeRuntime",
              status = CompatibilityStatus.BLOCKED,
              detail = "Extraction failed: ${err.message}",
            ),
          warnings = warnings + (err.message ?: "Extraction failure"),
        )
      },
    )
  }
}
