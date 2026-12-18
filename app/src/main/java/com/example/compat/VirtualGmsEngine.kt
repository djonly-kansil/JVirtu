package com.example.compat

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.Signature
import android.content.res.AssetManager
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.ApkSignatureVerifier
import com.example.registry.Base64Compat
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.CompatibilityStatus
import com.example.runtime.GuestClassLoaderFactory
import com.example.runtime.GuestResourceLoader
import com.example.storage.VirtualStorageManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import dalvik.system.DexClassLoader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class GmsPackageInspection(
  val packageName: String,
  val presentInOsOrVirtual: Boolean,
  val sourceMode: String, // OS_READABLE_APK | VIRTUAL_IMPORTED_APK | OS_BRIDGE_ONLY | MISSING
  val versionName: String?,
  val versionCode: Long?,
  val baseApkPath: String?,
  val splitApkPaths: List<String>,
  val isApkReadable: Boolean,
  val signerSha256: String?,
)

data class GmsSubsystemConfig(
  val enabled: Boolean = true,
  val perSlotDataIsolation: Boolean = true,
  val bridgePackageContext: Boolean = true,
  val autoSyncSlots: Boolean = true,
  val lastProvisionedAtMillis: Long = 0L,
)

data class GmsEnvironmentStatus(
  val enabled: Boolean,
  val perSlotDataIsolation: Boolean,
  val gms: GmsPackageInspection,
  val gsf: GmsPackageInspection,
  val vending: GmsPackageInspection,
  val provisionedSlots: List<Int>,
  val systemMetadataReady: Boolean,
  val overallStatus: CompatibilityStatus,
  val summary: String,
)

/**
 * DualSpace-style Virtual GMS (`com.google.android.gms`) & GSF (`com.google.android.gsf`) Engine.
 *
 * Implements the non-root Android 13 container architecture seen in DualSpace:
 * 1. `virtual/data/app/<pkg>/` (`package.ini`, `signature.ini`, `lib/`) for GMS, GSF, and cloned Guests
 * 2. `virtual/data/system/` (`packages.ini`, `uid-list.ini`, `configs.ini`, `device-config.ini`,
 *    `users/userlist.xml`, `users/<slot>.xml`, `sync/accounts.xml`)
 * 3. Per-slot CE storage `virtual/data/user/<slot>/<com.google.android.gms|gsf>` &
 *    per-slot DE storage `virtual/data/user_de/<slot>/<com.google.android.gms|gsf>`
 * 4. Isolated `VirtualGmsPackageContext` returned on Guest `createPackageContext("com.google.android.gms" | "com.google.android.gsf", flags)`
 *    so Dynamite/Chimera/Gservices/Play Services client SDKs isolate per-clone state inside JVirtu's slot
 *    without spoofing hardware Play Integrity or OS calling UID.
 */
