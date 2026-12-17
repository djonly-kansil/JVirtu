package com.example.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * Host-owned proxy service mediating active Guest Service lifecycles under com.jvirtu.virtual.
 */
class HostProxyService : Service() {
  private val binder = Binder()

  override fun onCreate() {
    super.onCreate()
    val nm = getSystemService(NotificationManager::class.java)
    nm?.createNotificationChannel(
      NotificationChannel(
        CHANNEL_ID,
        "JVirtu Virtual Runtime",
        NotificationManager.IMPORTANCE_LOW,
      ),
    )
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_INSTANCES, 1) ?: 1
    val label = intent?.getStringExtra(EXTRA_LABEL) ?: "Guest Service"
    val notification = Notification.Builder(this, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_notify_sync)
      .setContentTitle("JVirtu Host Mediation Active")
      .setContentText("$label | Active mediated services: $activeCount")
      .setOngoing(true)
      .build()
    runCatching { startForeground(FOREGROUND_ID, notification) }
    return START_NOT_STICKY
  }

  override fun onBind(intent: Intent?): IBinder = binder

  companion object {
    const val CHANNEL_ID = "jvirtu_host_proxy_service"
    const val FOREGROUND_ID = 9001
    const val EXTRA_ACTIVE_INSTANCES = "extra_active_instances"
    const val EXTRA_LABEL = "extra_label"
  }
}
