package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val icon: ImageBitmap?
)

data class ImportedApkMetadata(
    val packageName: String,
    val label: String,
    val versionName: String,
    val icon: ImageBitmap?,
    val tempFile: File,
    val sizeBytes: Long
)

object InstalledAppsHelper {

    suspend fun loadLaunchableApps(context: Context): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val selfPkg = context.packageName
        resolveInfos
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == selfPkg) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                val versionName = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0)).versionName
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0).versionName
                    }
                }.getOrNull().orEmpty()
                val iconBitmap = runCatching { drawableToImageBitmap(info.loadIcon(pm)) }.getOrNull()
                InstalledAppInfo(
                    packageName = pkg,
                    label = label,
                    versionName = versionName,
                    icon = iconBitmap
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    suspend fun parseApkFromUri(context: Context, uri: Uri): ImportedApkMetadata? = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "apk_imports").apply { mkdirs() }
        val tempFile = File(tempDir, "import_${System.currentTimeMillis()}.apk")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
                true
            } ?: false
        }.getOrDefault(false)

        if (!copied || !tempFile.exists() || tempFile.length() == 0L) {
            tempFile.delete()
            return@withContext null
        }

        val pm = context.packageManager
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    tempFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(tempFile.absolutePath, 0)
            }
        }.getOrNull()

        val appInfo = pkgInfo?.applicationInfo
        if (pkgInfo == null || appInfo == null) {
            tempFile.delete()
            return@withContext null
        }

        appInfo.sourceDir = tempFile.absolutePath
        appInfo.publicSourceDir = tempFile.absolutePath

        val label = runCatching { appInfo.loadLabel(pm).toString() }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: pkgInfo.packageName
        val icon = runCatching { drawableToImageBitmap(appInfo.loadIcon(pm)) }.getOrNull()

        ImportedApkMetadata(
            packageName = pkgInfo.packageName,
            label = label,
            versionName = pkgInfo.versionName.orEmpty(),
            icon = icon,
            tempFile = tempFile,
            sizeBytes = tempFile.length()
        )
    }

    fun loadAppIcon(context: Context, packageName: String, stagedApkPath: String? = null): ImageBitmap? {
        if (!stagedApkPath.isNullOrBlank()) {
            val file = File(stagedApkPath)
            if (file.exists()) {
                val pm = context.packageManager
                val pkgInfo = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(file.absolutePath, 0)
                    }
                }.getOrNull()
                val appInfo = pkgInfo?.applicationInfo
                if (appInfo != null) {
                    appInfo.sourceDir = file.absolutePath
                    appInfo.publicSourceDir = file.absolutePath
                    val apkIcon = runCatching { drawableToImageBitmap(appInfo.loadIcon(pm)) }.getOrNull()
                    if (apkIcon != null) return apkIcon
                }
            }
        }
        return runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToImageBitmap(drawable)
        }.getOrNull()
    }

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return context.packageManager.getLaunchIntentForPackage(packageName) != null
    }

    fun launchHostApp(context: Context, packageName: String): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap.asImageBitmap()
        }
        val width = drawable.intrinsicWidth.coerceIn(48, 128)
        val height = drawable.intrinsicHeight.coerceIn(48, 128)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}
