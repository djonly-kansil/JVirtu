package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?
)

data class WebAppPreset(
    val id: String,
    val title: String,
    val url: String,
    val category: String
)

object InstalledAppsHelper {

    val webAppPresets: List<WebAppPreset> = listOf(
        WebAppPreset("wa", "WhatsApp Web", "https://web.whatsapp.com", "Pesan"),
        WebAppPreset("tg", "Telegram Web", "https://web.telegram.org", "Pesan"),
        WebAppPreset("ig", "Instagram", "https://www.instagram.com", "Sosial"),
        WebAppPreset("x", "X / Twitter", "https://x.com", "Sosial"),
        WebAppPreset("dc", "Discord", "https://discord.com/app", "Komunitas"),
        WebAppPreset("mail", "Gmail Web", "https://mail.google.com", "Kerja"),
        WebAppPreset("gh", "GitHub", "https://github.com", "Developer"),
        WebAppPreset("docs", "Google Docs", "https://docs.google.com", "Produktivitas")
    )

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
                val iconBitmap = runCatching { drawableToImageBitmap(info.loadIcon(pm)) }.getOrNull()
                InstalledAppInfo(packageName = pkg, label = label, icon = iconBitmap)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun loadAppIcon(context: Context, packageName: String): ImageBitmap? {
        return runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToImageBitmap(drawable)
        }.getOrNull()
    }

    fun launchInstalledApp(context: Context, packageName: String): Boolean {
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
