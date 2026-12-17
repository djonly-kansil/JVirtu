package com.jvirtu.fixture.basic

import android.app.Application
import android.util.Log
import java.io.File

class FixtureApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    createdTimestamp = System.currentTimeMillis()
    observedPackageName = packageName
    observedFilesDir = filesDir.absolutePath
    Log.i(TAG, "FixtureApplication.onCreate pkg=$packageName filesDir=$observedFilesDir")
    try {
      File(filesDir, "app_lifecycle.log").appendText("Application.onCreate@${createdTimestamp}\n")
    } catch (_: Throwable) {
    }
  }

  companion object {
    private const val TAG = "JVirtuFixtureApp"
    @Volatile var createdTimestamp: Long = 0L
    @Volatile var observedPackageName: String = ""
    @Volatile var observedFilesDir: String = ""
  }
}
