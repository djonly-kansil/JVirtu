package com.example.engine

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

data class ApkBundleInspection(
    val packageName: String,
    val label: String,
    val versionName: String,
    val minSdk: Int,
    val targetSdk: Int,
    val icon: ImageBitmap?,
    val baseApkFile: File,
    val splitApkFiles: List<File>,
    val isSplitBundle: Boolean,
    val detectedAbis: List<String>,
    val compatibleAbi: String,
    val extractedLibsByAbi: Map<String, List<File>>,
    val signingSha256: String,
    val hasGmsDependency: Boolean,
    val requestedPermissions: List<String>,
    val missingHostPermissions: List<String>,
    val activityCount: Int,
    val serviceCount: Int,
    val receiverCount: Int,
    val providerCount: Int,
    val totalSizeBytes: Long,
    val cleanupTempDir: File?
) {
    val componentSummary: String
        get() = "A:$activityCount S:$serviceCount R:$receiverCount P:$providerCount"
}

object ApkBundleAnalyzer {

    private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    suspend fun inspectFromUris(
        context: Context,
        uris: List<Uri>
    ): ApkBundleInspection? = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext null
        val sessionDir = File(context.cacheDir, "apk_bundle_${System.currentTimeMillis()}").apply { mkdirs() }

        val collectedApks = mutableListOf<File>()
        uris.forEachIndexed { index, uri ->
            val copied = copyUriToFile(context, uri, sessionDir, "input_$index") ?: return@forEachIndexed
            if (isZipArchive(copied) && !hasAndroidManifestEntry(copied)) {
                // Treat as .apks / .xapk / .zip split bundle containing inner .apk files
                extractApksFromBundleZip(copied, sessionDir) { innerApk ->
                    collectedApks.add(innerApk)
                }
                copied.delete()
            } else {
                collectedApks.add(copied)
            }
        }

        if (collectedApks.isEmpty()) {
            sessionDir.deleteRecursively()
            return@withContext null
        }

