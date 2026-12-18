package com.example.registry

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ParsedAxmlManifest(
  val packageName: String?,
  val versionCode: Long?,
  val versionName: String?,
  val applicationClassName: String?,
  val appComponentFactoryClassName: String?,
  val launchActivityClassName: String?,
  val activityLaunchModes: Map<String, Int>,
  val applicationThemeResId: Int = 0,
  val activityThemes: Map<String, Int> = emptyMap(),
  val declaredServices: List<VirtualServiceEntry>,
  val declaredReceivers: List<VirtualReceiverEntry>,
  val declaredProviders: List<VirtualProviderEntry>,
  val minSdkVersion: Int?,
  val targetSdkVersion: Int?,
  val splitName: String?,
  val configForSplit: String?,
  val isFeatureSplit: Boolean,
  val isSplitRequired: Boolean,
  val requiredSplitTypes: List<String>,
  val splitTypes: List<String>,
  val usesSplits: List<String>,
  val requestedPermissions: List<String>,
)

/**
 * Lightweight binary AndroidManifest.xml (AXML) parser for reading package metadata,
 * split declarations (split, configForSplit, isFeatureSplit, uses-split, isSplitRequired),
 * application class, themes, uses-sdk, permissions, launchMode, services, receivers, providers
 * (including <meta-data>), and MAIN/LAUNCHER activity.
 */
object AxmlManifestParser {
  private const val CHUNK_STRING_POOL = 0x0001
  private const val CHUNK_START_ELEMENT = 0x0102
  private const val CHUNK_END_ELEMENT = 0x0103
  private const val TYPE_REFERENCE = 0x01
  private const val TYPE_STRING = 0x03
  private const val TYPE_INT_DEC = 0x10
  private const val TYPE_INT_HEX = 0x11
  private const val TYPE_INT_BOOLEAN = 0x12

