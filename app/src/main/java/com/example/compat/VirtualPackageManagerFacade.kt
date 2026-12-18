package com.example.compat

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import com.example.registry.ApkSignatureVerifier
import com.example.registry.AxmlManifestParser
import com.example.registry.Base64Compat
import com.example.registry.ParsedAxmlManifest
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualProviderEntry
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.GuestResourceLoader
import com.example.runtime.GuestRuntimeSession
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * DualSpace-style Virtual Package Manager Facade.
 * Serves virtual package metadata, intent resolution, resources, logical permissions,
 * and authentic verified signing certificates (never spoofed or re-signed).
 */
class VirtualPackageManagerFacade(
  private val hostContext: Context,
  private val registryRepository: VirtualRegistryRepository,
  private val permissionBroker: PermissionBroker,
  var gmsEngine: VirtualGmsEngine? = null,
) {
  private val osPm: PackageManager = hostContext.packageManager
  private val archiveInfoCache = ConcurrentHashMap<String, PackageInfo>()
  private val axmlCache = ConcurrentHashMap<String, ParsedAxmlManifest>()

  fun getVirtualPackage(packageName: String): VirtualPackageRecord? =
    registryRepository.findPackageByPackageName(packageName)

  fun isManagedOrVirtualPackage(packageName: String): Boolean =
    getVirtualPackage(packageName) != null ||
      (gmsEngine?.isEnabled() == true && gmsEngine?.isManagedSystemPackage(packageName) == true)

  fun getApplicationInfo(
    packageName: String,
    session: GuestRuntimeSession? = null,
    flags: Long = 0L,
  ): ApplicationInfo? {
    if (session != null && session.packageRecord.packageName == packageName) {
      return session.guestApplicationInfo
    }
    val engine = gmsEngine
    if (engine != null && engine.isEnabled() && engine.isManagedSystemPackage(packageName)) {
      val slot = session?.instanceRecord?.slotIndex ?: 0
      engine.getVirtualApplicationInfo(packageName, slot, flags)?.let { return it }
    }
    val pkg = getVirtualPackage(packageName)
    if (pkg != null) {
      return GuestResourceLoader.load(
        hostContext = hostContext,
        pkg = pkg,
        instanceDataDir = hostContext.filesDir.absolutePath,
        sessionId = "facade",
      ).applicationInfo
    }
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.getApplicationInfo(packageName, flags.toInt())
      }
    }.getOrNull()
  }

  @Suppress("DEPRECATION")
  fun getPackageInfo(
    packageName: String,
    flags: Long = 0L,
    session: GuestRuntimeSession? = null,
  ): PackageInfo? {
    val engine = gmsEngine
    if (engine != null && engine.isEnabled() && engine.isManagedSystemPackage(packageName)) {
      val slot = session?.instanceRecord?.slotIndex ?: 0
      engine.getVirtualPackageInfo(packageName, slot, flags)?.let { return it }
    }

    val pkg = getVirtualPackage(packageName)
    if (pkg != null) {
      val nonCertFlags =
        (flags.toInt() and
          (PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES).inv()) or
          PackageManager.GET_ACTIVITIES or
          PackageManager.GET_SERVICES or
          PackageManager.GET_RECEIVERS or
          PackageManager.GET_PROVIDERS or
          PackageManager.GET_META_DATA

      val archive =
        runCatching {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            osPm.getPackageArchiveInfo(
              pkg.baseApkPath,
              PackageManager.PackageInfoFlags.of(nonCertFlags.toLong()),
            )
          } else {
            osPm.getPackageArchiveInfo(pkg.baseApkPath, nonCertFlags)
          }
        }.getOrNull()

      val info = archive ?: buildSyntheticPackageInfo(pkg)
      info.packageName = pkg.packageName
      info.versionName = pkg.versionName
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode = pkg.versionCode
      }
      info.versionCode = pkg.versionCode.toInt()
      if (info.applicationInfo == null) {
        info.applicationInfo = getApplicationInfo(pkg.packageName, session = session, flags = flags)
      } else {
        info.applicationInfo?.apply {
          this.packageName = pkg.packageName
          this.sourceDir = pkg.baseApkPath
          this.publicSourceDir = pkg.baseApkPath
          if (pkg.splitApkPaths.isNotEmpty()) {
            this.splitSourceDirs = pkg.splitApkPaths.toTypedArray()
            this.splitPublicSourceDirs = pkg.splitApkPaths.toTypedArray()
          }
        }
      }

      val wantsLegacySigs = (flags and PackageManager.GET_SIGNATURES.toLong()) != 0L
      val wantsSigningInfo =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
          (flags and PackageManager.GET_SIGNING_CERTIFICATES.toLong()) != 0L

      if (wantsLegacySigs || wantsSigningInfo) {
        val authenticSigs = SigningInfoBuilderCompat.buildSignatures(pkg)
        if (authenticSigs.isNotEmpty()) {
          info.signatures = authenticSigs
        }
        if (wantsSigningInfo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          info.signingInfo = SigningInfoBuilderCompat.buildSigningInfo(hostContext, pkg)
        }
      }
      return info
    }

    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags))
      } else {
        osPm.getPackageInfo(packageName, flags.toInt())
      }
    }.getOrNull()
  }

  private fun buildSyntheticPackageInfo(pkg: VirtualPackageRecord): PackageInfo =
    PackageInfo().apply {
      packageName = pkg.packageName
      versionName = pkg.versionName
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        longVersionCode = pkg.versionCode
      }
      @Suppress("DEPRECATION")
      versionCode = pkg.versionCode.toInt()
      requestedPermissions = pkg.requestedPermissions.toTypedArray()
      activities =
        pkg.declaredActivities.map { cls ->
          ActivityInfo().apply {
            packageName = pkg.packageName
            name = cls
            launchMode = pkg.activityLaunchModes[cls] ?: 0
          }
        }.toTypedArray()
      services =
        pkg.declaredServices.map { svc ->
          ServiceInfo().apply {
            packageName = pkg.packageName
            name = svc.className
            exported = svc.exported
          }
        }.toTypedArray()
      receivers =
        pkg.declaredReceivers.map { rx ->
          ActivityInfo().apply {
            packageName = pkg.packageName
            name = rx.className
            exported = rx.exported
          }
        }.toTypedArray()
      providers =
        pkg.declaredProviders.map { prov ->
          ProviderInfo().apply {
            packageName = pkg.packageName
            name = prov.className
            authority = prov.authorities.joinToString(";")
            exported = prov.exported
          }
        }.toTypedArray()
    }

  fun checkSignatures(pkg1: String, pkg2: String): Int {
    val certs1 = resolveCertBytes(pkg1)
    val certs2 = resolveCertBytes(pkg2)
    if (certs1 == null || certs2 == null) return PackageManager.SIGNATURE_UNKNOWN_PACKAGE
    if (certs1.isEmpty() && certs2.isEmpty()) return PackageManager.SIGNATURE_NEITHER_SIGNED
    if (certs1.isEmpty()) return PackageManager.SIGNATURE_FIRST_NOT_SIGNED
    if (certs2.isEmpty()) return PackageManager.SIGNATURE_SECOND_NOT_SIGNED

    val digests1 = certs1.map { ApkSignatureVerifier.sha256Hex(it) }.sorted()
    val digests2 = certs2.map { ApkSignatureVerifier.sha256Hex(it) }.sorted()
    return if (digests1 == digests2) PackageManager.SIGNATURE_MATCH else PackageManager.SIGNATURE_NO_MATCH
  }

  fun hasSigningCertificate(packageName: String, certificate: ByteArray, type: Int): Boolean {
    val pkg = getVirtualPackage(packageName)
    if (pkg != null) {
      val allCertsB64 =
        (pkg.baseSignerCertsDerBase64 + pkg.baseSigningLineage.map { it.certDerBase64 }).distinct()
      return when (type) {
        PackageManager.CERT_INPUT_RAW_X509 -> {
          allCertsB64.any { Base64Compat.decode(it).contentEquals(certificate) }
        }
        PackageManager.CERT_INPUT_SHA256 -> {
          val targetHex = certificate.joinToString("") { "%02x".format(it) }
          (pkg.signerDigests + pkg.baseSigningLineage.map { it.sha256 }).any {
            it.equals(targetHex, ignoreCase = true)
          }
        }
        else -> false
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      return runCatching { osPm.hasSigningCertificate(packageName, certificate, type) }.getOrDefault(false)
    }
    return false
  }

  @Suppress("DEPRECATION")
  private fun resolveCertBytes(packageName: String): List<ByteArray>? {
    val virtualPkg = getVirtualPackage(packageName)
    if (virtualPkg != null) {
      return virtualPkg.baseSignerCertsDerBase64.map { Base64Compat.decode(it) }
    }
    val osInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          val flags = PackageManager.GET_SIGNING_CERTIFICATES.toLong()
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            osPm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags))
          } else {
            osPm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
          }
        } else {
          osPm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
      }.getOrNull() ?: return null

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      osInfo.signingInfo?.apkContentsSigners?.map { it.toByteArray() } ?: emptyList()
    } else {
      osInfo.signatures?.map { it.toByteArray() } ?: emptyList()
    }
  }

  fun getInstalledVirtualPackages(): List<VirtualPackageRecord> = registryRepository.packages.value

  fun getLaunchIntentForPackage(packageName: String): Intent? {
    val virtualPkg = getVirtualPackage(packageName)
    if (virtualPkg != null) {
      val launchAct =
        virtualPkg.launchActivityClassName ?: virtualPkg.declaredActivities.firstOrNull() ?: return null
      return Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        component = ComponentName(packageName, launchAct)
      }
    }
    return osPm.getLaunchIntentForPackage(packageName)
  }

  fun resolveActivity(intent: Intent): ResolveInfo? = queryIntentActivities(intent).firstOrNull()

  fun queryIntentActivities(intent: Intent): List<ResolveInfo> {
    val targetPkg = intent.component?.packageName ?: intent.`package`
    val targetCls = intent.component?.className
    val virtualMatches =
      registryRepository.packages.value
        .filter { pkg ->
          (targetPkg == null || targetPkg == pkg.packageName) &&
            (targetCls == null || pkg.declaredActivities.contains(targetCls) || pkg.launchActivityClassName == targetCls)
        }
        .flatMap { pkg ->
          val acts =
            if (targetCls != null) listOf(targetCls)
            else listOfNotNull(pkg.launchActivityClassName).ifEmpty { pkg.declaredActivities }
          acts.map { cls ->
            ResolveInfo().apply {
              activityInfo =
                ActivityInfo().apply {
                  packageName = pkg.packageName
                  name = cls
                  nonLocalizedLabel = pkg.label
                }
            }
          }
        }
    if (virtualMatches.isNotEmpty()) return virtualMatches

    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      osPm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
    } else {
      @Suppress("DEPRECATION") osPm.queryIntentActivities(intent, 0)
    }
  }

  fun checkPermission(permissionName: String, instanceId: String): Int {
    val status = permissionBroker.evaluateEffectiveStatus(hostContext, instanceId, permissionName)
    return if (status == EffectivePermissionState.GRANTED_BY_HOST) {
      PackageManager.PERMISSION_GRANTED
    } else {
      PackageManager.PERMISSION_DENIED
    }
  }

  fun getResourcesForApplication(packageName: String, session: GuestRuntimeSession? = null): Resources? {
    if (session != null && session.packageRecord.packageName == packageName) {
      return session.guestResources
    }
    val pkg = getVirtualPackage(packageName)
    if (pkg != null) {
      return GuestResourceLoader.load(
        hostContext = hostContext,
        pkg = pkg,
        instanceDataDir = hostContext.filesDir.absolutePath,
        sessionId = "facade",
      ).resources
    }
    val engine = gmsEngine
    if (engine != null && engine.isEnabled() && engine.isManagedSystemPackage(packageName)) {
      engine.getVirtualResources(packageName)?.let { return it }
    }
    return runCatching { osPm.getResourcesForApplication(packageName) }.getOrNull()
  }

  fun resolveContentProvider(
    authority: String,
    session: GuestRuntimeSession? = null,
    flags: Long = 0L,
  ): ProviderInfo? {
    // 1. Check active Guest session declared providers
    if (session != null) {
      val guestProv = session.packageRecord.declaredProviders.firstOrNull { authority in it.authorities }
      if (guestProv != null) {
        return buildProviderInfo(session.packageRecord, guestProv, session.guestApplicationInfo)
      }
    }

    // 2. Check all virtual packages in registry matching the requested authority
    val ownerPkg =
      registryRepository.packages.value.firstOrNull { pkg ->
        pkg.declaredProviders.any { authority in it.authorities }
      }
    if (ownerPkg != null) {
      val entry = ownerPkg.declaredProviders.first { authority in it.authorities }
      return buildProviderInfo(
        pkg = ownerPkg,
        entry = entry,
        appInfo =
          if (session != null && session.packageRecord.packageName == ownerPkg.packageName) {
            session.guestApplicationInfo
          } else {
            getApplicationInfo(ownerPkg.packageName, session)
          },
      )
    }

    // 3. Check GMS/GSF provider mediation (e.g. com.google.android.gsf.gservices)
    val engine = gmsEngine
    val slot = session?.instanceRecord?.slotIndex ?: 0
    if (engine != null && engine.isEnabled()) {
      engine.resolveProvider(authority, slot)?.let { return it }
    }

    // 4. Fallback to OS PackageManager
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.resolveContentProvider(authority, flags.toInt())
      }
    }.getOrNull()
  }

  fun buildProviderInfo(
    pkg: VirtualPackageRecord,
    entry: VirtualProviderEntry,
    appInfo: ApplicationInfo? = null,
  ): ProviderInfo {
    val archive = getArchivePackageInfo(pkg)
    val archiveProvider =
      archive?.providers?.firstOrNull { info ->
        val resolvedName = AxmlManifestParser.resolveClassName(pkg.packageName, info.name)
        resolvedName == entry.className ||
          info.name == entry.className ||
          (info.authority?.split(';')?.map { it.trim() }?.any { it in entry.authorities } == true)
      }
    val axmlProvider =
      if (entry.metaDataXmlResources.isEmpty() && entry.metaDataStrings.isEmpty()) {
        getParsedAxmlManifest(pkg)?.declaredProviders?.firstOrNull { prov ->
          prov.className == entry.className || prov.authorities.any { it in entry.authorities }
        }
      } else {
        null
      }

    val mergedMeta = Bundle()
    archiveProvider?.metaData?.let { mergedMeta.putAll(it) }
    axmlProvider?.metaDataStrings?.forEach { (k, v) ->
      if (!mergedMeta.containsKey(k)) mergedMeta.putString(k, v)
    }
    axmlProvider?.metaDataXmlResources?.forEach { (k, v) ->
      if (v != 0 && !mergedMeta.containsKey(k)) mergedMeta.putInt(k, v)
    }
    entry.metaDataStrings.forEach { (k, v) ->
      mergedMeta.putString(k, v)
    }
    entry.metaDataXmlResources.forEach { (k, v) ->
      if (v != 0) mergedMeta.putInt(k, v)
    }

    val shouldGrantUri =
      entry.grantUriPermissions ||
        archiveProvider?.grantUriPermissions == true ||
        axmlProvider?.grantUriPermissions == true ||
        entry.className.contains("FileProvider", ignoreCase = true) ||
        entry.className.contains("CameraUIProvider", ignoreCase = true)

    return ProviderInfo().apply {
      packageName = pkg.packageName
      name = entry.className
      authority = entry.authorities.joinToString(";")
      exported = entry.exported
      grantUriPermissions = shouldGrantUri
      metaData = if (mergedMeta.isEmpty) archiveProvider?.metaData else mergedMeta
      uriPermissionPatterns = archiveProvider?.uriPermissionPatterns
      pathPermissions = archiveProvider?.pathPermissions
      applicationInfo = appInfo ?: getApplicationInfo(pkg.packageName)
    }
  }

  fun getProviderInfo(
    component: ComponentName,
    session: GuestRuntimeSession? = null,
    flags: Long = 0L,
  ): ProviderInfo? {
    val pkg = getVirtualPackage(component.packageName)
    if (pkg != null) {
      val resolvedCls = AxmlManifestParser.resolveClassName(pkg.packageName, component.className) ?: component.className
      val entry =
        pkg.declaredProviders.firstOrNull {
          it.className == component.className || it.className == resolvedCls
        }
      if (entry != null) {
        val appInfo =
          if (session != null && session.packageRecord.packageName == pkg.packageName) session.guestApplicationInfo
          else getApplicationInfo(pkg.packageName, session, flags)
        return buildProviderInfo(pkg, entry, appInfo)
      }
      return getArchivePackageInfo(pkg)?.providers?.firstOrNull {
        val c = AxmlManifestParser.resolveClassName(pkg.packageName, it.name) ?: it.name
        c == component.className || c == resolvedCls
      }
    }
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getProviderInfo(component, PackageManager.ComponentInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.getProviderInfo(component, flags.toInt())
      }
    }.getOrNull()
  }

  fun getActivityInfo(
    component: ComponentName,
    session: GuestRuntimeSession? = null,
    flags: Long = 0L,
  ): ActivityInfo? {
    val pkg = getVirtualPackage(component.packageName)
    if (pkg != null) {
      val resolvedCls = AxmlManifestParser.resolveClassName(pkg.packageName, component.className) ?: component.className
      val archiveAct =
        getArchivePackageInfo(pkg)?.activities?.firstOrNull {
          val c = AxmlManifestParser.resolveClassName(pkg.packageName, it.name) ?: it.name
          c == component.className || c == resolvedCls
        }
      val appInfo =
        if (session != null && session.packageRecord.packageName == pkg.packageName) session.guestApplicationInfo
        else getApplicationInfo(pkg.packageName, session, flags)
      if (archiveAct != null) {
        return ActivityInfo(archiveAct).apply {
          packageName = pkg.packageName
          name = resolvedCls
          applicationInfo = appInfo ?: archiveAct.applicationInfo
        }
      }
      if (pkg.declaredActivities.contains(resolvedCls) || pkg.declaredActivities.contains(component.className)) {
        return ActivityInfo().apply {
          packageName = pkg.packageName
          name = resolvedCls
          launchMode = pkg.activityLaunchModes[resolvedCls] ?: 0
          theme = resolveThemeResId(pkg, resolvedCls)
          applicationInfo = appInfo
        }
      }
      return null
    }
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.getActivityInfo(component, flags.toInt())
      }
    }.getOrNull()
  }

  fun getServiceInfo(
    component: ComponentName,
    session: GuestRuntimeSession? = null,
    flags: Long = 0L,
  ): ServiceInfo? {
    val pkg = getVirtualPackage(component.packageName)
    if (pkg != null) {
      val resolvedCls = AxmlManifestParser.resolveClassName(pkg.packageName, component.className) ?: component.className
      val archiveSvc =
        getArchivePackageInfo(pkg)?.services?.firstOrNull {
          val c = AxmlManifestParser.resolveClassName(pkg.packageName, it.name) ?: it.name
          c == component.className || c == resolvedCls
        }
      val appInfo =
        if (session != null && session.packageRecord.packageName == pkg.packageName) session.guestApplicationInfo
        else getApplicationInfo(pkg.packageName, session, flags)
      if (archiveSvc != null) {
        return ServiceInfo(archiveSvc).apply {
          packageName = pkg.packageName
          name = resolvedCls
          applicationInfo = appInfo ?: archiveSvc.applicationInfo
        }
      }
      val svcEntry = pkg.declaredServices.firstOrNull { it.className == resolvedCls || it.className == component.className }
      if (svcEntry != null) {
        return ServiceInfo().apply {
          packageName = pkg.packageName
          name = svcEntry.className
          exported = svcEntry.exported
          applicationInfo = appInfo
        }
      }
      return null
    }
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.getServiceInfo(component, flags.toInt())
      }
    }.getOrNull()
  }

  fun getReceiverInfo(
    component: ComponentName,
    session: GuestRuntimeSession? = null,
    flags: Long = 0L,
  ): ActivityInfo? {
    val pkg = getVirtualPackage(component.packageName)
    if (pkg != null) {
      val resolvedCls = AxmlManifestParser.resolveClassName(pkg.packageName, component.className) ?: component.className
      val archiveRx =
        getArchivePackageInfo(pkg)?.receivers?.firstOrNull {
          val c = AxmlManifestParser.resolveClassName(pkg.packageName, it.name) ?: it.name
          c == component.className || c == resolvedCls
        }
      val appInfo =
        if (session != null && session.packageRecord.packageName == pkg.packageName) session.guestApplicationInfo
        else getApplicationInfo(pkg.packageName, session, flags)
      if (archiveRx != null) {
        return ActivityInfo(archiveRx).apply {
          packageName = pkg.packageName
          name = resolvedCls
          applicationInfo = appInfo ?: archiveRx.applicationInfo
        }
      }
      val rxEntry = pkg.declaredReceivers.firstOrNull { it.className == resolvedCls || it.className == component.className }
      if (rxEntry != null) {
        return ActivityInfo().apply {
          packageName = pkg.packageName
          name = rxEntry.className
          exported = rxEntry.exported
          applicationInfo = appInfo
        }
      }
      return null
    }
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getReceiverInfo(component, PackageManager.ComponentInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.getReceiverInfo(component, flags.toInt())
      }
    }.getOrNull()
  }

  fun resolveThemeResId(pkg: VirtualPackageRecord, activityClassName: String): Int {
    pkg.activityThemes[activityClassName]?.takeIf { it != 0 }?.let { return it }
    val archive = getArchivePackageInfo(pkg)
    archive?.activities?.firstOrNull { info ->
      val resolved = AxmlManifestParser.resolveClassName(pkg.packageName, info.name) ?: info.name
      resolved == activityClassName
    }?.theme?.takeIf { it != 0 }?.let { return it }

    getParsedAxmlManifest(pkg)?.activityThemes?.get(activityClassName)?.takeIf { it != 0 }?.let { return it }

    pkg.applicationThemeResId.takeIf { it != 0 }?.let { return it }
    archive?.applicationInfo?.theme?.takeIf { it != 0 }?.let { return it }
    getParsedAxmlManifest(pkg)?.applicationThemeResId?.takeIf { it != 0 }?.let { return it }
    return 0
  }

  private fun getArchivePackageInfo(pkg: VirtualPackageRecord): PackageInfo? {
    if (pkg.baseApkPath.isBlank()) return null
    val key = "${pkg.virtualPackageId}:${pkg.baseApkPath}"
    archiveInfoCache[key]?.let { return it }
    val file = File(pkg.baseApkPath)
    if (!file.exists()) return null
    val archiveFlags =
      PackageManager.GET_ACTIVITIES or
        PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or
        PackageManager.GET_PROVIDERS or
        PackageManager.GET_META_DATA
    val parsed =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          osPm.getPackageArchiveInfo(
            pkg.baseApkPath,
            PackageManager.PackageInfoFlags.of(archiveFlags.toLong()),
          )
        } else {
          @Suppress("DEPRECATION")
          osPm.getPackageArchiveInfo(pkg.baseApkPath, archiveFlags)
        }
      }.getOrNull()
    if (parsed != null) {
      archiveInfoCache[key] = parsed
    }
    return parsed
  }

  private fun getParsedAxmlManifest(pkg: VirtualPackageRecord): ParsedAxmlManifest? {
    if (pkg.baseApkPath.isBlank()) return null
    val key = "${pkg.virtualPackageId}:${pkg.baseApkPath}"
    axmlCache[key]?.let { return it }
    val file = File(pkg.baseApkPath)
    if (!file.exists()) return null
    val parsed =
      runCatching {
        ZipFile(file).use { zip ->
          val entry = zip.getEntry("AndroidManifest.xml") ?: return@use null
          zip.getInputStream(entry).use { AxmlManifestParser.parse(it.readBytes()) }
        }
      }.getOrNull()
    if (parsed != null) {
      axmlCache[key] = parsed
    }
    return parsed
  }

  fun getApplicationLabel(packageName: String): CharSequence {
    getVirtualPackage(packageName)?.let { return it.label }
    return getApplicationInfo(packageName)?.let { osPm.getApplicationLabel(it) } ?: packageName
  }
}
