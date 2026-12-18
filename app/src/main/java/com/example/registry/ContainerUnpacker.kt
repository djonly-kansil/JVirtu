package com.example.registry

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

data class ContainerMetadataHints(
  val packageNameHint: String? = null,
  val versionCodeHint: Long? = null,
  val splitEntriesHint: List<String> = emptyList(),
)

data class ExtractedContainerSet(
  val containerFormat: String,
  val apkFiles: List<Pair<String, File>>,
  val hints: ContainerMetadataHints,
)

class DangerousZipException(message: String) : SecurityException(message)

/**
 * Safely unpacks APK/APKS/APKM/XAPK container archives into private staging directories
 * with zip-slip protection, entry-count caps, and hard extraction byte limits.
 * Container metadata (info.json, manifest.json, toc.pb) is parsed as advisory hints only;
 * authoritative metadata always comes from each APK's binary AndroidManifest.xml.
 */
object ContainerUnpacker {
  const val MAX_EXTRACTION_BYTES = 1_500_000_000L // 1.5 GB total unpacked limit
  const val MAX_ZIP_ENTRIES = 2048
  const val MAX_METADATA_FILE_BYTES = 2 * 1024 * 1024L // 2 MB

  fun detectFormat(displayName: String, stagedFile: File): String {
    val lower = displayName.lowercase()
    return when {
      lower.endsWith(".apks") -> "APKS"
      lower.endsWith(".apkm") -> "APKM"
      lower.endsWith(".xapk") -> "XAPK"
      lower.endsWith(".apk") -> "APK"
      isContainerZip(stagedFile) -> "APKS"
      else -> "APK"
    }
  }

