package com.example.runtime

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
import android.graphics.drawable.Drawable
import android.os.Build
import com.example.data.db.VirtualPackageEntity

/**
 * Internal PackageManager facade exposed via GuestContextWrapper.getPackageManager().
 *
 * Mediates queries targeting the running Guest package without claiming to alter Android's
 * global PackageManagerService or Binder identity.
 */
@Suppress("DEPRECATION")
class VirtualPackageManager(
  private val hostPackageManager: PackageManager,
  private val guestPackageEntity: VirtualPackageEntity,
  private val guestApplicationInfo: ApplicationInfo,
  private val guestResources: Resources,
  private val permissionBroker: PermissionBroker,
  private val instanceId: String,
) : PackageManager() {

  private fun isGuestPackage(packageName: String?): Boolean =
    packageName == guestPackageEntity.packageName

  override fun getPackageInfo(packageName: String, flags: Int): PackageInfo =
    getPackageInfo(packageName, PackageInfoFlags.of(flags.toLong()))

  override fun getPackageInfo(packageName: String, flags: PackageInfoFlags): PackageInfo {
    if (isGuestPackage(packageName)) {
      return hostPackageManager.getPackageArchiveInfo(
        guestPackageEntity.baseApkPath,
        flags,
      )?.apply {
        applicationInfo = guestApplicationInfo
      } ?: PackageInfo().apply {
        this.packageName = guestPackageEntity.packageName
        this.versionName = guestPackageEntity.versionName
        this.longVersionCode = guestPackageEntity.versionCode
        this.applicationInfo = guestApplicationInfo
      }
    }
    return hostPackageManager.getPackageInfo(packageName, flags)
  }

  override fun getPackageInfo(versionedPackage: android.content.pm.VersionedPackage, flags: Int): PackageInfo =
    getPackageInfo(versionedPackage.packageName, flags)

  override fun getPackageInfo(
    versionedPackage: android.content.pm.VersionedPackage,
    flags: PackageInfoFlags,
  ): PackageInfo = getPackageInfo(versionedPackage.packageName, flags)

  override fun getApplicationInfo(packageName: String, flags: Int): ApplicationInfo =
    getApplicationInfo(packageName, ApplicationInfoFlags.of(flags.toLong()))

  override fun getApplicationInfo(packageName: String, flags: ApplicationInfoFlags): ApplicationInfo {
    if (isGuestPackage(packageName)) return guestApplicationInfo
    return hostPackageManager.getApplicationInfo(packageName, flags)
  }

  override fun getApplicationLabel(info: ApplicationInfo): CharSequence {
    if (info.packageName == guestPackageEntity.packageName) {
      return guestPackageEntity.label
    }
    return hostPackageManager.getApplicationLabel(info)
  }

  override fun getResourcesForApplication(app: ApplicationInfo): Resources {
    if (app.packageName == guestPackageEntity.packageName) return guestResources
    return hostPackageManager.getResourcesForApplication(app)
  }

  override fun getResourcesForApplication(packageName: String): Resources {
    if (isGuestPackage(packageName)) return guestResources
    return hostPackageManager.getResourcesForApplication(packageName)
  }

  override fun getLaunchIntentForPackage(packageName: String): Intent? {
    if (isGuestPackage(packageName)) {
      val launchActivity = guestPackageEntity.launchableActivity ?: return null
      return Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        setClassName(packageName, launchActivity)
      }
    }
    return hostPackageManager.getLaunchIntentForPackage(packageName)
  }

  override fun resolveActivity(intent: Intent, flags: Int): ResolveInfo? =
    resolveActivity(intent, ResolveInfoFlags.of(flags.toLong()))

  override fun resolveActivity(intent: Intent, flags: ResolveInfoFlags): ResolveInfo? {
    val targetPkg = intent.component?.packageName ?: intent.`package`
    if (isGuestPackage(targetPkg)) {
      val targetCls = intent.component?.className ?: guestPackageEntity.launchableActivity
      if (targetCls != null) {
        return ResolveInfo().apply {
          activityInfo = ActivityInfo().apply {
            packageName = guestPackageEntity.packageName
            name = targetCls
            applicationInfo = guestApplicationInfo
            exported = true
          }
        }
      }
    }
    return hostPackageManager.resolveActivity(intent, flags)
  }

  override fun queryIntentActivities(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    queryIntentActivities(intent, ResolveInfoFlags.of(flags.toLong()))

  override fun queryIntentActivities(
    intent: Intent,
    flags: ResolveInfoFlags,
  ): MutableList<ResolveInfo> {
    val resolved = resolveActivity(intent, flags)
    val hostResults = hostPackageManager.queryIntentActivities(intent, flags).toMutableList()
    if (resolved != null && isGuestPackage(resolved.activityInfo?.packageName)) {
      hostResults.add(0, resolved)
    }
    return hostResults
  }

  override fun checkPermission(permName: String, packageName: String): Int {
    if (isGuestPackage(packageName)) {
      return if (permissionBroker.isPermissionEffectivelyGranted(instanceId, permName)) {
        PERMISSION_GRANTED
      } else {
        PERMISSION_DENIED
      }
    }
    return hostPackageManager.checkPermission(permName, packageName)
  }

  override fun getInstalledPackages(flags: Int): MutableList<PackageInfo> =
    hostPackageManager.getInstalledPackages(flags)

  override fun getInstalledApplications(flags: Int): MutableList<ApplicationInfo> =
    hostPackageManager.getInstalledApplications(flags)

  // --- Standard delegates to Host PackageManager for remaining abstract members ---

  override fun currentToCanonicalPackageNames(packageNames: Array<out String>): Array<String> =
    hostPackageManager.currentToCanonicalPackageNames(packageNames)

  override fun canonicalToCurrentPackageNames(packageNames: Array<out String>): Array<String> =
    hostPackageManager.canonicalToCurrentPackageNames(packageNames)

  override fun getLeanbackLaunchIntentForPackage(packageName: String): Intent? =
    hostPackageManager.getLeanbackLaunchIntentForPackage(packageName)

  override fun getPackageGids(packageName: String): IntArray =
    hostPackageManager.getPackageGids(packageName)

  override fun getPackageGids(packageName: String, flags: Int): IntArray =
    hostPackageManager.getPackageGids(packageName, flags)

  override fun getPackageUid(packageName: String, flags: Int): Int {
    if (isGuestPackage(packageName)) return android.os.Process.myUid()
    return hostPackageManager.getPackageUid(packageName, flags)
  }

  override fun getPermissionInfo(permName: String, flags: Int) =
    hostPackageManager.getPermissionInfo(permName, flags)

  override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int) =
    hostPackageManager.queryPermissionsByGroup(permissionGroup, flags)

  override fun getPermissionGroupInfo(groupName: String, flags: Int) =
    hostPackageManager.getPermissionGroupInfo(groupName, flags)

  override fun getAllPermissionGroups(flags: Int) =
    hostPackageManager.getAllPermissionGroups(flags)

  override fun getActivityInfo(component: ComponentName, flags: Int): ActivityInfo {
    if (isGuestPackage(component.packageName)) {
      return ActivityInfo().apply {
        packageName = guestPackageEntity.packageName
        name = component.className
        applicationInfo = guestApplicationInfo
      }
    }
    return hostPackageManager.getActivityInfo(component, flags)
  }

  override fun getReceiverInfo(component: ComponentName, flags: Int): ActivityInfo {
    if (isGuestPackage(component.packageName)) {
      return ActivityInfo().apply {
        packageName = guestPackageEntity.packageName
        name = component.className
        applicationInfo = guestApplicationInfo
      }
    }
    return hostPackageManager.getReceiverInfo(component, flags)
  }

  override fun getServiceInfo(component: ComponentName, flags: Int): ServiceInfo {
    if (isGuestPackage(component.packageName)) {
      return ServiceInfo().apply {
        packageName = guestPackageEntity.packageName
        name = component.className
        applicationInfo = guestApplicationInfo
      }
    }
    return hostPackageManager.getServiceInfo(component, flags)
  }

  override fun getProviderInfo(component: ComponentName, flags: Int): ProviderInfo {
    if (isGuestPackage(component.packageName)) {
      return ProviderInfo().apply {
        packageName = guestPackageEntity.packageName
        name = component.className
        applicationInfo = guestApplicationInfo
      }
    }
    return hostPackageManager.getProviderInfo(component, flags)
  }

  override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int): MutableList<PackageInfo> =
    hostPackageManager.getPackagesHoldingPermissions(permissions, flags)

  override fun isPermissionRevokedByPolicy(permName: String, packageName: String): Boolean =
    hostPackageManager.isPermissionRevokedByPolicy(permName, packageName)

  override fun addPermission(info: android.content.pm.PermissionInfo): Boolean =
    hostPackageManager.addPermission(info)

  override fun addPermissionAsync(info: android.content.pm.PermissionInfo): Boolean =
    hostPackageManager.addPermissionAsync(info)

  override fun removePermission(permName: String) = hostPackageManager.removePermission(permName)

  override fun checkSignatures(packageName1: String, packageName2: String): Int =
    hostPackageManager.checkSignatures(packageName1, packageName2)

  override fun checkSignatures(uid1: Int, uid2: Int): Int =
    hostPackageManager.checkSignatures(uid1, uid2)

  override fun getPackagesForUid(uid: Int): Array<String>? =
    hostPackageManager.getPackagesForUid(uid)

  override fun getNameForUid(uid: Int): String? =
    hostPackageManager.getNameForUid(uid)

  override fun queryIntentActivityOptions(
    caller: ComponentName?,
    specifics: Array<out Intent>?,
    intent: Intent,
    flags: Int,
  ): MutableList<ResolveInfo> =
    hostPackageManager.queryIntentActivityOptions(caller, specifics, intent, flags)

  override fun queryBroadcastReceivers(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    hostPackageManager.queryBroadcastReceivers(intent, flags)

  override fun resolveService(intent: Intent, flags: Int): ResolveInfo? =
    hostPackageManager.resolveService(intent, flags)

  override fun queryIntentServices(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    hostPackageManager.queryIntentServices(intent, flags)

  override fun queryIntentContentProviders(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    hostPackageManager.queryIntentContentProviders(intent, flags)

  override fun resolveContentProvider(authority: String, flags: Int): ProviderInfo? =
    hostPackageManager.resolveContentProvider(authority, flags)

  override fun queryContentProviders(
    processName: String?,
    uid: Int,
    flags: Int,
  ): MutableList<ProviderInfo> =
    hostPackageManager.queryContentProviders(processName, uid, flags)

  override fun getInstrumentationInfo(className: ComponentName, flags: Int) =
    hostPackageManager.getInstrumentationInfo(className, flags)

  override fun queryInstrumentation(targetPackage: String, flags: Int) =
    hostPackageManager.queryInstrumentation(targetPackage, flags)

  override fun getDrawable(packageName: String, resid: Int, appInfo: ApplicationInfo?): Drawable? {
    if (isGuestPackage(packageName)) {
      return runCatching { guestResources.getDrawable(resid, null) }.getOrNull()
    }
    return hostPackageManager.getDrawable(packageName, resid, appInfo)
  }

  override fun getActivityIcon(activityName: ComponentName): Drawable =
    hostPackageManager.getActivityIcon(activityName)

  override fun getActivityIcon(intent: Intent): Drawable =
    hostPackageManager.getActivityIcon(intent)

  override fun getActivityBanner(activityName: ComponentName): Drawable? =
    hostPackageManager.getActivityBanner(activityName)

  override fun getActivityBanner(intent: Intent): Drawable? =
    hostPackageManager.getActivityBanner(intent)

  override fun getDefaultActivityIcon(): Drawable =
    hostPackageManager.defaultActivityIcon

  override fun getApplicationIcon(info: ApplicationInfo): Drawable =
    hostPackageManager.getApplicationIcon(info)

  override fun getApplicationIcon(packageName: String): Drawable =
    hostPackageManager.getApplicationIcon(packageName)

  override fun getApplicationBanner(info: ApplicationInfo): Drawable? =
    hostPackageManager.getApplicationBanner(info)

  override fun getApplicationBanner(packageName: String): Drawable? =
    hostPackageManager.getApplicationBanner(packageName)

  override fun getActivityLogo(activityName: ComponentName): Drawable? =
    hostPackageManager.getActivityLogo(activityName)

  override fun getActivityLogo(intent: Intent): Drawable? =
    hostPackageManager.getActivityLogo(intent)

  override fun getApplicationLogo(info: ApplicationInfo): Drawable? =
    hostPackageManager.getApplicationLogo(info)

  override fun getApplicationLogo(packageName: String): Drawable? =
    hostPackageManager.getApplicationLogo(packageName)

  override fun getUserBadgedIcon(drawable: Drawable, user: android.os.UserHandle): Drawable =
    hostPackageManager.getUserBadgedIcon(drawable, user)

  override fun getUserBadgedDrawableForDensity(
    drawable: Drawable,
    user: android.os.UserHandle,
    badgeLocation: android.graphics.Rect?,
    badgeDensity: Int,
  ): Drawable =
    hostPackageManager.getUserBadgedDrawableForDensity(drawable, user, badgeLocation, badgeDensity)

  override fun getUserBadgedLabel(label: CharSequence, user: android.os.UserHandle): CharSequence =
    hostPackageManager.getUserBadgedLabel(label, user)

  override fun getText(packageName: String, resid: Int, appInfo: ApplicationInfo?): CharSequence? {
    if (isGuestPackage(packageName)) {
      return runCatching { guestResources.getText(resid) }.getOrNull()
    }
    return hostPackageManager.getText(packageName, resid, appInfo)
  }

  override fun getXml(packageName: String, resid: Int, appInfo: ApplicationInfo?) =
    if (isGuestPackage(packageName)) {
      runCatching { guestResources.getXml(resid) }.getOrNull()
    } else {
      hostPackageManager.getXml(packageName, resid, appInfo)
    }

  override fun getResourcesForActivity(activityName: ComponentName): Resources {
    if (isGuestPackage(activityName.packageName)) return guestResources
    return hostPackageManager.getResourcesForActivity(activityName)
  }

  override fun getSystemSharedLibraryNames(): Array<String>? =
    hostPackageManager.systemSharedLibraryNames

  override fun getSharedLibraries(flags: Int) =
    hostPackageManager.getSharedLibraries(flags)

  override fun getChangedPackages(sequenceNumber: Int) =
    hostPackageManager.getChangedPackages(sequenceNumber)

  override fun getSystemAvailableFeatures() =
    hostPackageManager.systemAvailableFeatures

  override fun hasSystemFeature(featureName: String): Boolean =
    hostPackageManager.hasSystemFeature(featureName)

  override fun hasSystemFeature(featureName: String, version: Int): Boolean =
    hostPackageManager.hasSystemFeature(featureName, version)

  override fun getPackageInstaller() = hostPackageManager.packageInstaller

  override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) =
    hostPackageManager.setApplicationCategoryHint(packageName, categoryHint)

  override fun isInstantApp(): Boolean = false

  override fun isInstantApp(packageName: String): Boolean = false

  override fun getInstantAppCookieMaxBytes(): Int = hostPackageManager.instantAppCookieMaxBytes

  override fun getInstantAppCookie(): ByteArray = hostPackageManager.instantAppCookie

  override fun clearInstantAppCookie() = hostPackageManager.clearInstantAppCookie()

  override fun updateInstantAppCookie(cookie: ByteArray?) =
    hostPackageManager.updateInstantAppCookie(cookie)

  override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) = Unit

  override fun getComponentEnabledSetting(componentName: ComponentName): Int =
    COMPONENT_ENABLED_STATE_DEFAULT

  override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit

  override fun getApplicationEnabledSetting(packageName: String): Int =
    COMPONENT_ENABLED_STATE_DEFAULT

  override fun isSafeMode(): Boolean = hostPackageManager.isSafeMode

  override fun setMimeGroup(mimeGroup: String, mimeTypes: MutableSet<String>) =
    hostPackageManager.setMimeGroup(mimeGroup, mimeTypes)

  override fun getMimeGroup(mimeGroup: String): MutableSet<String> =
    hostPackageManager.getMimeGroup(mimeGroup)

  override fun getProperty(propertyName: String, packageName: String) =
    hostPackageManager.getProperty(propertyName, packageName)

  override fun getProperty(propertyName: String, component: ComponentName) =
    hostPackageManager.getProperty(propertyName, component)

  override fun addPackageToPreferred(packageName: String) = Unit

  override fun removePackageFromPreferred(packageName: String) = Unit

  override fun getPreferredPackages(flags: Int): MutableList<PackageInfo> = mutableListOf()

  override fun addPreferredActivity(
    filter: android.content.IntentFilter,
    match: Int,
    set: Array<out ComponentName>?,
    activity: ComponentName,
  ) = Unit

  override fun clearPackagePreferredActivities(packageName: String) = Unit

  override fun getPreferredActivities(
    outFilters: MutableList<android.content.IntentFilter>,
    outActivities: MutableList<ComponentName>,
    packageName: String?,
  ): Int = 0

  override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) = Unit

  override fun getInstallerPackageName(packageName: String): String? =
    if (isGuestPackage(packageName)) "com.jvirtu.virtual" else hostPackageManager.getInstallerPackageName(packageName)

  override fun verifyPendingInstall(id: Int, verificationCode: Int) = Unit

  override fun extendVerificationTimeout(id: Int, verificationCodeAtTimeout: Int, millisecondsToDelay: Long) = Unit

  override fun canRequestPackageInstalls(): Boolean = false

  override fun getSuspendedPackageAppExtras(): android.os.Bundle? = null

  override fun isDeviceUpgrading(): Boolean = false

  override fun hasSigningCertificate(packageName: String, certificate: ByteArray, type: Int): Boolean =
    hostPackageManager.hasSigningCertificate(packageName, certificate, type)

  override fun hasSigningCertificate(uid: Int, certificate: ByteArray, type: Int): Boolean =
    hostPackageManager.hasSigningCertificate(uid, certificate, type)
}
