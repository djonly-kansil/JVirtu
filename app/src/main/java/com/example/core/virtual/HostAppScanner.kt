package com.example.core.virtual

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import com.example.core.model.InstalledHostApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

class HostAppScanner(private val context: Context) {

    private val packageManager: PackageManager = context.packageManager
    private val iconCache = ConcurrentHashMap<String, Drawable>()

    suspend fun scanInstalledApps(): List<InstalledHostApp> = withContext(Dispatchers.IO) {
        val packages = getInstalledPackagesCompat()
        val selfPkg = context.packageName

        packages.mapNotNull { pkgInfo ->
            val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
            val pkgName = pkgInfo.packageName
            if (pkgName == selfPkg) return@mapNotNull null

            val isGmsOrGsf = VirtualPaths.isProtectedGoogleCore(pkgName)
            val hasLauncherIntent = packageManager.getLaunchIntentForPackage(pkgName) != null
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

            // Include all user-installed apps, launchable apps, and Google Core (GMS/GSF)
            if (isSystem && !hasLauncherIntent && !isGmsOrGsf) {
                return@mapNotNull null
            }

            toInstalledHostApp(pkgInfo, appInfo, isSystem, isGmsOrGsf)
        }.sortedWith(
            compareByDescending<InstalledHostApp> { it.isGmsOrGsf }
                .thenBy { it.isSystemApp }
                .thenBy { it.appName.lowercase() },
        )
    }

    suspend fun scanHostGoogleCore(): Pair<InstalledHostApp?, InstalledHostApp?> =
        withContext(Dispatchers.IO) {
            val gms = querySinglePackage(VirtualPaths.GMS_PACKAGE)
            val gsf = querySinglePackage(VirtualPaths.GSF_PACKAGE)
            gms to gsf
        }

    fun loadAppIcon(packageName: String): Drawable? {
        iconCache[packageName]?.let { return it }
        return runCatching {
            val drawable = packageManager.getApplicationIcon(packageName)
            iconCache[packageName] = drawable
            drawable
        }.getOrNull()
    }

    fun inspectApkAbis(
        apkPath: String,
        nativeLibDir: String?,
        splitApkPaths: List<String> = emptyList(),
    ): List<String> {
        val abis = linkedSetOf<String>()
        val candidateApks = (listOf(apkPath) + splitApkPaths).filter { it.isNotBlank() }
        candidateApks.forEach { path ->
            val file = File(path)
            if (!file.exists()) return@forEach
            runCatching {
                ZipFile(file).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (name.startsWith("lib/") && name.count { it == '/' } >= 2) {
                            val abi = name.removePrefix("lib/").substringBefore('/')
                            if (abi.isNotBlank()) abis.add(abi)
                        }
                    }
                }
            }
        }
        if (abis.isEmpty()) {
            inferAbiFromNativeDir(nativeLibDir)?.let { abis.add(it) }
        }
        if (abis.isEmpty()) {
            abis.addAll(Build.SUPPORTED_ABIS.filter { it == "arm64-v8a" || it == "armeabi-v7a" })
        }
        return abis.toList()
    }

    private fun querySinglePackage(packageName: String): InstalledHostApp? {
        return runCatching {
            val pkgInfo = getPackageInfoCompat(packageName) ?: return null
            val appInfo = pkgInfo.applicationInfo ?: return null
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            toInstalledHostApp(
                pkgInfo = pkgInfo,
                appInfo = appInfo,
                isSystem = isSystem,
                isGmsOrGsf = VirtualPaths.isProtectedGoogleCore(packageName),
            )
        }.getOrNull()
    }

    private fun toInstalledHostApp(
        pkgInfo: PackageInfo,
        appInfo: ApplicationInfo,
        isSystem: Boolean,
        isGmsOrGsf: Boolean,
    ): InstalledHostApp {
        val label = runCatching { appInfo.loadLabel(packageManager).toString() }
            .getOrDefault(pkgInfo.packageName)
            .ifBlank { pkgInfo.packageName }
        val apkPath = appInfo.sourceDir.orEmpty()
        val splitPaths = appInfo.splitSourceDirs?.filter { !it.isNullOrBlank() }.orEmpty()
        val nativeDir = appInfo.nativeLibraryDir
        val abis = if (isGmsOrGsf || splitPaths.isNotEmpty()) {
            inspectApkAbis(apkPath, nativeDir, splitPaths)
        } else {
            listOfNotNull(inferAbiFromNativeDir(nativeDir))
                .ifEmpty { listOf("arm64-v8a", "armeabi-v7a") }
        }

        return InstalledHostApp(
            packageName = pkgInfo.packageName,
            appName = label,
            versionName = pkgInfo.versionName ?: "1.0",
            versionCode = getVersionCodeCompat(pkgInfo),
            apkPath = apkPath,
            nativeLibDir = nativeDir,
            supportedAbis = abis,
            isSystemApp = isSystem,
            isGmsOrGsf = isGmsOrGsf,
            signatureSha256 = extractSignatureSha256(pkgInfo),
            splitApkPaths = splitPaths,
        )
    }

    private fun inferAbiFromNativeDir(nativeLibDir: String?): String? {
        if (nativeLibDir.isNullOrBlank()) return null
        val tail = File(nativeLibDir).name
        return when (tail) {
            "arm64", "arm64-v8a" -> "arm64-v8a"
            "arm", "armeabi-v7a" -> "armeabi-v7a"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> null
        }
    }

    private fun getInstalledPackagesCompat(): List<PackageInfo> {
        val flags = signatureFlags()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledPackages(flags)
        }
    }

    private fun getPackageInfoCompat(packageName: String): PackageInfo? {
        val flags = signatureFlags()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, flags)
        }
    }

    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun getVersionCodeCompat(pkgInfo: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }

    private fun extractSignatureSha256(pkgInfo: PackageInfo): String {
        val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures?.firstOrNull()?.toByteArray()
        } ?: return "unsigned"

        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