  private fun isContainerZip(file: File): Boolean {
    return runCatching {
      java.util.zip.ZipFile(file).use { zip ->
        val hasBaseManifest = zip.getEntry("AndroidManifest.xml") != null
        if (hasBaseManifest) return false
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
          if (entries.nextElement().name.lowercase().endsWith(".apk")) return true
        }
        false
      }
    }.getOrDefault(false)
  }

  fun extractIfContainer(
    displayName: String,
    stagedInputFile: File,
    extractRootDir: File,
  ): ExtractedContainerSet {
    val format = detectFormat(displayName, stagedInputFile)
    if (format == "APK") {
      return ExtractedContainerSet(
        containerFormat = "APK",
        apkFiles = listOf(displayName to stagedInputFile),
        hints = ContainerMetadataHints(),
      )
    }

    extractRootDir.mkdirs()
    val extractedApks = mutableListOf<Pair<String, File>>()
    var totalExtractedBytes = 0L
    var entryCount = 0
    var infoJsonBytes: ByteArray? = null
    var manifestJsonBytes: ByteArray? = null
    var tocPbBytes: ByteArray? = null

    stagedInputFile.inputStream().use { rawStream ->
      ZipInputStream(rawStream).use { zip ->
        var entry = zip.nextEntry
        while (entry != null) {
          entryCount++
          if (entryCount > MAX_ZIP_ENTRIES) {
            throw DangerousZipException("Archive exceeds max entry limit ($MAX_ZIP_ENTRIES): $displayName")
          }
          val rawName = entry.name
          val safeRel = validateSafeZipPath(rawName)
          if (!entry.isDirectory) {
            val lower = safeRel.lowercase()
            if (lower.endsWith(".apk")) {
              val dest = resolveSafeChild(extractRootDir, safeRel)
              dest.parentFile?.mkdirs()
              val written = copyBounded(zip, dest, MAX_EXTRACTION_BYTES - totalExtractedBytes)
              totalExtractedBytes += written
              val labelName = File(safeRel).name
              extractedApks += labelName to dest
            } else if (safeRel == "info.json" || safeRel.endsWith("/info.json")) {
              infoJsonBytes = readBoundedBytes(zip, MAX_METADATA_FILE_BYTES)
            } else if (safeRel == "manifest.json" || safeRel.endsWith("/manifest.json")) {
              manifestJsonBytes = readBoundedBytes(zip, MAX_METADATA_FILE_BYTES)
            } else if (safeRel == "toc.pb" || safeRel.endsWith("/toc.pb")) {
              tocPbBytes = readBoundedBytes(zip, MAX_METADATA_FILE_BYTES)
            }
          }
          zip.closeEntry()
          entry = zip.nextEntry
        }
      }
    }

    if (extractedApks.isEmpty()) {
      throw IllegalArgumentException("No APK files found inside $format archive ($displayName)")
    }

    val hints = parseMetadataHints(infoJsonBytes, manifestJsonBytes, tocPbBytes)
    return ExtractedContainerSet(
      containerFormat = format,
      apkFiles = extractedApks,
      hints = hints,
    )
  }

  fun validateSafeZipPath(rawName: String): String {
    val normalized = rawName.replace('\\', '/')
    if (
      normalized.isBlank() ||
        normalized.startsWith("/") ||
        normalized == ".." ||
        normalized.startsWith("../") ||
        normalized.contains("/../") ||
        normalized.endsWith("/..") ||
        normalized.contains('\u0000')
    ) {
      throw DangerousZipException("Rejected unsafe ZIP entry path (zip-slip): $rawName")
    }
    return normalized
  }

  private fun resolveSafeChild(parent: File, relativePath: String): File {
    val parentCanon = parent.canonicalFile
    val candidate = File(parentCanon, relativePath).canonicalFile
    val parentPrefix = "${parentCanon.path}${File.separator}"
    if (candidate.path != parentCanon.path && !candidate.path.startsWith(parentPrefix)) {
      throw DangerousZipException("Rejected ZIP path escaping staging directory: $relativePath")
    }
    return candidate
  }

  private fun copyBounded(input: InputStream, dest: File, remainingBudget: Long): Long {
    var total = 0L
    val buf = ByteArray(16 * 1024)
    FileOutputStream(dest).use { out ->
      while (true) {
        val n = input.read(buf)
        if (n <= 0) break
        total += n
        if (total > remainingBudget) {
          throw DangerousZipException(
            "Archive extraction exceeded safety size limit (${MAX_EXTRACTION_BYTES / (1024 * 1024)} MB)"
          )
        }
        out.write(buf, 0, n)
      }
    }
    return total
  }

  private fun readBoundedBytes(input: InputStream, maxBytes: Long): ByteArray {
    val buf = ByteArray(4096)
    val out = java.io.ByteArrayOutputStream()
    var total = 0L
    while (true) {
      val n = input.read(buf)
      if (n <= 0) break
      total += n
      if (total > maxBytes) break
      out.write(buf, 0, n)
    }
    return out.toByteArray()
  }

  internal fun parseMetadataHints(
    infoJson: ByteArray?,
    manifestJson: ByteArray?,
    tocPb: ByteArray?,
  ): ContainerMetadataHints {
    var pkgHint: String? = null
    var verHint: Long? = null
    val splitsHint = mutableListOf<String>()

    // APKM info.json
    infoJson?.let { bytes ->
      runCatching {
        val obj = JSONObject(String(bytes, Charsets.UTF_8))
        pkgHint = obj.optString("pname").takeIf { it.isNotBlank() } ?: pkgHint
        val vCode = obj.optLong("versioncode", -1L)
        if (vCode > 0) verHint = vCode
      }
    }

    // XAPK manifest.json
    manifestJson?.let { bytes ->
      runCatching {
        val obj = JSONObject(String(bytes, Charsets.UTF_8))
        pkgHint = obj.optString("package_name").takeIf { it.isNotBlank() } ?: pkgHint
        val vCode = obj.optString("version_code").toLongOrNull() ?: obj.optLong("version_code", -1L)
        if (vCode > 0) verHint = vCode
        val splitArr = obj.optJSONArray("split_apks")
        if (splitArr != null) {
          for (i in 0 until splitArr.length()) {
            val item = splitArr.optJSONObject(i) ?: continue
            item.optString("id").takeIf { it.isNotBlank() }?.let { splitsHint += it }
          }
        }
      }
    }

    // Bundletool toc.pb (scan UTF-8 path hints safely; authoritative truth remains binary AXML)
    tocPb?.let { bytes ->
      runCatching {
        val text = String(bytes, Charsets.UTF_8)
        Regex("[a-zA-Z0-9_./-]+\\.apk").findAll(text).forEach { m ->
          splitsHint += m.value
        }
      }
    }

    return ContainerMetadataHints(
      packageNameHint = pkgHint,
      versionCodeHint = verHint,
      splitEntriesHint = splitsHint.distinct(),
    )
  }
}
