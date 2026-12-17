package com.example.engine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.ClonedAppEntity

object SpaceNotificationManager {

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureCloneChannel(context: Context, clone: ClonedAppEntity) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = channelIdForClone(clone.id)
        val importance = if (clone.isNotificationsMuted) {
            NotificationManager.IMPORTANCE_LOW
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }
        val channel = NotificationChannel(
            channelId,
            "JVirtu v${clone.virtualSlot} • ${clone.displayName}",
            importance
        ).apply {
            description = "Saluran notifikasi terisolasi untuk virtual/${clone.virtualSlot}/${clone.packageKey}"
            enableVibration(!clone.isNotificationsMuted)
        }
        manager.createNotificationChannel(channel)
    }

    fun sendCloneIsolationPing(context: Context, clone: ClonedAppEntity): Boolean {
        if (!hasNotificationPermission(context)) return false
        if (clone.isNotificationsMuted) return false

        ensureCloneChannel(context, clone)
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(CloneShortcutHelper.EXTRA_LAUNCH_CLONE_ID, clone.id)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            clone.id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelIdForClone(clone.id))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("[v${clone.virtualSlot}] ${clone.displayName}")
            .setContentText("Saluran notifikasi terisolasi virtual/${clone.virtualSlot}/${clone.packageKey} aktif.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(
                (2000 + clone.id).toInt(),
                notification
            )
            true
        }.getOrDefault(false)
    }

    private fun channelIdForClone(cloneId: Long): String = "jvirtu_clone_$cloneId"
}
