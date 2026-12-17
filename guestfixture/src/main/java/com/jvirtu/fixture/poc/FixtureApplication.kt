package com.jvirtu.fixture.poc

import android.app.Application
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FixtureApplication : Application() {

  val lifecycleEvents: MutableList<String> = mutableListOf()

  override fun onCreate() {
    super.onCreate()
    val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
    val event = "[$timestamp] FixtureApplication.onCreate pkg=$packageName filesDir=${filesDir.absolutePath}"
    lifecycleEvents.add(event)
    runCatching {
      File(filesDir, "app_lifecycle.log").appendText("$event\n")
    }
  }
}
