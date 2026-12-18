package com.example.core.virtual

import java.io.File

/**
 * Deterministic DualSpace-compatible directory path mapper for JVirtu (com.jvirtu.virtual).
 *
 * Internal root: <appDataDir>/virtual/
 *   - GMS & GSF (com.google.android.gms, com.google.android.gsf) live strictly inside internal root.
 * External root: <sdcard/Android/data/com.jvirtu.virtual/files/virtual/>
 *   - Cloned app external files (Android/data/<pkg>) are isolated per slot (<userId>/<pkg>).
 */
class VirtualPaths(
    private val internalAppDataDir: File,
    private val externalAppVirtualRoot: File,
) {
    val virtualRoot: File get() = File(internalAppDataDir, "virtual")
    val dataRoot: File get() = File(virtualRoot, "data")
    val appRoot: File get() = File(dataRoot, "app")
    val appSystemDir: File get() = File(appRoot, "system")
    val appSystemSyncDir: File get() = File(appSystemDir, "sync")

    val systemRoot: File get() = File(dataRoot, "system")
    val systemUsersDir: File get() = File(systemRoot, "users")

    val userRoot: File get() = File(dataRoot, "user")
    val userDeRoot: File get() = File(dataRoot, "user_de")

    val frameworkDir: File get() = File(virtualRoot, "framework")
    val frameworkLocationProviderDir: File get() = File(frameworkDir, "com.android.location.provider")
    val optDir: File get() = File(virtualRoot, "opt")

    val externalRoot: File get() = externalAppVirtualRoot

    fun appPackageDir(packageName: String): File = File(appRoot, packageName)
    fun appLibDir(packageName: String): File = File(appPackageDir(packageName), "lib")
    fun appPackageIni(packageName: String): File = File(appPackageDir(packageName), "package.ini")
    fun appSignatureIni(packageName: String): File = File(appPackageDir(packageName), "signature.ini")

    fun userDir(userId: Int): File = File(userRoot, userId.toString())
    fun userSystemDir(userId: Int): File = File(userDir(userId), "system")
    fun userSettingsIni(userId: Int): File = File(userSystemDir(userId), "settings.ini")
    fun userWifiMacFile(userId: Int): File = File(userSystemDir(userId), "wifiMacAddress")
    fun userDeviceIdentityIni(userId: Int): File = File(userSystemDir(userId), "device-identity.ini")
    fun userGservicesIni(userId: Int): File = File(File(userDeAppDataDir(userId, GSF_PACKAGE), "files"), "gservices.ini")

    fun userAppDataDir(userId: Int, packageName: String): File = File(userDir(userId), packageName)
    fun userDeDir(userId: Int): File = File(userDeRoot, userId.toString())
    fun userDeAppDataDir(userId: Int, packageName: String): File = File(userDeDir(userId), packageName)

    fun systemUserDir(userId: Int): File = File(systemUsersDir, userId.toString())
    fun systemUserXml(userId: Int): File = File(systemUsersDir, "$userId.xml")
    val userListXml: File get() = File(systemUsersDir, "userlist.xml")

    val packagesIni: File get() = File(appSystemDir, "packages.ini")
    val uidListIni: File get() = File(appSystemDir, "uid-list.ini")
    val uidListBakIni: File get() = File(appSystemDir, "uid-list.ini.bak")
    val configsIni: File get() = File(appSystemDir, "configs.ini")
    val deviceConfigIni: File get() = File(appSystemDir, "device-config.ini")
    val jobListIni: File get() = File(appSystemDir, "job-list.ini")
    val notificationListIni: File get() = File(appSystemDir, "notification-list.ini")
    val virtualLocIni: File get() = File(appSystemDir, "virtual-loc.ini")
    val syncAccountsXml: File get() = File(appSystemSyncDir, "accounts.xml")
    val syncPendingXml: File get() = File(appSystemSyncDir, "pending.xml")

    /**
     * Isolated per-slot external storage directory for cloned third-party apps.
     * Never used for GMS or GSF, which remain strictly inside internal data.
     */
    fun externalSlotDir(userId: Int): File = File(externalRoot, userId.toString())

    fun externalAppDataDir(userId: Int, packageName: String): File {
        require(!isProtectedGoogleCore(packageName)) {
            "Protected Google core package ($packageName) must never be placed in external storage."
        }
        return File(externalSlotDir(userId), packageName)
    }

    companion object {
        const val GMS_PACKAGE = "com.google.android.gms"
        const val GSF_PACKAGE = "com.google.android.gsf"

        fun isProtectedGoogleCore(packageName: String): Boolean =
            packageName == GMS_PACKAGE || packageName == GSF_PACKAGE
    }
}
