package com.jvirtu.fixture.basic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class FixtureStaticReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    lastAction = intent.action ?: ""
    lastPayload = intent.getStringExtra("msg") ?: "(empty)"
    receiveCount++
  }

  companion object {
    @Volatile var receiveCount: Int = 0
    @Volatile var lastAction: String = ""
    @Volatile var lastPayload: String = ""
  }
}
