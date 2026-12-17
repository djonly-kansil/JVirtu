package com.jvirtu.fixture.basic

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

class FixtureProbeService : Service() {
  private val binder = ProbeBinder()

  inner class ProbeBinder : Binder() {
    fun getServiceReport(): String =
      "ProbeService active | pkg=$packageName | startedCount=$startCount"
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    startCount++
    return START_NOT_STICKY
  }

  override fun onBind(intent: Intent?): IBinder = binder

  companion object {
    @Volatile var startCount: Int = 0
  }
}