class VirtualGmsEngine(
  private val hostContext: Context,
  private val storageManager: VirtualStorageManager,
  private val registryRepository: VirtualRegistryRepository,
) {
  companion object {
    const val PKG_GMS = "com.google.android.gms"
    const val PKG_GSF = "com.google.android.gsf"
    const val PKG_VENDING = "com.android.vending"
    const val AUTHORITY_GSERVICES = "com.google.android.gsf.gservices"
    val VIRTUAL_SYSTEM_PACKAGES = setOf(PKG_GMS, PKG_GSF)
  }

  private val lock = Any()
  private val configFile = File(storageManager.registryDir(), "gms_config.json")
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val configAdapter = moshi.adapter(GmsSubsystemConfig::class.java).indent("  ")
  private val gmsClassLoaderCache = ConcurrentHashMap<String, ClassLoader>()

  @Volatile
  var config: GmsSubsystemConfig = loadConfig()
    private set

  fun isEnabled(): Boolean = config.enabled

  fun isManagedSystemPackage(packageName: String?): Boolean =
    packageName != null && packageName in VIRTUAL_SYSTEM_PACKAGES

  fun setEnabled(enabled: Boolean): GmsEnvironmentStatus {
    synchronized(lock) {
      config = config.copy(enabled = enabled)
      saveConfigLocked(config)
    }
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      component = "VirtualGmsEngine",
      event = if (enabled) "VIRTUAL_GMS_ENABLED" else "VIRTUAL_GMS_DISABLED",
      detail = "perSlotDataIsolation=${config.perSlotDataIsolation}",
    )
    if (enabled) {
      provisionAllSlotsAndSystem()
    }
    return status()
  }

  fun setPerSlotDataIsolation(enabled: Boolean): GmsEnvironmentStatus {
    synchronized(lock) {
      config = config.copy(perSlotDataIsolation = enabled)
      saveConfigLocked(config)
    }
    return status()
  }

  /**
   * Synchronizes DualSpace-style `virtual/data/app`, `virtual/data/system`, `virtual/framework`,
   * `virtual/opt`, and per-slot `user/<slot>` + `user_de/<slot>` GMS/GSF sandboxes.
   */
  fun provisionAllSlotsAndSystem(): GmsEnvironmentStatus {
    val packages = registryRepository.packages.value
    val instances = registryRepository.instances.value
    val gmsInfo = inspectPackage(PKG_GMS)
    val gsfInfo = inspectPackage(PKG_GSF)

    synchronized(lock) {
      storageManager.virtualFrameworkDir().mkdirs()
      storageManager.virtualOptDir().mkdirs()
      storageManager.virtualDataSystemDir().mkdirs()
      storageManager.virtualDataUsersDir().mkdirs()
      storageManager.virtualDataSyncDir().mkdirs()

      // 1. Write data/app/<pkg>/{package.ini, signature.ini, lib/} for GMS, GSF, and imported Guests
      writeAppMetadata(gmsInfo)
      writeAppMetadata(gsfInfo)
      packages.forEach { writeGuestAppMetadata(it) }

      // 2. Determine all active clone slots (always ensure slot 0 exists when enabled)
      val activeSlots =
        (instances.map { it.slotIndex } + listOf(0) + storageManager.listProvisionedUserSlots())
          .distinct()
          .sorted()

      activeSlots.forEach { slot ->
        provisionSlot(slot, packages.map { it.packageName })
      }

      // 3. Write virtual/data/system/*.ini & users/*.xml
      writeSystemMetadata(gmsInfo, gsfInfo, packages, activeSlots)

      config = config.copy(lastProvisionedAtMillis = System.currentTimeMillis())
      saveConfigLocked(config)
    }

    val currentStatus = status()
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      component = "VirtualGmsEngine",
      event = "VIRTUAL_GMS_PROVISIONED",
      detail =
        "gms=${gmsInfo.sourceMode}(v${gmsInfo.versionCode ?: 0}) " +
          "gsf=${gsfInfo.sourceMode}(v${gsfInfo.versionCode ?: 0}) " +
          "slots=${currentStatus.provisionedSlots}",
    )
    return currentStatus
  }

  fun provisionSlot(slotIndex: Int, extraGuestPackages: List<String> = emptyList()) {
    if (!config.enabled) return
    val slotGmsCe = storageManager.virtualUserSlotDir(slotIndex, PKG_GMS)
    val slotGmsDe = storageManager.virtualUserDeSlotDir(slotIndex, PKG_GMS)
    val slotGsfCe = storageManager.virtualUserSlotDir(slotIndex, PKG_GSF)
    val slotGsfDe = storageManager.virtualUserDeSlotDir(slotIndex, PKG_GSF)

    listOf(
      "app_chimera",
      "app_dg_cache",
      "app_phenotype_flags",
      "databases",
      "files",
      "files/blockstore",
      "files/phenotype",
      "files/clearcut",
      "shared_prefs",
      "cache",
      "code_cache",
      "no_backup",
    ).forEach { sub ->
      storageManager.resolveChildSafe(slotGmsCe, sub).mkdirs()
    }
    listOf("app_chimera/m", "databases", "files", "shared_prefs", "cache", "code_cache").forEach { sub ->
      storageManager.resolveChildSafe(slotGmsDe, sub).mkdirs()
    }

    listOf("databases", "files", "shared_prefs", "cache", "code_cache", "no_backup").forEach { sub ->
      storageManager.resolveChildSafe(slotGsfCe, sub).mkdirs()
    }
    listOf("files", "shared_prefs", "databases", "cache").forEach { sub ->
      storageManager.resolveChildSafe(slotGsfDe, sub).mkdirs()
    }

    // Seed logical per-slot container identifiers (no hardware spoofing)
    val gmsAppIdFile = File(slotGmsCe, "shared_prefs/com.google.android.gms.appid.xml")
    if (!gmsAppIdFile.exists()) {
      val logicalContainerId = "jvirtu_slot_${slotIndex}_${UUID.randomUUID().toString().take(8)}"
      storageManager.writeAtomicText(
        gmsAppIdFile,
        """
        <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
        <map>
            <string name="jvirtu_slot_container_id">$logicalContainerId</string>
            <int name="jvirtu_slot_index" value="$slotIndex" />
        </map>
        """.trimIndent(),
      )
    }

    val gservicesDeCache = File(slotGsfDe, "shared_prefs/gservices-direboot-cache.xml")
    if (!gservicesDeCache.exists()) {
      storageManager.writeAtomicText(
        gservicesDeCache,
        """
        <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
        <map>
            <int name="virtual_slot" value="$slotIndex" />
            <boolean name="gservices_slot_isolated" value="true" />
        </map>
        """.trimIndent(),
      )
    }

    extraGuestPackages.forEach { guestPkg ->
      if (guestPkg.isNotBlank()) {
        storageManager.virtualUserSlotDir(slotIndex, guestPkg)
        storageManager.virtualUserDeSlotDir(slotIndex, guestPkg)
      }
    }
  }

  fun syncFromRegistry() {
    if (config.enabled && config.autoSyncSlots) {
      provisionAllSlotsAndSystem()
    }
  }

  fun inspectPackage(packageName: String): GmsPackageInspection {
    // 1. Check if imported explicitly into JVirtu registry via SAF
    val virtualPkg = registryRepository.findPackageByPackageName(packageName)
    if (virtualPkg != null) {
      val readable = File(virtualPkg.baseApkPath).let { it.exists() && it.canRead() }
      return GmsPackageInspection(
        packageName = packageName,
        presentInOsOrVirtual = true,
        sourceMode = "VIRTUAL_IMPORTED_APK",
        versionName = virtualPkg.versionName,
        versionCode = virtualPkg.versionCode,
        baseApkPath = virtualPkg.baseApkPath,
        splitApkPaths = virtualPkg.splitApkPaths,
        isApkReadable = readable,
        signerSha256 = virtualPkg.signerDigests.firstOrNull(),
      )
    }

    // 2. Inspect via PackageManager (<queries>)
    val pm = hostContext.packageManager
    val flags =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
      } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
      }

    val info =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
          @Suppress("DEPRECATION")
          pm.getPackageInfo(packageName, flags)
        }
      }.getOrNull()
        ?: runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
          } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0)
          }
        }.getOrNull()

    if (info == null) {
      return GmsPackageInspection(
        packageName = packageName,
        presentInOsOrVirtual = false,
        sourceMode = "MISSING",
        versionName = null,
        versionCode = null,
        baseApkPath = null,
        splitApkPaths = emptyList(),
        isApkReadable = false,
        signerSha256 = null,
      )
    }

    val appInfo = info.applicationInfo
    val basePath = appInfo?.publicSourceDir ?: appInfo?.sourceDir
    val splitPaths =
      appInfo?.splitPublicSourceDirs?.toList() ?: appInfo?.splitSourceDirs?.toList() ?: emptyList()
    val baseReadable = !basePath.isNullOrBlank() && File(basePath).let { it.exists() && it.canRead() }
    val vCode =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
      else @Suppress("DEPRECATION") info.versionCode.toLong()

    val signerHex = extractSignerSha256(info, basePath, baseReadable)
    return GmsPackageInspection(
      packageName = packageName,
      presentInOsOrVirtual = true,
      sourceMode = if (baseReadable) "OS_READABLE_APK" else "OS_BRIDGE_ONLY",
      versionName = info.versionName,
      versionCode = vCode,
      baseApkPath = basePath,
      splitApkPaths = splitPaths,
      isApkReadable = baseReadable,
      signerSha256 = signerHex,
    )
  }

  fun status(): GmsEnvironmentStatus {
    val gms = inspectPackage(PKG_GMS)
    val gsf = inspectPackage(PKG_GSF)
    val vending = inspectPackage(PKG_VENDING)
    val slots = storageManager.listProvisionedUserSlots()
    val sysReady = File(storageManager.virtualDataSystemDir(), "packages.ini").exists()

    val compatStatus =
      when {
        !config.enabled -> CompatibilityStatus.HOST_MEDIATED
        gms.presentInOsOrVirtual && gsf.presentInOsOrVirtual && gms.isApkReadable ->
          CompatibilityStatus.PARTIAL
        gms.presentInOsOrVirtual -> CompatibilityStatus.HOST_MEDIATED
        else -> CompatibilityStatus.UNSUPPORTED
      }

    val summary =
      when {
        !config.enabled ->
          "Virtual GMS/GSF isolation disabled; Guest falls back directly to Host OS GMS context."
        !gms.presentInOsOrVirtual ->
          "com.google.android.gms not visible on device. Import GMS/GSF APK via SAF to mount virtually."
        gms.isApkReadable && gsf.presentInOsOrVirtual ->
          "Virtual GMS (${gms.sourceMode} v${gms.versionName}) + GSF (${gsf.sourceMode}) active across ${slots.size} slot(s). Caller UID/Play Integrity remain Host OS identity."
        else ->
          "OS-bridged GMS (v${gms.versionName}) active with per-slot CE/DE data dirs (${slots.size} slots)."
      }

    return GmsEnvironmentStatus(
      enabled = config.enabled,
      perSlotDataIsolation = config.perSlotDataIsolation,
      gms = gms,
      gsf = gsf,
      vending = vending,
      provisionedSlots = slots,
      systemMetadataReady = sysReady,
      overallStatus = compatStatus,
      summary = summary,
    )
  }

  fun getVirtualApplicationInfo(
    packageName: String,
    slotIndex: Int,
    flags: Long = 0L,
  ): ApplicationInfo? {
    if (!config.enabled || !isManagedSystemPackage(packageName)) return null
    val inspection = inspectPackage(packageName)
    val baseAppInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          hostContext.packageManager.getApplicationInfo(
            packageName,
            PackageManager.ApplicationInfoFlags.of(flags),
          )
        } else {
          @Suppress("DEPRECATION")
          hostContext.packageManager.getApplicationInfo(packageName, flags.toInt())
        }
      }.getOrNull()
        ?: registryRepository.findPackageByPackageName(packageName)?.let { vPkg ->
          GuestResourceLoader.load(
            hostContext = hostContext,
            pkg = vPkg,
            instanceDataDir = storageManager.virtualUserSlotDir(slotIndex, packageName).absolutePath,
            sessionId = "gms_$slotIndex",
          ).applicationInfo
        }
        ?: ApplicationInfo().apply { this.packageName = packageName }

    val ceDir = storageManager.virtualUserSlotDir(slotIndex, packageName)
    val deDir = storageManager.virtualUserDeSlotDir(slotIndex, packageName)
    return ApplicationInfo(baseAppInfo).apply {
      this.packageName = packageName
      if (config.perSlotDataIsolation) {
        dataDir = ceDir.absolutePath
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
          deviceProtectedDataDir = deDir.absolutePath
        }
      }
      if (!inspection.baseApkPath.isNullOrBlank()) {
        sourceDir = inspection.baseApkPath
        publicSourceDir = inspection.baseApkPath
      }
      if (inspection.splitApkPaths.isNotEmpty()) {
        splitSourceDirs = inspection.splitApkPaths.toTypedArray()
        splitPublicSourceDirs = inspection.splitApkPaths.toTypedArray()
      }
    }
  }

  @Suppress("DEPRECATION")
  fun getVirtualPackageInfo(
    packageName: String,
    slotIndex: Int,
    flags: Long = 0L,
  ): PackageInfo? {
    if (!config.enabled || !isManagedSystemPackage(packageName)) return null
    val vPkg = registryRepository.findPackageByPackageName(packageName)
    val osInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          hostContext.packageManager.getPackageInfo(
            packageName,
            PackageManager.PackageInfoFlags.of(flags),
          )
        } else {
          hostContext.packageManager.getPackageInfo(packageName, flags.toInt())
        }
      }.getOrNull()

    val info =
      osInfo
        ?: vPkg?.let {
          PackageInfo().apply {
            this.packageName = it.packageName
            this.versionName = it.versionName
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
              this.longVersionCode = it.versionCode
            }
            this.versionCode = it.versionCode.toInt()
          }
        }
        ?: return null

    getVirtualApplicationInfo(packageName, slotIndex, flags)?.let { info.applicationInfo = it }

    // Ensure authentic verified certificate bytes are populated if requested and missing
    val wantsSigs =
      (flags and PackageManager.GET_SIGNATURES.toLong()) != 0L ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
          (flags and PackageManager.GET_SIGNING_CERTIFICATES.toLong()) != 0L)
    if (wantsSigs && vPkg != null && (info.signatures == null || info.signatures?.isEmpty() == true)) {
      val authentic = SigningInfoBuilderCompat.buildSignatures(vPkg)
      if (authentic.isNotEmpty()) info.signatures = authentic
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.signingInfo = SigningInfoBuilderCompat.buildSigningInfo(hostContext, vPkg)
      }
    } else if (wantsSigs && info.signatures == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      info.signingInfo?.apkContentsSigners?.let { signers ->
        info.signatures = signers.map { Signature(it.toByteArray()) }.toTypedArray()
      }
    }

    return info
  }

  fun getVirtualResources(packageName: String): Resources? {
    if (!isManagedSystemPackage(packageName)) return null
    val vPkg = registryRepository.findPackageByPackageName(packageName)
    if (vPkg != null) {
      return GuestResourceLoader.load(
        hostContext = hostContext,
        pkg = vPkg,
        instanceDataDir = storageManager.virtualUserSlotDir(0, packageName).absolutePath,
        sessionId = "gms_res",
      ).resources
    }
    return runCatching { hostContext.packageManager.getResourcesForApplication(packageName) }.getOrNull()
  }

  fun resolveProvider(authority: String, slotIndex: Int): ProviderInfo? {
    if (!config.enabled) return null
    if (authority == AUTHORITY_GSERVICES || authority.startsWith("$PKG_GSF.") || authority.startsWith("$PKG_GMS.")) {
      val osProv =
        runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hostContext.packageManager.resolveContentProvider(
              authority,
              PackageManager.ComponentInfoFlags.of(0L),
            )
          } else {
            @Suppress("DEPRECATION")
            hostContext.packageManager.resolveContentProvider(authority, 0)
          }
        }.getOrNull()
      if (osProv != null) return osProv

      val targetPkg = if (authority.startsWith(PKG_GSF)) PKG_GSF else PKG_GMS
      val inspection = inspectPackage(targetPkg)
      if (inspection.presentInOsOrVirtual) {
        return ProviderInfo().apply {
          this.packageName = targetPkg
          this.authority = authority
          this.name =
            if (authority == AUTHORITY_GSERVICES) "com.google.android.gsf.gservices.GservicesProvider"
            else "$targetPkg.VirtualBridgedProvider"
          this.exported = true
          this.applicationInfo = getVirtualApplicationInfo(targetPkg, slotIndex)
        }
      }
    }
    return null
  }

  /**
   * Returns a slot-isolated Context representing `com.google.android.gms` or `com.google.android.gsf`
   * when Guest libraries call `createPackageContext("com.google.android.gms", flags)` (e.g. Dynamite,
   * Phenotype, Play Services Base, Firebase Install/Auth).
   */
  fun createVirtualPackageContext(
    baseGuestContext: Context,
    targetPackageName: String,
    flags: Int,
    slotIndex: Int,
    deviceProtected: Boolean = false,
  ): Context? {
    if (!config.enabled || !config.bridgePackageContext || !isManagedSystemPackage(targetPackageName)) {
      return null
    }
    val inspection = inspectPackage(targetPackageName)
    if (!inspection.presentInOsOrVirtual) return null

    provisionSlot(slotIndex)
    val osPkgContext =
      runCatching {
        // Attempt OS context first (clearing CONTEXT_INCLUDE_CODE if it causes SecurityException on Android 13)
        baseGuestContext.createPackageContext(targetPackageName, flags)
      }.getOrElse {
        val safeFlags = flags and Context.CONTEXT_INCLUDE_CODE.inv()
        runCatching { baseGuestContext.createPackageContext(targetPackageName, safeFlags) }
          .getOrDefault(hostContext)
      }

    val virtualRes = getVirtualResources(targetPackageName) ?: osPkgContext.resources
    val appInfo = getVirtualApplicationInfo(targetPackageName, slotIndex) ?: osPkgContext.applicationInfo
    val virtualClassLoader =
      resolveGmsClassLoader(
        inspection = inspection,
        fallbackClassLoader = osPkgContext.classLoader ?: GuestClassLoaderFactory.resolveBootParent(hostContext),
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      component = "VirtualGmsEngine",
      event = "GMS_PACKAGE_CONTEXT_CREATED",
      detail = "pkg=$targetPackageName slot=$slotIndex de=$deviceProtected source=${inspection.sourceMode}",
    )

    return VirtualGmsPackageContext(
      base = osPkgContext,
      targetPackageName = targetPackageName,
      slotIndex = slotIndex,
      storageManager = storageManager,
      virtualAppInfo = appInfo,
      virtualResources = virtualRes,
      virtualClassLoader = virtualClassLoader,
      deviceProtected = deviceProtected,
    )
  }

  private fun resolveGmsClassLoader(
    inspection: GmsPackageInspection,
    fallbackClassLoader: ClassLoader,
  ): ClassLoader {
    val basePath = inspection.baseApkPath
    if (!inspection.isApkReadable || basePath.isNullOrBlank()) {
      return fallbackClassLoader
    }
    return gmsClassLoaderCache.getOrPut("${inspection.packageName}:$basePath") {
      val optDir =
        File(storageManager.virtualOptDir(), storageManager.sanitizeSegment(inspection.packageName)).apply {
          mkdirs()
        }
      val dexPaths =
        (listOf(basePath) + inspection.splitApkPaths)
          .filter { File(it).let { f -> f.exists() && f.canRead() } }
          .distinct()
          .joinToString(File.pathSeparator)
      runCatching {
        DexClassLoader(
          dexPaths,
          optDir.absolutePath,
          null,
          GuestClassLoaderFactory.resolveBootParent(hostContext),
        )
      }.getOrDefault(fallbackClassLoader)
    }
  }

  @Suppress("DEPRECATION")
  private fun extractSignerSha256(
    info: PackageInfo,
    basePath: String?,
    baseReadable: Boolean,
  ): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      val bytes = info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
      if (bytes != null) return ApkSignatureVerifier.sha256Hex(bytes)
    }
    val legacy = info.signatures?.firstOrNull()?.toByteArray()
    if (legacy != null) return ApkSignatureVerifier.sha256Hex(legacy)
    if (baseReadable && !basePath.isNullOrBlank()) {
      return runCatching { ApkSignatureVerifier.verify(File(basePath)).signerSha256s.firstOrNull() }.getOrNull()
    }
    return null
  }

  private fun writeAppMetadata(inspection: GmsPackageInspection) {
    val dir = storageManager.virtualDataAppDir(inspection.packageName)
    File(dir, "lib").mkdirs()
    storageManager.writeAtomicText(
      File(dir, "package.ini"),
      buildString {
        appendLine("packageName=${inspection.packageName}")
        appendLine("sourceMode=${inspection.sourceMode}")
        appendLine("versionName=${inspection.versionName ?: "unknown"}")
        appendLine("versionCode=${inspection.versionCode ?: 0L}")
        appendLine("baseApkPath=${inspection.baseApkPath ?: ""}")
        appendLine("splitCount=${inspection.splitApkPaths.size}")
        appendLine("apkReadable=${inspection.isApkReadable}")
        appendLine("systemApp=true")
      },
    )
    storageManager.writeAtomicText(
      File(dir, "signature.ini"),
      buildString {
        appendLine("packageName=${inspection.packageName}")
        appendLine("signerSha256=${inspection.signerSha256 ?: "UNAVAILABLE"}")
        appendLine("spoofed=false")
      },
    )
  }

  private fun writeGuestAppMetadata(pkg: VirtualPackageRecord) {
    val dir = storageManager.virtualDataAppDir(pkg.packageName)
    File(dir, "lib").mkdirs()
    storageManager.writeAtomicText(
      File(dir, "package.ini"),
      buildString {
        appendLine("packageName=${pkg.packageName}")
        appendLine("virtualPackageId=${pkg.virtualPackageId}")
        appendLine("versionName=${pkg.versionName}")
        appendLine("versionCode=${pkg.versionCode}")
        appendLine("baseApkPath=${pkg.baseApkPath}")
        appendLine("splitCount=${pkg.splitApkPaths.size}")
        appendLine("systemApp=false")
      },
    )
    storageManager.writeAtomicText(
      File(dir, "signature.ini"),
      buildString {
        appendLine("packageName=${pkg.packageName}")
        appendLine("schemes=${pkg.signatureSchemes.joinToString(",")}")
        appendLine("signerSha256=${pkg.signerDigests.firstOrNull() ?: "UNSIGNED"}")
        appendLine("mixedSigners=${pkg.mixedSigners}")
        appendLine("spoofed=false")
      },
    )
  }

  private fun writeSystemMetadata(
    gms: GmsPackageInspection,
    gsf: GmsPackageInspection,
    packages: List<VirtualPackageRecord>,
    activeSlots: List<Int>,
  ) {
    val sysDir = storageManager.virtualDataSystemDir()
    val hostUid = android.os.Process.myUid()

    storageManager.writeAtomicText(
      File(sysDir, "packages.ini"),
      buildString {
        appendLine("[system]")
        appendLine("com.google.android.gms=${gms.sourceMode}:${gms.versionCode ?: 0L}")
        appendLine("com.google.android.gsf=${gsf.sourceMode}:${gsf.versionCode ?: 0L}")
        appendLine("[guests]")
        packages.forEach { pkg ->
          appendLine("${pkg.packageName}=${pkg.virtualPackageId}:${pkg.versionCode}")
        }
      },
    )

    storageManager.writeAtomicText(
      File(sysDir, "uid-list.ini"),
      buildString {
        appendLine("# Host UID shared across non-root container; logical user slots isolate directories")
        appendLine("hostUid=$hostUid")
        appendLine("com.google.android.gms=$hostUid")
        appendLine("com.google.android.gsf=$hostUid")
        packages.forEachIndexed { idx, pkg ->
          appendLine("${pkg.packageName}=$hostUid # logicalAppId=${10000 + idx}")
        }
      },
    )

    storageManager.writeAtomicText(
      File(sysDir, "configs.ini"),
      buildString {
        appendLine("virtual_gms_enabled=${config.enabled}")
        appendLine("per_slot_isolation=${config.perSlotDataIsolation}")
        appendLine("bridge_package_context=${config.bridgePackageContext}")
        appendLine("provisioned_slots=${activeSlots.joinToString(",")}")
      },
    )

    storageManager.writeAtomicText(
      File(sysDir, "device-config.ini"),
      buildString {
        appendLine("sdk_int=${Build.VERSION.SDK_INT}")
        appendLine("abi_list=${Build.SUPPORTED_ABIS.joinToString(",")}")
      },
    )

    listOf("job-list.ini", "notification-list.ini", "virtual-loc.ini").forEach { name ->
      val f = File(sysDir, name)
      if (!f.exists()) storageManager.writeAtomicText(f, "# JVirtu virtual $name\n")
    }

    val accountsFile = File(storageManager.virtualDataSyncDir(), "accounts.xml")
    if (!accountsFile.exists()) {
      storageManager.writeAtomicText(accountsFile, "<accounts />\n")
    }

    val usersDir = storageManager.virtualDataUsersDir()
    val userListXml =
      buildString {
        appendLine("<users nextSerialNumber=\"${(activeSlots.maxOrNull() ?: 0) + 1}\">")
        activeSlots.forEach { slot -> appendLine("  <user id=\"$slot\" />") }
        appendLine("</users>")
      }
    storageManager.writeAtomicText(File(usersDir, "userlist.xml"), userListXml)

    activeSlots.forEach { slot ->
      storageManager.writeAtomicText(
        File(usersDir, "$slot.xml"),
        """
        <user id="$slot" serialNumber="$slot" flags="${if (slot == 0) 19 else 16}" name="JVirtu Slot $slot" />
        """.trimIndent(),
      )
    }
  }

  private fun loadConfig(): GmsSubsystemConfig {
    if (!configFile.exists()) return GmsSubsystemConfig()
    return runCatching {
      configAdapter.fromJson(configFile.readText(Charsets.UTF_8)) ?: GmsSubsystemConfig()
    }.getOrDefault(GmsSubsystemConfig())
  }

  private fun saveConfigLocked(cfg: GmsSubsystemConfig) {
    storageManager.writeAtomicText(configFile, configAdapter.toJson(cfg))
  }
}