        val inspection = inspectApkFileList(context, collectedApks, sessionDir)
        if (inspection == null) {
            sessionDir.deleteRecursively()
        }
        inspection
    }

    suspend fun inspectInstalledPackage(
        context: Context,
        packageName: String
    ): ApkBundleInspection? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val flags = archivePackageFlags()
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }
        }.getOrNull() ?: return@withContext null

        val appInfo = pkgInfo.applicationInfo ?: return@withContext null
        val baseFile = File(appInfo.sourceDir ?: return@withContext null)
        if (!baseFile.exists()) return@withContext null
        val splitFiles = appInfo.splitSourceDirs?.mapNotNull { path ->
            File(path).takeIf { it.exists() }
        }.orEmpty()

        val tempDir = File(context.cacheDir, "host_inspect_${System.currentTimeMillis()}").apply { mkdirs() }
        buildInspection(
            context = context,
            pkgInfo = pkgInfo,
            baseApk = baseFile,
            splitApks = splitFiles,
            extractLibsTempDir = tempDir,
            cleanupDir = tempDir
        )
    }

    fun inspectApkFileList(
        context: Context,
        apkFiles: List<File>,
        workingDir: File
    ): ApkBundleInspection? {
        val pm = context.packageManager
        val flags = archivePackageFlags()

        var basePkgInfo: PackageInfo? = null
        var baseApkFile: File? = null
        val splits = mutableListOf<File>()

        apkFiles.forEach { file ->
            val info = getArchiveInfoCompat(pm, file, flags)
            if (info?.applicationInfo != null && info.splitNames.isNullOrEmpty() && basePkgInfo == null) {
                // Base APK typically defines components or has no splitName
                val hasLaunchersOrComponents = (info.activities?.isNotEmpty() == true) ||
                    (info.services?.isNotEmpty() == true) ||
                    !file.name.startsWith("split_")
                if (hasLaunchersOrComponents) {
                    basePkgInfo = info
                    baseApkFile = file
                } else {
                    splits.add(file)
                }
            } else {
                splits.add(file)
            }
        }

        if (basePkgInfo == null || baseApkFile == null) {
            // Fallback: pick first valid PackageInfo as base
            for (file in apkFiles) {
                val info = getArchiveInfoCompat(pm, file, flags)
                if (info?.applicationInfo != null) {
                    basePkgInfo = info
                    baseApkFile = file
                    splits.remove(file)
                    break
                }
            }
        }

        val resolvedBaseInfo = basePkgInfo ?: return null
        val resolvedBaseFile = baseApkFile ?: return null

        return buildInspection(
            context = context,
            pkgInfo = resolvedBaseInfo,
            baseApk = resolvedBaseFile,
            splitApks = splits,
            extractLibsTempDir = workingDir,
            cleanupDir = workingDir
        )
    }

    private fun buildInspection(
        context: Context,
        pkgInfo: PackageInfo,
        baseApk: File,
        splitApks: List<File>,
        extractLibsTempDir: File,
        cleanupDir: File?
    ): ApkBundleInspection {
        val pm = context.packageManager
        val appInfo = pkgInfo.applicationInfo!!
        appInfo.sourceDir = baseApk.absolutePath
        appInfo.publicSourceDir = baseApk.absolutePath

        val label = runCatching { appInfo.loadLabel(pm).toString() }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: pkgInfo.packageName
        val icon = runCatching {
            InstalledAppsHelper.drawableToImageBitmapCompat(appInfo.loadIcon(pm))
        }.getOrNull()

        val allApkFiles = listOf(baseApk) + splitApks
        val detectedAbis = linkedSetOf<String>()
        val extractedLibsByAbi = linkedMapOf<String, MutableList<File>>()
        val libsStagingDir = File(extractLibsTempDir, "extracted_libs").apply { mkdirs() }

        allApkFiles.forEach { apk ->
            runCatching {
                ZipFile(apk).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val name = entry.name
                        if (name.startsWith("lib/") && name.endsWith(".so")) {
                            val parts = name.split("/")
                            if (parts.size >= 3) {
                                val abi = parts[1]
                                if (abi in KNOWN_ABIS || abi.startsWith("arm") || abi.startsWith("x86")) {
                                    detectedAbis.add(abi)
                                    val abiOutDir = File(libsStagingDir, abi).apply { mkdirs() }
                                    val outFile = File(abiOutDir, File(name).name)
                                    zip.getInputStream(entry).use { input ->
                                        outFile.outputStream().use { output -> input.copyTo(output) }
                                    }
                                    extractedLibsByAbi.getOrPut(abi) { mutableListOf() }.add(outFile)
                                }
                            }
                        }
                    }
                }
            }
        }

        val supportedAbis = Build.SUPPORTED_ABIS.toList()
        val compatibleAbi = when {
            detectedAbis.isEmpty() -> "noarch"
            else -> supportedAbis.firstOrNull { it in detectedAbis } ?: "incompatible(${detectedAbis.joinToString(",")})"
        }

        val hostGrantedOrDeclared = resolveHostDeclaredPermissions(context)
        val requestedPermissions = pkgInfo.requestedPermissions?.toList().orEmpty().distinct()
        val missingPermissions = requestedPermissions.filter { perm ->
            perm.startsWith("android.permission.") && !hostGrantedOrDeclared.contains(perm)
        }

        val hasGms = detectGmsDependency(pkgInfo, requestedPermissions)
        val sha256 = extractSigningSha256(pkgInfo)
        val totalBytes = allApkFiles.sumOf { it.length() }

        return ApkBundleInspection(
            packageName = pkgInfo.packageName,
            label = label,
            versionName = pkgInfo.versionName.orEmpty(),
            minSdk = appInfo.minSdkVersion,
            targetSdk = appInfo.targetSdkVersion,
            icon = icon,
            baseApkFile = baseApk,
            splitApkFiles = splitApks,
            isSplitBundle = splitApks.isNotEmpty(),
            detectedAbis = detectedAbis.toList(),
            compatibleAbi = compatibleAbi,
            extractedLibsByAbi = extractedLibsByAbi,
            signingSha256 = sha256,
            hasGmsDependency = hasGms,
            requestedPermissions = requestedPermissions,
            missingHostPermissions = missingPermissions,
            activityCount = pkgInfo.activities?.size ?: 0,
            serviceCount = pkgInfo.services?.size ?: 0,
            receiverCount = pkgInfo.receivers?.size ?: 0,
            providerCount = pkgInfo.providers?.size ?: 0,
            totalSizeBytes = totalBytes,
            cleanupTempDir = cleanupDir
        )
    }

    private fun detectGmsDependency(pkgInfo: PackageInfo, permissions: List<String>): Boolean {
        val metaBundle = pkgInfo.applicationInfo?.metaData
        val hasGmsMeta = metaBundle?.keySet()?.any {
            it.contains("com.google.android.gms", ignoreCase = true) ||
                it.contains("firebase", ignoreCase = true)
        } == true
        val hasGmsPerm = permissions.any {
            it.contains("com.google.android.c2dm", ignoreCase = true) ||
                it.contains("com.google.android.gms", ignoreCase = true) ||
                it.contains("com.google.android.providers.gsf", ignoreCase = true)
        }
        val hasGmsComponent = listOfNotNull(
            pkgInfo.activities?.map { it.name },
            pkgInfo.services?.map { it.name },
            pkgInfo.receivers?.map { it.name },
            pkgInfo.providers?.map { it.name }
        ).flatten().any { it.startsWith("com.google.android.gms") || it.startsWith("com.google.firebase") }
        return hasGmsMeta || hasGmsPerm || hasGmsComponent
    }

    private fun extractSigningSha256(pkgInfo: PackageInfo): String {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        }
        val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return "unsigned-or-unavailable"
        val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
        return digest.joinToString(":") { "%02X".format(it) }.take(35) + "…"
    }

    private fun resolveHostDeclaredPermissions(context: Context): Set<String> {
        val pm = context.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            }
        }.getOrNull()
        return info?.requestedPermissions?.toSet().orEmpty()
    }

    @Suppress("DEPRECATION")
    private fun archivePackageFlags(): Int {
        var flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.GET_PERMISSIONS or
            PackageManager.GET_META_DATA
        flags = flags or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return flags
    }

    private fun getArchiveInfoCompat(pm: PackageManager, file: File, flags: Int): PackageInfo? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, flags)
            }
        }.getOrNull()
    }

    private fun copyUriToFile(context: Context, uri: Uri, destDir: File, prefix: String): File? {
        val outFile = File(destDir, "${prefix}.apk")
        val ok = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
                true
            } ?: false
        }.getOrDefault(false)
        if (!ok || !outFile.exists() || outFile.length() == 0L) {
            outFile.delete()
            return null
        }
        return outFile
    }

    private fun isZipArchive(file: File): Boolean = runCatching {
        ZipFile(file).use { true }
    }.getOrDefault(false)

    private fun hasAndroidManifestEntry(file: File): Boolean = runCatching {
        ZipFile(file).use { zip -> zip.getEntry("AndroidManifest.xml") != null }
    }.getOrDefault(false)

    private fun extractApksFromBundleZip(zipFile: File, destDir: File, onExtracted: (File) -> Unit) {
        runCatching {
            ZipFile(zipFile).use { zip ->
                val entries = zip.entries()
                var counter = 0
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        val safeName = File(entry.name).name.ifBlank { "split_${counter++}.apk" }
                        val out = File(destDir, safeName)
                        zip.getInputStream(entry).use { input ->
                            out.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (out.length() > 0L) {
                            onExtracted(out)
                        } else {
                            out.delete()
                        }
                    }
                }
            }
        }
    }
}
