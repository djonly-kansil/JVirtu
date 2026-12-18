package com.jvirtu.fixture.poc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class FixtureDynamicReceiver(
  private val onEvent: (String) -> Unit,
) : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val msg = intent.getStringExtra("payload") ?: "(empty)"
    onEvent("Dynamic receiver caught ${intent.action}: $msg")
  }
}

class FixtureStaticReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    lastStaticPayload = "${intent.action}: ${intent.getStringExtra("payload") ?: "(none)"}"
  }

  companion object {
    const val ACTION_STATIC_PING = "com.jvirtu.fixture.poc.ACTION_STATIC_PING"
    @Volatile var lastStaticPayload: String = "(never triggered)"
  }
}