  fun parse(axmlBytes: ByteArray): ParsedAxmlManifest {
    val buf = ByteBuffer.wrap(axmlBytes).order(ByteOrder.LITTLE_ENDIAN)
    if (buf.remaining() < 8) {
      return emptyManifest()
    }
    val fileType = buf.short.toInt() and 0xFFFF
    val fileHeaderSize = buf.short.toInt() and 0xFFFF
    buf.int // totalSize
    if (fileType != 0x0003) {
      return emptyManifest()
    }
    buf.position(fileHeaderSize)

    var strings: List<String> = emptyList()
    var packageName: String? = null
    var versionCodeLow: Int? = null
    var versionCodeMajor: Int? = null
    var versionName: String? = null
    var applicationClassName: String? = null
    var appComponentFactoryClassName: String? = null
    var applicationThemeResId = 0
    var splitName: String? = null
    var configForSplit: String? = null
    var isFeatureSplit = false
    var isSplitRequired = false
    var requiredSplitTypes: List<String> = emptyList()
    var splitTypes: List<String> = emptyList()
    val usesSplits = mutableListOf<String>()
    val requestedPermissions = mutableListOf<String>()
    var minSdk: Int? = null
    var targetSdk: Int? = null
    var launchActivity: String? = null

    val activityLaunchModes = linkedMapOf<String, Int>()
    val activityThemes = linkedMapOf<String, Int>()
    val declaredServices = mutableListOf<VirtualServiceEntry>()
    val declaredReceivers = mutableListOf<VirtualReceiverEntry>()
    val declaredProviders = mutableListOf<VirtualProviderEntry>()

    val elementStack = ArrayDeque<String>()
    var currentActivity: String? = null
    var currentReceiverClass: String? = null
    var currentReceiverExported = false
    var currentReceiverActions = mutableListOf<String>()
    var currentProviderClass: String? = null
    var currentProviderAuthorities: List<String> = emptyList()
    var currentProviderExported = false
    var currentProviderGrantUri = false
    var currentProviderMetaXml = linkedMapOf<String, Int>()
    var currentProviderMetaStrings = linkedMapOf<String, String>()
    var inIntentFilter = false
    var hasMainAction = false
    var hasLauncherCategory = false

    while (buf.remaining() >= 8) {
      val chunkStart = buf.position()
      val chunkType = buf.short.toInt() and 0xFFFF
      val headerSize = buf.short.toInt() and 0xFFFF
      val chunkSize = buf.int
      if (chunkSize < 8 || chunkStart + chunkSize > buf.limit()) break

      when (chunkType) {
        CHUNK_STRING_POOL -> {
          strings = parseStringPool(buf, chunkStart)
        }
        CHUNK_START_ELEMENT -> {
          if (chunkStart + 36 <= buf.limit()) {
            buf.position(chunkStart + 16)
            buf.int // nsIdx
            val nameIdx = buf.int
            val attrStart = buf.short.toInt() and 0xFFFF
            val attrSize = buf.short.toInt() and 0xFFFF
            val attrCount = buf.short.toInt() and 0xFFFF
            val tagName = strings.getOrNull(nameIdx).orEmpty()
            elementStack.addLast(tagName)

            val attrs = mutableMapOf<String, String>()
            val attrInts = mutableMapOf<String, Int>()
            val attrRefs = mutableMapOf<String, Int>()
            val attrBools = mutableMapOf<String, Boolean>()
            val attrsBase = chunkStart + 16 + attrStart
            for (i in 0 until attrCount) {
              val off = attrsBase + i * attrSize
              if (off + 20 > chunkStart + chunkSize) break
              buf.position(off)
              buf.int // attrNs
              val attrNameIdx = buf.int
              val rawValueIdx = buf.int
              buf.short // typedValueSize
              buf.get() // res0
              val dataType = buf.get().toInt() and 0xFF
              val data = buf.int

              val attrName = strings.getOrNull(attrNameIdx) ?: continue
              if (rawValueIdx >= 0) {
                strings.getOrNull(rawValueIdx)?.let { attrs[attrName] = it }
              }
              when (dataType) {
                TYPE_REFERENCE -> {
                  if (data != 0) attrRefs[attrName] = data
                }
                TYPE_STRING -> {
                  if (rawValueIdx < 0 && data >= 0) {
                    strings.getOrNull(data)?.let { attrs[attrName] = it }
                  }
                }
                TYPE_INT_BOOLEAN -> {
                  val b = data != 0
                  attrs.putIfAbsent(attrName, b.toString())
                  attrBools[attrName] = b
                }
                TYPE_INT_DEC, TYPE_INT_HEX -> {
                  attrs.putIfAbsent(attrName, data.toString())
                  attrInts[attrName] = data
                }
              }
            }

            when (tagName) {
              "manifest" -> {
                packageName = attrs["package"] ?: packageName
                splitName = attrs["split"]?.takeIf { it.isNotBlank() } ?: splitName
                configForSplit = attrs["configForSplit"]?.takeIf { it.isNotBlank() } ?: configForSplit
                if (attrBools["isFeatureSplit"] == true) {
                  isFeatureSplit = true
                }
                versionCodeLow = attrInts["versionCode"] ?: attrs["versionCode"]?.toIntOrNull() ?: versionCodeLow
                versionCodeMajor = attrInts["versionCodeMajor"] ?: attrs["versionCodeMajor"]?.toIntOrNull() ?: versionCodeMajor
                versionName = attrs["versionName"] ?: versionName
                if (attrBools["isSplitRequired"] == true) {
                  isSplitRequired = true
                }
                requiredSplitTypes =
                  attrs["requiredSplitTypes"]
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: requiredSplitTypes
                splitTypes =
                  attrs["splitTypes"]
                    ?.split(',')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: splitTypes
              }
              "uses-sdk" -> {
                minSdk = attrInts["minSdkVersion"] ?: attrs["minSdkVersion"]?.toIntOrNull() ?: minSdk
                targetSdk = attrInts["targetSdkVersion"] ?: attrs["targetSdkVersion"]?.toIntOrNull() ?: targetSdk
              }
              "uses-split" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { usesSplits.add(it) }
              }
              "uses-permission" -> {
                attrs["name"]?.takeIf { it.isNotBlank() }?.let { requestedPermissions.add(it) }
              }
              "application" -> {
                applicationClassName = resolveClassName(packageName, attrs["name"])
                appComponentFactoryClassName =
                  resolveClassName(packageName, attrs["appComponentFactory"])
                attrRefs["theme"]?.let { applicationThemeResId = it }
                if (attrBools["isSplitRequired"] == true) {
                  isSplitRequired = true
                }
              }
              "activity", "activity-alias" -> {
                val actName = resolveClassName(packageName, attrs["name"])
                currentActivity = actName
                if (actName != null) {
                  val mode = attrInts["launchMode"] ?: 0
                  activityLaunchModes[actName] = mode
                  attrRefs["theme"]?.let { activityThemes[actName] = it }
                }
              }
              "service" -> {
                val svcName = resolveClassName(packageName, attrs["name"])
                if (svcName != null) {
                  declaredServices +=
                    VirtualServiceEntry(
                      className = svcName,
                      exported = attrBools["exported"] ?: false,
                      foregroundServiceType = attrs["foregroundServiceType"],
                    )
                }
              }
              "receiver" -> {
                currentReceiverClass = resolveClassName(packageName, attrs["name"])
                currentReceiverExported = attrBools["exported"] ?: false
                currentReceiverActions = mutableListOf()
              }
              "provider" -> {
                currentProviderClass = resolveClassName(packageName, attrs["name"])
                currentProviderAuthorities =
                  attrs["authorities"]
                    ?.split(';')
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
                currentProviderExported = attrBools["exported"] ?: false
                currentProviderGrantUri = attrBools["grantUriPermissions"] ?: false
                currentProviderMetaXml = linkedMapOf()
                currentProviderMetaStrings = linkedMapOf()
              }
              "meta-data" -> {
                if (currentProviderClass != null) {
                  val metaName = attrs["name"]
                  if (!metaName.isNullOrBlank()) {
                    attrRefs["resource"]?.let { resId ->
                      currentProviderMetaXml[metaName] = resId
                    }
                    attrs["value"]?.let { strVal ->
                      currentProviderMetaStrings[metaName] = strVal
                    }
                  }
                }
              }
              "intent-filter" -> {
                if (currentActivity != null || currentReceiverClass != null) {
                  inIntentFilter = true
                  hasMainAction = false
                  hasLauncherCategory = false
                }
              }
              "action" -> {
                val actionName = attrs["name"]
                if (inIntentFilter && actionName != null) {
                  if (currentActivity != null && actionName == "android.intent.action.MAIN") {
                    hasMainAction = true
                  }
                  if (currentReceiverClass != null) {
                    currentReceiverActions += actionName
                  }
                }
              }
              "category" -> {
                if (inIntentFilter && attrs["name"] == "android.intent.category.LAUNCHER") {
                  hasLauncherCategory = true
                }
              }
            }
          }
        }
        CHUNK_END_ELEMENT -> {
          if (chunkStart + 24 <= buf.limit()) {
            buf.position(chunkStart + 16)
            buf.int // nsIdx
            val nameIdx = buf.int
            val tagName = strings.getOrNull(nameIdx).orEmpty()
            if (tagName == "intent-filter") {
              if (inIntentFilter && hasMainAction && hasLauncherCategory && launchActivity == null) {
                launchActivity = currentActivity
              }
              inIntentFilter = false
            } else if (tagName == "activity" || tagName == "activity-alias") {
              currentActivity = null
            } else if (tagName == "receiver") {
              currentReceiverClass?.let { cls ->
                declaredReceivers +=
                  VirtualReceiverEntry(
                    className = cls,
                    exported = currentReceiverExported,
                    actions = currentReceiverActions.distinct(),
                  )
              }
              currentReceiverClass = null
              currentReceiverActions = mutableListOf()
            } else if (tagName == "provider") {
              currentProviderClass?.let { cls ->
                declaredProviders +=
                  VirtualProviderEntry(
                    className = cls,
                    authorities = currentProviderAuthorities,
                    exported = currentProviderExported,
                    grantUriPermissions = currentProviderGrantUri,
                    metaDataXmlResources = currentProviderMetaXml.toMap(),
                    metaDataStrings = currentProviderMetaStrings.toMap(),
                  )
              }
              currentProviderClass = null
              currentProviderAuthorities = emptyList()
              currentProviderMetaXml = linkedMapOf()
              currentProviderMetaStrings = linkedMapOf()
            }
            if (elementStack.isNotEmpty()) elementStack.removeLast()
          }
        }
      }
      buf.position(chunkStart + chunkSize)
      if (headerSize < 8) break
    }

