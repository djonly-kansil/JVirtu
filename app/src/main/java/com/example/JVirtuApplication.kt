package com.example

import android.app.Application
import android.webkit.WebView

class JVirtuApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    // Configure distinct WebView data directory suffix once per process before any WebView init.
    val procName = getProcessName()
    val suffix = when {
      procName.endsWith(":guest0") -> "guest0"
      procName.endsWith(":guest1") -> "guest1"
      else -> "host_main"
    }
    runCatching { WebView.setDataDirectorySuffix(suffix) }
  }
}
