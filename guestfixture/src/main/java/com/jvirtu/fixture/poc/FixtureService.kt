package com.jvirtu.fixture.poc

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

class FixtureService : Service() {
  inner class LocalBinder : Binder() {
    fun getServiceState(): String = "started=$startCount lastAction=$lastAction"
  }

  private val binder = LocalBinder()

  override fun onCreate() {
    super.onCreate()
    isRunning = true
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    startCount++
    lastAction = intent?.getStringExtra("cmd") ?: "start"
    return START_NOT_STICKY
  }

  override fun onBind(intent: Intent?): IBinder = binder

  override fun onDestroy() {
    isRunning = false
    super.onDestroy()
  }

  companion object {
    @Volatile var isRunning: Boolean = false
    @Volatile var startCount: Int = 0
    @Volatile var lastAction: String = "none"
  }
}
