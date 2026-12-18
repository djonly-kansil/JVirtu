package com.example.compat

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ChangedPackages
import android.content.pm.FeatureInfo
import android.content.pm.InstrumentationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.PermissionGroupInfo
import android.content.pm.PermissionInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.pm.SharedLibraryInfo
import android.content.pm.VersionedPackage
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.UserHandle
import androidx.annotation.RequiresApi
import com.example.runtime.GuestRuntimeSession

/**
 * DualSpace-style PackageManager proxy exposed by VirtualGuestContext.getPackageManager().
 * Guest apps calling standard Android PackageManager APIs receive their authentic verified
 * certificates, SigningInfo, ApplicationInfo, and component metadata without touching OS PM.
 */
@Suppress("DEPRECATION")
class VirtualGuestPackageManager(
  private val base: PackageManager,
  private val facade: VirtualPackageManagerFacade,
  private val session: GuestRuntimeSession? = null,
) : PackageManager() {

  private val currentGuestPkg: String?
    get() = session?.packageRecord?.packageName

  override fun getPackageInfo(packageName: String, flags: Int): PackageInfo {
    if (facade.isManagedOrVirtualPackage(packageName)) {
      return facade.getPackageInfo(packageName, flags.toLong(), session)
        ?: throw NameNotFoundException(packageName)
    }
    return base.getPackageInfo(packageName, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getPackageInfo(packageName: String, flags: PackageInfoFlags): PackageInfo {
    if (facade.isManagedOrVirtualPackage(packageName)) {
      return facade.getPackageInfo(packageName, flags.value, session)
        ?: throw NameNotFoundException(packageName)
    }
    return base.getPackageInfo(packageName, flags)
  }

  @RequiresApi(Build.VERSION_CODES.O)
  override fun getPackageInfo(versionedPackage: VersionedPackage, flags: Int): PackageInfo {
    if (facade.isManagedOrVirtualPackage(versionedPackage.packageName)) {
      return facade.getPackageInfo(versionedPackage.packageName, flags.toLong(), session)
        ?: throw NameNotFoundException(versionedPackage.packageName)
    }
    return base.getPackageInfo(versionedPackage, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getPackageInfo(
    versionedPackage: VersionedPackage,
    flags: PackageInfoFlags,
  ): PackageInfo {
    if (facade.isManagedOrVirtualPackage(versionedPackage.packageName)) {
      return facade.getPackageInfo(versionedPackage.packageName, flags.value, session)
        ?: throw NameNotFoundException(versionedPackage.packageName)
    }
    return base.getPackageInfo(versionedPackage, flags)
  }

  override fun getApplicationInfo(packageName: String, flags: Int): ApplicationInfo {
    if (facade.isManagedOrVirtualPackage(packageName)) {
      return facade.getApplicationInfo(packageName, session, flags.toLong())
        ?: throw NameNotFoundException(packageName)
    }
    return base.getApplicationInfo(packageName, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getApplicationInfo(
    packageName: String,
    flags: ApplicationInfoFlags,
  ): ApplicationInfo {
    if (facade.isManagedOrVirtualPackage(packageName)) {
      return facade.getApplicationInfo(packageName, session, flags.value)
        ?: throw NameNotFoundException(packageName)
    }
    return base.getApplicationInfo(packageName, flags)
  }

  override fun checkSignatures(packageName1: String, packageName2: String): Int {
    if (facade.getVirtualPackage(packageName1) != null || facade.getVirtualPackage(packageName2) != null) {
      return facade.checkSignatures(packageName1, packageName2)
    }
    return base.checkSignatures(packageName1, packageName2)
  }

  override fun checkSignatures(uid1: Int, uid2: Int): Int = base.checkSignatures(uid1, uid2)

  override fun hasSigningCertificate(
    packageName: String,
    certificate: ByteArray,
    type: Int,
  ): Boolean {
    if (facade.getVirtualPackage(packageName) != null) {
      return facade.hasSigningCertificate(packageName, certificate, type)
    }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      base.hasSigningCertificate(packageName, certificate, type)
    } else {
      false
    }
  }

  override fun hasSigningCertificate(uid: Int, certificate: ByteArray, type: Int): Boolean {
    val guestPkg = currentGuestPkg
    if (guestPkg != null && android.os.Process.myUid() == uid && facade.getVirtualPackage(guestPkg) != null) {
      return facade.hasSigningCertificate(guestPkg, certificate, type)
    }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      base.hasSigningCertificate(uid, certificate, type)
    } else {
      false
    }
  }

  override fun getResourcesForApplication(app: ApplicationInfo): Resources {
    if (facade.isManagedOrVirtualPackage(app.packageName)) {
      return facade.getResourcesForApplication(app.packageName, session)
        ?: base.getResourcesForApplication(app)
    }
    return base.getResourcesForApplication(app)
  }

  override fun getResourcesForApplication(packageName: String): Resources {
    if (facade.isManagedOrVirtualPackage(packageName)) {
      return facade.getResourcesForApplication(packageName, session)
        ?: throw NameNotFoundException(packageName)
    }
    return base.getResourcesForApplication(packageName)
  }

  override fun getLaunchIntentForPackage(packageName: String): Intent? =
    facade.getLaunchIntentForPackage(packageName)

  override fun resolveActivity(intent: Intent, flags: Int): ResolveInfo? =
    facade.resolveActivity(intent) ?: base.resolveActivity(intent, flags)

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun resolveActivity(intent: Intent, flags: ResolveInfoFlags): ResolveInfo? =
    facade.resolveActivity(intent) ?: base.resolveActivity(intent, flags)

  override fun queryIntentActivities(intent: Intent, flags: Int): MutableList<ResolveInfo> {
    val virtual = facade.queryIntentActivities(intent)
    if (virtual.isNotEmpty()) return virtual.toMutableList()
    return base.queryIntentActivities(intent, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun queryIntentActivities(
    intent: Intent,
    flags: ResolveInfoFlags,
  ): MutableList<ResolveInfo> {
    val virtual = facade.queryIntentActivities(intent)
    if (virtual.isNotEmpty()) return virtual.toMutableList()
    return base.queryIntentActivities(intent, flags)
  }

  override fun getApplicationLabel(info: ApplicationInfo): CharSequence {
    facade.getVirtualPackage(info.packageName)?.let { return it.label }
    return base.getApplicationLabel(info)
  }

  override fun checkPermission(permName: String, packageName: String): Int {
    val instId = session?.instanceId
    if (instId != null && packageName == currentGuestPkg) {
      return facade.checkPermission(permName, instId)
    }
    return base.checkPermission(permName, packageName)
  }

  override fun currentToCanonicalPackageNames(packageNames: Array<out String>): Array<String> =
    base.currentToCanonicalPackageNames(packageNames)

  override fun canonicalToCurrentPackageNames(packageNames: Array<out String>): Array<String> =
    base.canonicalToCurrentPackageNames(packageNames)

  override fun getLeanbackLaunchIntentForPackage(packageName: String): Intent? =
    base.getLeanbackLaunchIntentForPackage(packageName)

  override fun getPackageGids(packageName: String): IntArray = base.getPackageGids(packageName)

  override fun getPackageGids(packageName: String, flags: Int): IntArray =
    base.getPackageGids(packageName, flags)

  override fun getPackageUid(packageName: String, flags: Int): Int =
    if (facade.getVirtualPackage(packageName) != null) android.os.Process.myUid()
    else base.getPackageUid(packageName, flags)

  override fun getPermissionInfo(permName: String, flags: Int): PermissionInfo =
    base.getPermissionInfo(permName, flags)

  override fun queryPermissionsByGroup(
    permissionGroup: String?,
    flags: Int,
  ): MutableList<PermissionInfo> = base.queryPermissionsByGroup(permissionGroup, flags)

  override fun getPermissionGroupInfo(groupName: String, flags: Int): PermissionGroupInfo =
    base.getPermissionGroupInfo(groupName, flags)

  override fun getAllPermissionGroups(flags: Int): MutableList<PermissionGroupInfo> =
    base.getAllPermissionGroups(flags)

  override fun getActivityInfo(component: ComponentName, flags: Int): ActivityInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getActivityInfo(component, session, flags.toLong())
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getActivityInfo(component, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getActivityInfo(component: ComponentName, flags: ComponentInfoFlags): ActivityInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getActivityInfo(component, session, flags.value)
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getActivityInfo(component, flags)
  }

  override fun getReceiverInfo(component: ComponentName, flags: Int): ActivityInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getReceiverInfo(component, session, flags.toLong())
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getReceiverInfo(component, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getReceiverInfo(component: ComponentName, flags: ComponentInfoFlags): ActivityInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getReceiverInfo(component, session, flags.value)
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getReceiverInfo(component, flags)
  }

  override fun getServiceInfo(component: ComponentName, flags: Int): ServiceInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getServiceInfo(component, session, flags.toLong())
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getServiceInfo(component, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getServiceInfo(component: ComponentName, flags: ComponentInfoFlags): ServiceInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getServiceInfo(component, session, flags.value)
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getServiceInfo(component, flags)
  }

  override fun getProviderInfo(component: ComponentName, flags: Int): ProviderInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getProviderInfo(component, session, flags.toLong())
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getProviderInfo(component, flags)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getProviderInfo(component: ComponentName, flags: ComponentInfoFlags): ProviderInfo {
    if (facade.isManagedOrVirtualPackage(component.packageName)) {
      return facade.getProviderInfo(component, session, flags.value)
        ?: throw NameNotFoundException(component.flattenToShortString())
    }
    return base.getProviderInfo(component, flags)
  }

  override fun getInstalledPackages(flags: Int): MutableList<PackageInfo> {
    val list = base.getInstalledPackages(flags).toMutableList()
    facade.getInstalledVirtualPackages().forEach { pkg ->
      facade.getPackageInfo(pkg.packageName, flags.toLong())?.let { vInfo ->
        if (list.none { it.packageName == vInfo.packageName }) list.add(0, vInfo)
      }
    }
    return list
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun getInstalledPackages(flags: PackageInfoFlags): MutableList<PackageInfo> {
    val list = base.getInstalledPackages(flags).toMutableList()
    facade.getInstalledVirtualPackages().forEach { pkg ->
      facade.getPackageInfo(pkg.packageName, flags.value)?.let { vInfo ->
        if (list.none { it.packageName == vInfo.packageName }) list.add(0, vInfo)
      }
    }
    return list
  }

  override fun getPackagesHoldingPermissions(
    permissions: Array<out String>,
    flags: Int,
  ): MutableList<PackageInfo> = base.getPackagesHoldingPermissions(permissions, flags)

  override fun isPermissionRevokedByPolicy(permName: String, packageName: String): Boolean =
    base.isPermissionRevokedByPolicy(permName, packageName)

  override fun addPermission(info: PermissionInfo): Boolean = base.addPermission(info)

  override fun addPermissionAsync(info: PermissionInfo): Boolean = base.addPermissionAsync(info)

  override fun removePermission(permName: String) = base.removePermission(permName)

  override fun getPackagesForUid(uid: Int): Array<String>? {
    val guestPkg = currentGuestPkg
    if (guestPkg != null && uid == android.os.Process.myUid()) {
      return arrayOf(guestPkg)
    }
    return base.getPackagesForUid(uid)
  }

  override fun getNameForUid(uid: Int): String? =
    if (uid == android.os.Process.myUid() && currentGuestPkg != null) currentGuestPkg
    else base.getNameForUid(uid)

  override fun getInstalledApplications(flags: Int): MutableList<ApplicationInfo> =
    base.getInstalledApplications(flags)

  override fun isInstantApp(): Boolean = base.isInstantApp

  override fun isInstantApp(packageName: String): Boolean =
    if (facade.getVirtualPackage(packageName) != null) false else base.isInstantApp(packageName)

  override fun getInstantAppCookieMaxBytes(): Int = base.instantAppCookieMaxBytes

  override fun getInstantAppCookie(): ByteArray = base.instantAppCookie

  override fun clearInstantAppCookie() = base.clearInstantAppCookie()

  override fun updateInstantAppCookie(cookie: ByteArray?) = base.updateInstantAppCookie(cookie)

  override fun getSystemSharedLibraryNames(): Array<String>? = base.systemSharedLibraryNames

  @RequiresApi(Build.VERSION_CODES.O)
  override fun getSharedLibraries(flags: Int): MutableList<SharedLibraryInfo> =
    base.getSharedLibraries(flags)

  @RequiresApi(Build.VERSION_CODES.O)
  override fun getChangedPackages(sequenceNumber: Int): ChangedPackages? =
    base.getChangedPackages(sequenceNumber)

  override fun getSystemAvailableFeatures(): Array<FeatureInfo> = base.systemAvailableFeatures

  override fun hasSystemFeature(featureName: String): Boolean = base.hasSystemFeature(featureName)

  override fun hasSystemFeature(featureName: String, version: Int): Boolean =
    base.hasSystemFeature(featureName, version)

  override fun queryIntentActivityOptions(
    caller: ComponentName?,
    specifics: Array<out Intent>?,
    intent: Intent,
    flags: Int,
  ): MutableList<ResolveInfo> = base.queryIntentActivityOptions(caller, specifics, intent, flags)

  override fun queryBroadcastReceivers(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    base.queryBroadcastReceivers(intent, flags)

  override fun resolveService(intent: Intent, flags: Int): ResolveInfo? =
    base.resolveService(intent, flags)

  override fun queryIntentServices(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    base.queryIntentServices(intent, flags)

  override fun queryIntentContentProviders(intent: Intent, flags: Int): MutableList<ResolveInfo> =
    base.queryIntentContentProviders(intent, flags)

  override fun resolveContentProvider(authority: String, flags: Int): ProviderInfo? =
    facade.resolveContentProvider(authority, session, flags.toLong())

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  override fun resolveContentProvider(authority: String, flags: ComponentInfoFlags): ProviderInfo? =
    facade.resolveContentProvider(authority, session, flags.value)

  override fun queryContentProviders(
    processName: String?,
    uid: Int,
    flags: Int,
  ): MutableList<ProviderInfo> = base.queryContentProviders(processName, uid, flags)

  override fun getInstrumentationInfo(className: ComponentName, flags: Int): InstrumentationInfo =
    base.getInstrumentationInfo(className, flags)

  override fun queryInstrumentation(
    targetPackage: String,
    flags: Int,
  ): MutableList<InstrumentationInfo> = base.queryInstrumentation(targetPackage, flags)

  override fun getDrawable(
    packageName: String,
    resid: Int,
    appInfo: ApplicationInfo?,
  ): Drawable? {
    if (resid != 0 && facade.isManagedOrVirtualPackage(packageName)) {
      val res = facade.getResourcesForApplication(packageName, session)
      if (res != null) {
        return runCatching {
          androidx.core.content.res.ResourcesCompat.getDrawable(res, resid, null)
        }.getOrNull()
      }
    }
    return runCatching { base.getDrawable(packageName, resid, appInfo) }.getOrNull()
  }

  override fun getActivityIcon(activityName: ComponentName): Drawable =
    base.getActivityIcon(activityName)

  override fun getActivityIcon(intent: Intent): Drawable = base.getActivityIcon(intent)

  override fun getActivityBanner(activityName: ComponentName): Drawable? =
    base.getActivityBanner(activityName)

  override fun getActivityBanner(intent: Intent): Drawable? = base.getActivityBanner(intent)

  override fun getDefaultActivityIcon(): Drawable = base.defaultActivityIcon

  override fun getApplicationIcon(info: ApplicationInfo): Drawable = base.getApplicationIcon(info)

  override fun getApplicationIcon(packageName: String): Drawable =
    base.getApplicationIcon(packageName)

  override fun getApplicationBanner(info: ApplicationInfo): Drawable? =
    base.getApplicationBanner(info)

  override fun getApplicationBanner(packageName: String): Drawable? =
    base.getApplicationBanner(packageName)

  override fun getActivityLogo(activityName: ComponentName): Drawable? =
    base.getActivityLogo(activityName)

  override fun getActivityLogo(intent: Intent): Drawable? = base.getActivityLogo(intent)

  override fun getApplicationLogo(info: ApplicationInfo): Drawable? = base.getApplicationLogo(info)

  override fun getApplicationLogo(packageName: String): Drawable? =
    base.getApplicationLogo(packageName)

  override fun getUserBadgedIcon(drawable: Drawable, user: UserHandle): Drawable =
    base.getUserBadgedIcon(drawable, user)

  override fun getUserBadgedDrawableForDensity(
    drawable: Drawable,
    user: UserHandle,
    badgeLocation: Rect?,
    badgeDensity: Int,
  ): Drawable = base.getUserBadgedDrawableForDensity(drawable, user, badgeLocation, badgeDensity)

  override fun getUserBadgedLabel(label: CharSequence, user: UserHandle): CharSequence =
    base.getUserBadgedLabel(label, user)

  override fun getText(
    packageName: String,
    resid: Int,
    appInfo: ApplicationInfo?,
  ): CharSequence? {
    if (resid != 0 && facade.isManagedOrVirtualPackage(packageName)) {
      val res = facade.getResourcesForApplication(packageName, session)
      if (res != null) {
        return runCatching { res.getText(resid) }.getOrNull()
      }
    }
    return runCatching { base.getText(packageName, resid, appInfo) }.getOrNull()
  }

  override fun getXml(
    packageName: String,
    resid: Int,
    appInfo: ApplicationInfo?,
  ): XmlResourceParser? {
    if (resid != 0 && facade.isManagedOrVirtualPackage(packageName)) {
      val res = facade.getResourcesForApplication(packageName, session)
      if (res != null) {
        return runCatching { res.getXml(resid) }.getOrNull()
      }
    }
    return runCatching { base.getXml(packageName, resid, appInfo) }.getOrNull()
  }

  override fun getResourcesForActivity(activityName: ComponentName): Resources {
    if (facade.isManagedOrVirtualPackage(activityName.packageName)) {
      return facade.getResourcesForApplication(activityName.packageName, session)
        ?: throw NameNotFoundException(activityName.packageName)
    }
    return base.getResourcesForActivity(activityName)
  }

  override fun getInstallerPackageName(packageName: String): String? =
    if (facade.getVirtualPackage(packageName) != null) "com.android.vending"
    else base.getInstallerPackageName(packageName)

  override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) =
    base.setInstallerPackageName(targetPackage, installerPackageName)

  override fun addPackageToPreferred(packageName: String) = base.addPackageToPreferred(packageName)

  override fun removePackageFromPreferred(packageName: String) =
    base.removePackageFromPreferred(packageName)

  override fun getPreferredPackages(flags: Int): MutableList<PackageInfo> =
    base.getPreferredPackages(flags)

  override fun addPreferredActivity(
    filter: IntentFilter,
    match: Int,
    set: Array<out ComponentName>?,
    activity: ComponentName,
  ) = base.addPreferredActivity(filter, match, set, activity)

  override fun clearPackagePreferredActivities(packageName: String) =
    base.clearPackagePreferredActivities(packageName)

  override fun getPreferredActivities(
    outFilters: MutableList<IntentFilter>,
    outActivities: MutableList<ComponentName>,
    packageName: String?,
  ): Int = base.getPreferredActivities(outFilters, outActivities, packageName)

  override fun setComponentEnabledSetting(
    componentName: ComponentName,
    newState: Int,
    flags: Int,
  ) = base.setComponentEnabledSetting(componentName, newState, flags)

  override fun getComponentEnabledSetting(componentName: ComponentName): Int =
    base.getComponentEnabledSetting(componentName)

  override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) =
    base.setApplicationEnabledSetting(packageName, newState, flags)

  override fun getApplicationEnabledSetting(packageName: String): Int =
    base.getApplicationEnabledSetting(packageName)

  override fun isSafeMode(): Boolean = base.isSafeMode

  @RequiresApi(Build.VERSION_CODES.O)
  override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) =
    base.setApplicationCategoryHint(packageName, categoryHint)

  override fun getPackageInstaller(): PackageInstaller = base.packageInstaller

  @RequiresApi(Build.VERSION_CODES.O)
  override fun canRequestPackageInstalls(): Boolean = base.canRequestPackageInstalls()

  override fun verifyPendingInstall(id: Int, verificationCode: Int) =
    base.verifyPendingInstall(id, verificationCode)

  override fun extendVerificationTimeout(
    id: Int,
    verificationCodeAtTimeout: Int,
    millisecondsToDelay: Long,
  ) = base.extendVerificationTimeout(id, verificationCodeAtTimeout, millisecondsToDelay)
}
