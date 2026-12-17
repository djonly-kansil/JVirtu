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
import com.example.data.SpaceProfileEntity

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

    fun ensureSpaceChannel(context: Context, space: SpaceProfileEntity) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = channelIdForSpace(space.id)
        val importance = if (space.isNotificationsMuted || space.isHibernated) {
            NotificationManager.IMPORTANCE_LOW
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }
        val channel = NotificationChannel(
            channelId,
            "JVirtu • ${space.name}",
            importance
        ).apply {
            description = "Saluran notifikasi terisolasi khusus untuk ruang ${space.name}"
            enableVibration(!space.isNotificationsMuted && !space.isHibernated)
        }
        manager.createNotificationChannel(channel)
    }

    fun sendSpaceIsolationPing(context: Context, space: SpaceProfileEntity): Boolean {
        if (!hasNotificationPermission(context)) return false
        if (space.isNotificationsMuted || space.isHibernated) return false

        ensureSpaceChannel(context, space)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            space.id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelIdForSpace(space.id))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("[${space.name}] Saluran Terisolasi Aktif")
            .setContentText("Notifikasi ruang ${space.name} terpisah dari ruang lainnya.")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(
                (1000 + space.id).toInt(),
                notification
            )
            true
        }.getOrDefault(false)
    }

    private fun channelIdForSpace(spaceId: Long): String = "jvirtu_space_$spaceId"
}
