package com.example.registry

import java.util.Locale
import kotlin.math.abs

data class DeviceSplitProfile(
  val supportedAbis: List<String>,
  val processIs64Bit: Boolean,
  val densityDpi: Int,
  val languageTags: List<String>,
)

data class SplitSelectionResult(
  val selectedScans: List<SingleApkScan>,
  val skippedDescriptions: List<String>,
)

/**
 * Selects optimal split APKs for the current device from a multi-split container (APKS/APKM/XAPK)
 * or large multi-APK selection:
 * - ABI: prefers host process bitness when available, falls back to deviceSupportedAbis (32-bit advisory handled by validator)
 * - Density: closest DPI bucket (ties favor higher DPI)
 * - Language: normalizes Indonesian (in <-> id), Hebrew (iw <-> he), Yiddish (ji <-> yi)
 */
object DeviceSplitSelector {
  private val DENSITY_BUCKETS =
    mapOf(
      "ldpi" to 120,
      "mdpi" to 160,
      "tvdpi" to 213,
      "hdpi" to 240,
      "xhdpi" to 320,
      "xxhdpi" to 480,
      "xxxhdpi" to 640,
    )

  private val ABI_TOKENS =
    mapOf(
      "arm64_v8a" to "arm64-v8a",
      "arm64-v8a" to "arm64-v8a",
      "armeabi_v7a" to "armeabi-v7a",
      "armeabi-v7a" to "armeabi-v7a",
      "armeabi" to "armeabi",
      "x86_64" to "x86_64",
      "x86" to "x86",
      "riscv64" to "riscv64",
    )

  fun normalizeLanguageCode(raw: String): String {
    val clean = raw.lowercase(Locale.US).replace('_', '-').substringBefore('-')
    return when (clean) {
      "in" -> "id"
      "iw" -> "he"
      "ji" -> "yi"
      else -> clean
    }
  }

  fun selectForDevice(
    scans: List<SingleApkScan>,
    profile: DeviceSplitProfile,
    filterContainerSplits: Boolean,
  ): SplitSelectionResult {
    if (!filterContainerSplits || scans.size <= 1) {
      return SplitSelectionResult(scans, emptyList())
    }

    val bases = scans.filter { it.splitName.isNullOrBlank() }
    val splits = scans.filter { !it.splitName.isNullOrBlank() }
    if (splits.isEmpty()) {
      return SplitSelectionResult(scans, emptyList())
    }

    val requiredByUses = bases.flatMap { it.usesSplits }.toSet()
    val abiSplits = mutableListOf<Pair<SingleApkScan, String>>()
    val densitySplits = mutableListOf<Pair<SingleApkScan, Int>>()
    val langSplits = mutableListOf<Pair<SingleApkScan, String>>()
    val alwaysKeep = mutableListOf<SingleApkScan>()

    splits.forEach { split ->
      val sName = split.splitName.orEmpty()
      val abi = detectSplitAbi(split)
      val dpi = detectSplitDensity(sName)
      val lang = if (abi == null && dpi == null) detectSplitLanguage(sName) else null
      when {
        split.isFeatureSplit || sName in requiredByUses -> alwaysKeep += split
        abi != null -> abiSplits += split to abi
        dpi != null -> densitySplits += split to dpi
        lang != null -> langSplits += split to lang
        else -> alwaysKeep += split
      }
    }

    val chosen = linkedSetOf<SingleApkScan>()
    chosen.addAll(bases)
    chosen.addAll(alwaysKeep)
    val skipped = mutableListOf<String>()

    // 1. ABI selection per configForSplit group
    abiSplits.groupBy { it.first.configForSplit.orEmpty() }.forEach { (_, group) ->
      val availableAbis = group.map { it.second }.toSet()
      val bitnessPreferred =
        if (profile.processIs64Bit) {
          profile.supportedAbis.filter { it == "arm64-v8a" || it == "x86_64" || it == "riscv64" }
        } else {
          profile.supportedAbis.filter { it == "armeabi-v7a" || it == "armeabi" || it == "x86" }
        }
      val winningAbi =
        bitnessPreferred.firstOrNull { it in availableAbis }
          ?: profile.supportedAbis.firstOrNull { it in availableAbis }
      if (winningAbi != null) {
        group.forEach { (scan, abi) ->
          if (abi == winningAbi) chosen += scan else skipped += "${scan.displayName} (ABI $abi)"
        }
      } else {
        // Keep all so validator reports accurate ABI_INCOMPATIBLE diagnostics
        group.forEach { (scan, _) -> chosen += scan }
      }
    }

    // 2. Density selection (closest DPI)
    densitySplits.groupBy { it.first.configForSplit.orEmpty() }.forEach { (_, group) ->
      val winnerDpi =
        group
          .minWithOrNull(
            compareBy<Pair<SingleApkScan, Int>> { abs(it.second - profile.densityDpi) }
              .thenByDescending { it.second }
          )
          ?.second
      group.forEach { (scan, dpi) ->
        if (dpi == winnerDpi) chosen += scan else skipped += "${scan.displayName} (DPI $dpi)"
      }
    }

    // 3. Language selection (with in <-> id normalization)
    val preferredLangs =
      profile.languageTags.map { normalizeLanguageCode(it) }.ifEmpty { listOf("en") }.toSet()
    langSplits.groupBy { it.first.configForSplit.orEmpty() }.forEach { (_, group) ->
      val matching = group.filter { (_, lang) -> normalizeLanguageCode(lang) in preferredLangs }
      val fallbackEn =
        if (matching.isEmpty()) group.filter { (_, lang) -> normalizeLanguageCode(lang) == "en" }
        else emptyList()
      val keepers =
        when {
          matching.isNotEmpty() -> matching.map { it.first }.toSet()
          fallbackEn.isNotEmpty() -> fallbackEn.map { it.first }.toSet()
          else -> setOf(group.first().first)
        }
      group.forEach { (scan, lang) ->
        if (scan in keepers) chosen += scan else skipped += "${scan.displayName} (lang $lang)"
      }
    }

    return SplitSelectionResult(
      selectedScans = chosen.toList(),
      skippedDescriptions = skipped,
    )
  }

  private fun detectSplitAbi(scan: SingleApkScan): String? {
    val realAbis = scan.abis.filter { it != "noarch (pure DEX)" }
    if (realAbis.size == 1) return realAbis.first()
    val suffix = extractConfigSuffix(scan.splitName.orEmpty())
    return ABI_TOKENS[suffix]
  }

  private fun detectSplitDensity(splitName: String): Int? {
    val suffix = extractConfigSuffix(splitName)
    return DENSITY_BUCKETS[suffix]
  }

  private fun detectSplitLanguage(splitName: String): String? {
    val suffix = extractConfigSuffix(splitName)
    if (suffix.isBlank()) return null
    val base = suffix.substringBefore('-').substringBefore('_')
    if (base.length in 2..3 && base.all { it in 'a'..'z' }) {
      return base
    }
    return null
  }

  private fun extractConfigSuffix(splitName: String): String {
    val lower = splitName.lowercase(Locale.US)
    return when {
      lower.startsWith("config.") -> lower.removePrefix("config.")
      lower.startsWith("split_config.") -> lower.removePrefix("split_config.")
      lower.contains(".config.") -> lower.substringAfterLast(".config.")
      else -> ""
    }
  }
}
