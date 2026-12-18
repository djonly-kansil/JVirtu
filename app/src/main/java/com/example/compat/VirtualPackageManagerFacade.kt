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
import com.example.registry.ApkSignatureVerifier
import com.example.registry.Base64Compat
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.GuestResourceLoader
import com.example.runtime.GuestRuntimeSession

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
          PackageManager.GET_PROVIDERS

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
        return ProviderInfo().apply {
          packageName = session.packageRecord.packageName
          name = guestProv.className
          this.authority = guestProv.authorities.joinToString(";")
          exported = guestProv.exported
          grantUriPermissions = guestProv.grantUriPermissions
          applicationInfo = session.guestApplicationInfo
        }
      }
    }

    // 2. Check GMS/GSF provider mediation (e.g. com.google.android.gsf.gservices)
    val engine = gmsEngine
    val slot = session?.instanceRecord?.slotIndex ?: 0
    if (engine != null && engine.isEnabled()) {
      engine.resolveProvider(authority, slot)?.let { return it }
    }

    // 3. Fallback to OS PackageManager
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(flags))
      } else {
        @Suppress("DEPRECATION") osPm.resolveContentProvider(authority, flags.toInt())
      }
    }.getOrNull()
  }

  fun getApplicationLabel(packageName: String): CharSequence {
    getVirtualPackage(packageName)?.let { return it.label }
    return getApplicationInfo(packageName)?.let { osPm.getApplicationLabel(it) } ?: packageName
  }
}