/**
 * Isolated per-slot ContextWrapper representing `com.google.android.gms` or `com.google.android.gsf`
 * inside JVirtu's virtual filesystem (`data/user/<slot>/<gms_or_gsf>` & `data/user_de/<slot>/<gms_or_gsf>`).
 */
class VirtualGmsPackageContext(
  base: Context,
  private val targetPackageName: String,
  private val slotIndex: Int,
  private val storageManager: VirtualStorageManager,
  private val virtualAppInfo: ApplicationInfo,
  private val virtualResources: Resources,
  private val virtualClassLoader: ClassLoader,
  private val deviceProtected: Boolean = false,
) : ContextWrapper(base) {

  private val ceRoot: File by lazy { storageManager.virtualUserSlotDir(slotIndex, targetPackageName) }
  private val deRoot: File by lazy { storageManager.virtualUserDeSlotDir(slotIndex, targetPackageName) }
  private val activeRoot: File
    get() = if (deviceProtected) deRoot else ceRoot

  override fun getPackageName(): String = targetPackageName

  override fun getOpPackageName(): String = baseContext.packageName

  override fun getApplicationInfo(): ApplicationInfo = virtualAppInfo

  override fun getResources(): Resources = virtualResources

  override fun getAssets(): AssetManager = virtualResources.assets

  override fun getClassLoader(): ClassLoader = virtualClassLoader

  override fun getDataDir(): File = activeRoot.apply { mkdirs() }

  override fun getFilesDir(): File = File(activeRoot, "files").apply { mkdirs() }

  override fun getCacheDir(): File = File(activeRoot, "cache").apply { mkdirs() }

  override fun getCodeCacheDir(): File = File(activeRoot, "code_cache").apply { mkdirs() }

  override fun getNoBackupFilesDir(): File = File(activeRoot, "no_backup").apply { mkdirs() }

  override fun getDir(name: String, mode: Int): File =
    storageManager.resolveChildSafe(activeRoot, "app_$name").apply { mkdirs() }

  override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
    storageManager.getSharedPreferencesForDir(File(activeRoot, "shared_prefs"), name)

  override fun getDatabasePath(name: String): File =
    storageManager.resolveInstanceFile(File(activeRoot, "databases").apply { mkdirs() }, name)

  override fun openOrCreateDatabase(
    name: String,
    mode: Int,
    factory: SQLiteDatabase.CursorFactory?,
  ): SQLiteDatabase = openOrCreateDatabase(name, mode, factory, null)

  override fun openOrCreateDatabase(
    name: String,
    mode: Int,
    factory: SQLiteDatabase.CursorFactory?,
    errorHandler: DatabaseErrorHandler?,
  ): SQLiteDatabase {
    val dbFile = getDatabasePath(name)
    dbFile.parentFile?.mkdirs()
    return SQLiteDatabase.openOrCreateDatabase(dbFile.absolutePath, factory, errorHandler)
  }

  override fun openFileInput(name: String): FileInputStream =
    FileInputStream(storageManager.resolveInstanceFile(filesDir, name))

  override fun openFileOutput(name: String, mode: Int): FileOutputStream {
    val target = storageManager.resolveInstanceFile(filesDir, name)
    target.parentFile?.mkdirs()
    return FileOutputStream(target, (mode and MODE_APPEND) != 0)
  }

  override fun isDeviceProtectedStorage(): Boolean = deviceProtected

  override fun createDeviceProtectedStorageContext(): Context =
    if (deviceProtected) this
    else {
      VirtualGmsPackageContext(
        base = baseContext,
        targetPackageName = targetPackageName,
        slotIndex = slotIndex,
        storageManager = storageManager,
        virtualAppInfo = virtualAppInfo,
        virtualResources = virtualResources,
        virtualClassLoader = virtualClassLoader,
        deviceProtected = true,
      )
    }
}
