package com.example.core.virtual

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.core.model.InstalledHostApp
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Installs standalone APKs, multi-file Split APK selections, or `.apks`/`.xapk`/`.zip`
 * App Bundle archives directly into JVirtu's internal package store (`virtual/data/app/<pkg>/`)
 * without requiring host OS installation or broad storage permissions.
 */
class VirtualApkInstaller(
    private val context: Context,
    private val paths: VirtualPaths,
    private val scanner: HostAppScanner,
) {

    fun importFromUris(uris: List<Uri>): InstalledHostApp {
        require(uris.isNotEmpty()) { "Pilih minimal satu berkas APK atau bundel Split APK (.apks)" }
        val stagingDir = File(paths.optDir, "apk_staging_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val stagedFiles = uris.mapIndexedNotNull { idx, uri ->
                copyUriToStaging(uri, stagingDir, idx)
            }
            require(stagedFiles.isNotEmpty()) { "Tidak ada berkas APK yang dapat dibaca dari pilihan Anda" }
            installFromStagedFiles(stagedFiles)
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    fun installFromLocalFiles(files: List<File>): InstalledHostApp {
        require(files.isNotEmpty()) { "Daftar berkas APK tidak boleh kosong" }
        val stagingDir = File(paths.optDir, "apk_staging_${System.currentTimeMillis()}").apply { mkdirs() }
        return try {
            val copied = files.filter { it.exists() && it.isFile }.map { src ->
                File(stagingDir, src.name).also { dst -> src.copyTo(dst, overwrite = true) }
            }
            require(copied.isNotEmpty()) { "Berkas APK sumber tidak ditemukan" }
            installFromStagedFiles(copied)
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun installFromStagedFiles(stagedFiles: List<File>): InstalledHostApp {
        val expandedApks = mutableListOf<File>()
        stagedFiles.forEach { file ->
            val lower = file.name.lowercase()
            if (lower.endsWith(".apks") || lower.endsWith(".xapk") || lower.endsWith(".zip")) {
                expandedApks.addAll(extractBundleApks(file, file.parentFile ?: paths.optDir))
            } else if (lower.endsWith(".apk") || isZipArchive(file)) {
                expandedApks.add(file)
            }
        }
        require(expandedApks.isNotEmpty()) { "Berkas yang dipilih tidak berisi paket APK yang valid" }

        val pm = context.packageManager
        val parsedInfos = expandedApks.map { file ->
            val pkgInfo = parsePackageArchive(pm, file.absolutePath)
            file to pkgInfo
        }

        // Choose base APK: prefer one named base.apk, or the APK containing AndroidManifest package + launcher/application,
        // or fallback to the largest APK when metadata isn't fully exposed in a sandbox environment.
        val basePair = parsedInfos.firstOrNull { (f, info) ->
            info != null && (f.name.equals("base.apk", ignoreCase = true) || !f.name.startsWith("split_config", ignoreCase = true))
        } ?: parsedInfos.firstOrNull { (_, info) -> info != null }
            ?: parsedInfos.maxByOrNull { (f, _) -> f.length() }!!

        val baseFile = basePair.first
        val baseInfo = basePair.second
        val packageName = baseInfo?.packageName
            ?.takeIf { it.isNotBlank() }
            ?: inferPackageNameFromSplits(expandedApks)
        require(!VirtualPaths.isProtectedGoogleCore(packageName)) {
            "Paket sistem GMS/GSF dikelola otomatis dari sistem host."
        }

        val appPkgDir = paths.appPackageDir(packageName).apply { mkdirs() }
        val finalBaseApk = File(appPkgDir, "base.apk")
        baseFile.copyTo(finalBaseApk, overwrite = true)

        val splitFiles = expandedApks.filter { it != baseFile }
        val finalSplits = splitFiles.mapIndexed { idx, splitSrc ->
            val safeName = splitSrc.name.takeIf { it.endsWith(".apk", ignoreCase = true) } ?: "split_$idx.apk"
            val targetName = if (safeName.equals("base.apk", ignoreCase = true)) "split_$idx.apk" else safeName
            File(appPkgDir, targetName).also { dst -> splitSrc.copyTo(dst, overwrite = true) }
        }
        val splitPaths = finalSplits.map { it.absolutePath }

        // Extract native .so libraries across base + split APKs into app/<pkg>/lib/<abi>/
        val libRoot = paths.appLibDir(packageName).apply { mkdirs() }
        extractNativeLibraries(listOf(finalBaseApk) + finalSplits, libRoot)

        val abis = scanner.inspectApkAbis(
            apkPath = finalBaseApk.absolutePath,
            nativeLibDir = libRoot.absolutePath,
            splitApkPaths = splitPaths,
        )

        val appName = runCatching {
            val ai = baseInfo?.applicationInfo
            if (ai != null) {
                ai.sourceDir = finalBaseApk.absolutePath
                ai.publicSourceDir = finalBaseApk.absolutePath
                ai.loadLabel(pm).toString()
            } else {
                packageName
            }
        }.getOrDefault(packageName).ifBlank { packageName }

        val versionName = baseInfo?.versionName ?: "1.0"
        val versionCode = if (baseInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) baseInfo.longVersionCode else @Suppress("DEPRECATION") baseInfo.versionCode.toLong()
        } else {
            1L
        }
        val sigSha = extractArchiveSignatureSha256(baseInfo)

        return InstalledHostApp(
            packageName = packageName,
            appName = appName,
            versionName = versionName,
            versionCode = versionCode,
            apkPath = finalBaseApk.absolutePath,
            nativeLibDir = libRoot.absolutePath,
            supportedAbis = abis,
            isSystemApp = false,
            isGmsOrGsf = false,
            signatureSha256 = sigSha,
            splitApkPaths = splitPaths,
        )
    }

    private fun extractBundleApks(bundleFile: File, targetDir: File): List<File> {
        val extracted = mutableListOf<File>()
        val extractRoot = File(targetDir, "bundle_${bundleFile.nameWithoutExtension}").apply { mkdirs() }
        runCatching {
            ZipFile(bundleFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    if (!entry.name.endsWith(".apk", ignoreCase = true)) continue
                    val flatName = File(entry.name).name
                    val outFile = File(extractRoot, flatName)
                    zip.getInputStream(entry).use { input ->
                        outFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    extracted.add(outFile)
                }
            }
        }
        return extracted
    }

    private fun extractNativeLibraries(apkFiles: List<File>, libRoot: File) {
        apkFiles.forEach { apk ->
            runCatching {
                ZipFile(apk).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        if (!entry.name.startsWith("lib/") || !entry.name.endsWith(".so")) continue
                        val parts = entry.name.split('/')
                        if (parts.size < 3) continue
                        val rawAbi = parts[1]
                        val soName = parts.last()
                        val abiFolder = when (rawAbi) {
                            "arm64-v8a" -> "arm64"
                            "armeabi-v7a" -> "arm"
                            else -> rawAbi
                        }
                        val outDir = File(libRoot, abiFolder).apply { mkdirs() }
                        val outSo = File(outDir, soName)
                        zip.getInputStream(entry).use { input ->
                            outSo.outputStream().use { output -> input.copyTo(output) }
                        }
                    }
                }
            }
        }
    }

    private fun copyUriToStaging(uri: Uri, stagingDir: File, idx: Int): File? {
        val displayName = resolveDisplayName(uri) ?: "imported_$idx.apk"
        val safeName = displayName.replace(Regex("""[^\w.\-]"""), "_")
        val outFile = File(stagingDir, safeName)
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            outFile
        }.getOrNull()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    @Suppress("DEPRECATION")
    private fun parsePackageArchive(pm: PackageManager, path: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(path, flags)
            }
        }.getOrNull()
    }

    private fun extractArchiveSignatureSha256(pkgInfo: PackageInfo?): String {
        val bytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            pkgInfo?.signatures?.firstOrNull()?.toByteArray()
        } ?: return "imported"

        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun inferPackageNameFromSplits(apks: List<File>): String {
        val firstBase = apks.first().nameWithoutExtension
            .replace(Regex("""[^\w.]"""), "_")
            .trim('_')
            .ifBlank { "imported_${System.currentTimeMillis()}" }
        return if (firstBase.contains('.')) firstBase else "com.jvirtu.imported.$firstBase"
    }

    private fun isZipArchive(file: File): Boolean {
        if (file.length() < 4) return false
        return runCatching {
            file.inputStream().use { input ->
                val sig = ByteArray(2)
                input.read(sig) == 2 && sig[0] == 'P'.code.toByte() && sig[1] == 'K'.code.toByte()
            }
        }.getOrDefault(false)
    }
}
