package com.example.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ClonedAppEntity
import java.io.File

object CloneShortcutHelper {

    const val EXTRA_LAUNCH_CLONE_ID = "extra_launch_clone_id"

    fun canPinShortcut(context: Context): Boolean {
        return ShortcutManagerCompat.isRequestPinShortcutSupported(context)
    }

    fun requestPinCloneShortcut(context: Context, clone: ClonedAppEntity): Boolean {
        if (!canPinShortcut(context)) return false

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            putExtra(EXTRA_LAUNCH_CLONE_ID, clone.id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val iconCompat = resolveShortcutIcon(context, clone)
        val shortcut = ShortcutInfoCompat.Builder(context, "jvirtu_clone_${clone.id}")
            .setShortLabel("${clone.displayName} (v${clone.virtualSlot})")
            .setLongLabel("${clone.displayName} • virtual/${clone.virtualSlot}")
            .setIcon(iconCompat)
            .setIntent(launchIntent)
            .build()

        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    private fun resolveShortcutIcon(context: Context, clone: ClonedAppEntity): IconCompat {
        val pm = context.packageManager
        val apkPath = clone.apkPath
        if (!apkPath.isNullOrBlank() && File(apkPath).exists()) {
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(apkPath, android.content.pm.PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apkPath, 0)
                }
            }.getOrNull()
            val appInfo = pkgInfo?.applicationInfo
            if (appInfo != null) {
                appInfo.sourceDir = apkPath
                appInfo.publicSourceDir = apkPath
                val bitmap = runCatching { drawableToBitmap(appInfo.loadIcon(pm)) }.getOrNull()
                if (bitmap != null) return IconCompat.createWithBitmap(bitmap)
            }
        }
        val bitmap = runCatching {
            drawableToBitmap(pm.getApplicationIcon(clone.packageKey))
        }.getOrNull()
        return if (bitmap != null) {
            IconCompat.createWithBitmap(bitmap)
        } else {
            IconCompat.createWithResource(context, R.mipmap.ic_launcher)
        }
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return drawable.bitmap
        }
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