    // Flush unclosed provider if malformed AXML truncated early
    currentProviderClass?.let { cls ->
      declaredProviders +=
        VirtualProviderEntry(
          className = cls,
          authorities = currentProviderAuthorities,
          exported = currentProviderExported,
          grantUriPermissions = currentProviderGrantUri,
          metaDataXmlResources = currentProviderMetaXml.toMap(),
          metaDataStrings = currentProviderMetaStrings.toMap(),
        )
    }

    val combinedVersionCode =
      when {
        versionCodeLow != null && versionCodeMajor != null ->
          (versionCodeMajor.toLong() shl 32) or (versionCodeLow.toLong() and 0xFFFFFFFFL)
        versionCodeLow != null -> versionCodeLow.toLong() and 0xFFFFFFFFL
        else -> null
      }

    return ParsedAxmlManifest(
      packageName = packageName,
      versionCode = combinedVersionCode,
      versionName = versionName,
      applicationClassName = applicationClassName,
      appComponentFactoryClassName = appComponentFactoryClassName,
      launchActivityClassName = launchActivity,
      activityLaunchModes = activityLaunchModes,
      applicationThemeResId = applicationThemeResId,
      activityThemes = activityThemes,
      declaredServices = declaredServices.distinctBy { it.className },
      declaredReceivers = declaredReceivers.distinctBy { it.className },
      declaredProviders = declaredProviders.distinctBy { it.className },
      minSdkVersion = minSdk,
      targetSdkVersion = targetSdk,
      splitName = splitName,
      configForSplit = configForSplit,
      isFeatureSplit = isFeatureSplit,
      isSplitRequired = isSplitRequired,
      requiredSplitTypes = requiredSplitTypes,
      splitTypes = splitTypes,
      usesSplits = usesSplits.distinct(),
      requestedPermissions = requestedPermissions.distinct(),
    )
  }

  private fun emptyManifest() =
    ParsedAxmlManifest(
      packageName = null,
      versionCode = null,
      versionName = null,
      applicationClassName = null,
      appComponentFactoryClassName = null,
      launchActivityClassName = null,
      activityLaunchModes = emptyMap(),
      applicationThemeResId = 0,
      activityThemes = emptyMap(),
      declaredServices = emptyList(),
      declaredReceivers = emptyList(),
      declaredProviders = emptyList(),
      minSdkVersion = null,
      targetSdkVersion = null,
      splitName = null,
      configForSplit = null,
      isFeatureSplit = false,
      isSplitRequired = false,
      requiredSplitTypes = emptyList(),
      splitTypes = emptyList(),
      usesSplits = emptyList(),
      requestedPermissions = emptyList(),
    )

  private fun parseStringPool(buf: ByteBuffer, chunkStart: Int): List<String> {
    buf.position(chunkStart + 8)
    val stringCount = buf.int
    buf.int // styleCount
    val flags = buf.int
    val stringsStart = buf.int
    buf.int // stylesStart
    val isUtf8 = (flags and (1 shl 8)) != 0

    val offsets = IntArray(stringCount) { buf.int }
    val poolBase = chunkStart + stringsStart
    val result = ArrayList<String>(stringCount)

    for (offset in offsets) {
      val pos = poolBase + offset
      if (pos < 0 || pos >= buf.limit()) {
        result.add("")
        continue
      }
      buf.position(pos)
      if (isUtf8) {
        readUtf8Len(buf)
        val byteLen = readUtf8Len(buf)
        if (byteLen <= 0 || buf.remaining() < byteLen) {
          result.add("")
        } else {
          val bytes = ByteArray(byteLen)
          buf.get(bytes)
          result.add(String(bytes, Charsets.UTF_8))
        }
      } else {
        var charLen = buf.short.toInt() and 0xFFFF
        if ((charLen and 0x8000) != 0) {
          val low = buf.short.toInt() and 0xFFFF
          charLen = ((charLen and 0x7FFF) shl 16) or low
        }
        val byteLen = charLen * 2
        if (byteLen <= 0 || buf.remaining() < byteLen) {
          result.add("")
        } else {
          val bytes = ByteArray(byteLen)
          buf.get(bytes)
          result.add(String(bytes, Charsets.UTF_16LE))
        }
      }
    }
    return result
  }

  private fun readUtf8Len(buf: ByteBuffer): Int {
    val first = buf.get().toInt() and 0xFF
    return if ((first and 0x80) != 0) {
      val second = buf.get().toInt() and 0xFF
      ((first and 0x7F) shl 8) or second
    } else {
      first
    }
  }

  fun resolveClassName(packageName: String?, rawName: String?): String? {
    if (rawName.isNullOrBlank()) return null
    val pkg = packageName.orEmpty()
    return when {
      rawName.startsWith(".") && pkg.isNotBlank() -> pkg + rawName
      !rawName.contains(".") && pkg.isNotBlank() -> "$pkg.$rawName"
      else -> rawName
    }
  }
}
