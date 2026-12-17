package com.jvirtu.fixture.poc

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import java.io.File

class FixtureMainActivity : Activity() {

  private lateinit var dbHelper: FixtureDatabaseHelper
  private lateinit var contextInfoText: TextView
  private lateinit var prefsCounterText: TextView
  private lateinit var noteEditText: EditText
  private lateinit var storageStatusText: TextView

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_fixture_main)

    dbHelper = FixtureDatabaseHelper(this)
    contextInfoText = findViewById(R.id.contextInfoText)
    prefsCounterText = findViewById(R.id.prefsCounterText)
    noteEditText = findViewById(R.id.noteEditText)
    storageStatusText = findViewById(R.id.storageStatusText)

    val bannerView = findViewById<TextView>(R.id.guestBannerText)
    val badgeView = findViewById<ImageView>(R.id.guestBadgeImage)
    bannerView.text = getString(R.string.guest_banner)
    badgeView.setImageDrawable(getDrawable(R.drawable.ic_guest_badge))

    findViewById<Button>(R.id.incrementCounterButton).setOnClickListener {
      val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
      val next = prefs.getInt(KEY_COUNTER, 0) + 1
      prefs.edit().putInt(KEY_COUNTER, next).commit()
      refreshState()
    }

    findViewById<Button>(R.id.saveFileButton).setOnClickListener {
      val text = noteEditText.text?.toString()?.ifBlank { "default-note" } ?: "default-note"
      openFileOutput(NOTE_FILE_NAME, MODE_PRIVATE).use { stream ->
        stream.write(text.toByteArray(Charsets.UTF_8))
      }
      refreshState()
    }

    findViewById<Button>(R.id.insertDbButton).setOnClickListener {
      val text = noteEditText.text?.toString()?.ifBlank { "db-entry" } ?: "db-entry"
      dbHelper.insertNote(text)
      refreshState()
    }

    findViewById<Button>(R.id.openSecondActivityButton).setOnClickListener {
      val counter = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(KEY_COUNTER, 0)
      val fileText = readInternalNote()
      val intent =
        Intent(this, FixtureSecondActivity::class.java)
          .putExtra(EXTRA_COUNTER, counter)
          .putExtra(EXTRA_NOTE, fileText)
      startActivity(intent)
    }

    refreshState()
  }

  override fun onResume() {
    super.onResume()
    refreshState()
  }

  override fun onDestroy() {
    dbHelper.close()
    super.onDestroy()
  }

  private fun readInternalNote(): String {
    val file = File(filesDir, NOTE_FILE_NAME)
    return if (file.exists()) file.readText(Charsets.UTF_8) else "(no file)"
  }

  private fun refreshState() {
    val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    val counter = prefs.getInt(KEY_COUNTER, 0)
    val fileNote = readInternalNote()
    val (dbCount, dbLatest) = dbHelper.readSummary()
    val appClass = application?.javaClass?.name ?: "null"
    val appEvents = (application as? FixtureApplication)?.lifecycleEvents?.joinToString(" | ") ?: "(not FixtureApplication)"
    val osInstalledState =
      try {
        packageManager.getPackageInfo("com.jvirtu.fixture.poc", 0)
        "INSTALLED_IN_OS"
      } catch (_: PackageManager.NameNotFoundException) {
        "NOT_INSTALLED_IN_OS (Virtual)"
      }

    contextInfoText.text =
      buildString {
        appendLine("Guest Pkg: $packageName")
        appendLine("OS PM Check: $osInstalledState")
        appendLine("Process UID: ${Process.myUid()} | PID: ${Process.myPid()}")
        appendLine("Application: $appClass")
        appendLine("App Event: $appEvents")
        appendLine("ClassLoader: ${javaClass.classLoader?.javaClass?.simpleName}")
        append("filesDir: ${filesDir.absolutePath}")
      }

    prefsCounterText.text = "SharedPreferences Counter: $counter"
    storageStatusText.text =
      buildString {
        appendLine("Internal File ($NOTE_FILE_NAME): $fileNote")
        appendLine("SQLite (${FixtureDatabaseHelper.DB_NAME}): count=$dbCount, latest=$dbLatest")
        append("DB Path: ${getDatabasePath(FixtureDatabaseHelper.DB_NAME).absolutePath}")
      }
  }

  companion object {
    const val PREFS_NAME = "fixture_prefs"
    const val KEY_COUNTER = "counter"
    const val NOTE_FILE_NAME = "fixture_note.txt"
    const val EXTRA_COUNTER = "extra_counter"
    const val EXTRA_NOTE = "extra_note"
  }
}
