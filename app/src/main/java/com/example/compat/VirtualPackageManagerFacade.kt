package com.example.compat

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Resources
import android.os.Build
import com.example.registry.VirtualPackageRecord
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.GuestResourceLoader
import com.example.runtime.GuestRuntimeSession

/**
 * Stage 9 Virtual Package Manager Facade.
 * Mediates virtual package metadata, intent resolution, resources, and logical permissions for
 * registered Guest packages without falsely claiming that Android OS PackageManager knows them.
 */
class VirtualPackageManagerFacade(
  private val hostContext: Context,
  private val registryRepository: VirtualRegistryRepository,
  private val permissionBroker: PermissionBroker,
) {
  private val osPm: PackageManager = hostContext.packageManager

  fun getVirtualPackage(packageName: String): VirtualPackageRecord? =
    registryRepository.findPackageByPackageName(packageName)

  fun getApplicationInfo(packageName: String, session: GuestRuntimeSession? = null): ApplicationInfo? {
    if (session != null && session.packageRecord.packageName == packageName) {
      return session.guestApplicationInfo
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
        osPm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION") osPm.getApplicationInfo(packageName, 0)
      }
    }.getOrNull()
  }

  fun getPackageInfo(packageName: String): PackageInfo? {
    val pkg = getVirtualPackage(packageName)
    if (pkg != null) {
      val flags =
        PackageManager.GET_ACTIVITIES or
          PackageManager.GET_SERVICES or
          PackageManager.GET_RECEIVERS or
          PackageManager.GET_PROVIDERS
      val archive =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          osPm.getPackageArchiveInfo(pkg.baseApkPath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
          @Suppress("DEPRECATION") osPm.getPackageArchiveInfo(pkg.baseApkPath, flags)
        }
      if (archive != null) return archive
    }
    return runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        osPm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
      } else {
        @Suppress("DEPRECATION") osPm.getPackageInfo(packageName, 0)
      }
    }.getOrNull()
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
    return runCatching { osPm.getResourcesForApplication(packageName) }.getOrNull()
  }

  fun getApplicationLabel(packageName: String): CharSequence {
    getVirtualPackage(packageName)?.let { return it.label }
    return getApplicationInfo(packageName)?.let { osPm.getApplicationLabel(it) } ?: packageName
  }
}
