package com.jvirtu.fixture.basic

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

class FixtureMainActivity : Activity() {
  private lateinit var statusText: TextView
  private lateinit var dbHelper: FixtureDbHelper
  private var dynamicHits = 0
  private var boundConn: ServiceConnection? = null
  private var dynamicReceiver: BroadcastReceiver? = null

  private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    dbHelper = FixtureDbHelper(this)

    val scroll = ScrollView(this).apply {
      setBackgroundColor(Color.parseColor("#0B0F17"))
    }
    val container = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(40, 64, 40, 48)
    }

    val headerRow = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      setPadding(0, 0, 0, 20)
    }
    val badge = ImageView(this).apply {
      setImageDrawable(getDrawable(R.drawable.ic_fixture_badge))
      layoutParams = LinearLayout.LayoutParams(96, 96)
    }
    val titleCol = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(24, 0, 0, 0)
    }
    titleCol.addView(
      TextView(this).apply {
        text = getString(R.string.fixture_title)
        setTextColor(Color.parseColor("#38BDF8"))
        textSize = 20f
      },
    )
    titleCol.addView(
      TextView(this).apply {
        text = getString(R.string.fixture_subtitle)
        setTextColor(Color.parseColor("#94A3B8"))
        textSize = 12f
      },
    )
    headerRow.addView(badge)
    headerRow.addView(titleCol)
    container.addView(headerRow)

    statusText = TextView(this).apply {
      setTextColor(Color.parseColor("#E2E8F0"))
      setBackgroundColor(Color.parseColor("#121824"))
      setPadding(24, 24, 24, 24)
      textSize = 12f
    }
    container.addView(statusText)

    fun addAction(label: String, action: () -> Unit) {
      val btn = Button(this).apply {
        text = label
        setOnClickListener { action() }
      }
      container.addView(btn)
    }

    addAction("1. Increment SharedPreferences Counter") {
      val next = prefs.getInt(KEY_COUNTER, 0) + 1
      prefs.edit().putInt(KEY_COUNTER, next).apply()
      refreshStatus("Incremented SharedPreferences counter -> $next")
    }

    addAction("2. Write & Read Internal File") {
      val file = File(filesDir, "fixture_note.txt")
      val line = "Write @ ${System.currentTimeMillis()} (pkg=$packageName)"
      file.writeText(line)
      refreshStatus("File written (${file.absolutePath}): ${file.readText()}")
    }

    addAction("3. Insert & Query SQLite Row") {
      val count = prefs.getInt(KEY_COUNTER, 0)
      val id = dbHelper.insertNote("cnt_$count", "val_${System.currentTimeMillis()}")
      val rows = dbHelper.readAllSummary().take(3).joinToString(" | ")
      refreshStatus("SQLite inserted row #$id -> $rows")
    }

    addAction("4. Open Second Activity (Intent + Result)") {
      val intent = Intent(this, FixtureSecondActivity::class.java).apply {
        putExtra(FixtureSecondActivity.EXTRA_PAYLOAD, "Hello from $packageName")
        putExtra(FixtureSecondActivity.EXTRA_COUNTER, prefs.getInt(KEY_COUNTER, 0))
      }
      startActivityForResult(intent, REQ_SECOND)
    }

    addAction("5. Probe Context & PackageManager") {
      val pmReport = buildPackageManagerProbe()
      refreshStatus(pmReport)
    }

    addAction("6. Probe Service (Start + Bind)") {
      val svcIntent = Intent(this, FixtureProbeService::class.java)
      startService(svcIntent)
      val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
          val report = (service as? FixtureProbeService.ProbeBinder)?.getServiceReport()
            ?: "Bound IBinder=$service"
          refreshStatus("Service connected: $report")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
          refreshStatus("Service disconnected")
        }
      }
      boundConn = conn
      val bound = bindService(svcIntent, conn, Context.BIND_AUTO_CREATE)
      if (!bound) refreshStatus("bindService returned false")
    }

    addAction("7. Probe Dynamic & Static Broadcast") {
      ensureDynamicReceiver()
      val ping = Intent(ACTION_PING).apply {
        setPackage(packageName)
        putExtra("msg", "ping@${System.currentTimeMillis()}")
      }
      sendBroadcast(ping)
      refreshStatus(
        "Broadcast sent ($ACTION_PING). Static=${FixtureStaticReceiver.receiveCount}, Dynamic=$dynamicHits",
      )
    }

    addAction("8. Probe ContentProvider") {
      val uri = Uri.parse("content://com.jvirtu.fixture.basic.provider/items")
      val inserted = contentResolver.insert(
        uri,
        ContentValues().apply {
          put("note_key", "provider")
          put("note_val", "ts_${System.currentTimeMillis()}")
        },
      )
      val count = contentResolver.query(uri, null, null, null, null)?.use { it.count } ?: -1
      refreshStatus("Provider insert=$inserted, query count=$count")
    }

    addAction("9. Post Host-Mediated Notification") {
      val nm = getSystemService(NotificationManager::class.java)
      val channelId = "fixture_channel"
      nm.createNotificationChannel(
        NotificationChannel(channelId, "Fixture Alerts", NotificationManager.IMPORTANCE_DEFAULT),
      )
      val clickIntent = Intent(this, FixtureSecondActivity::class.java).apply {
        putExtra(FixtureSecondActivity.EXTRA_PAYLOAD, "Launched from notification")
      }
      val pi = PendingIntent.getActivity(
        this,
        1001,
        clickIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      val notif = android.app.Notification.Builder(this, channelId)
        .setSmallIcon(android.R.drawable.stat_notify_more)
        .setContentTitle("Fixture Guest Notification")
        .setContentText("From $packageName (counter=${prefs.getInt(KEY_COUNTER, 0)})")
        .setContentIntent(pi)
        .setAutoCancel(true)
        .build()
      nm.notify(42, notif)
      refreshStatus("Posted notification id=42 on channel=$channelId")
    }

    addAction("10. Open WebView Probe") {
      startActivity(Intent(this, FixtureWebViewActivity::class.java))
    }

    addAction("11. Probe Network & GMS (No Spoofing)") {
      val cm = getSystemService(ConnectivityManager::class.java)
      val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
      val hasNet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
      val gmsPresent = try {
        packageManager.getPackageInfo("com.google.android.gms", PackageManager.PackageInfoFlags.of(0))
        "installed (real device)"
      } catch (_: Throwable) {
        "not visible/absent"
      }
      refreshStatus("Network internet=$hasNet | GMS=$gmsPresent | UID=${Process.myUid()}")
    }

    scroll.addView(container)
    setContentView(scroll)
    refreshStatus("FixtureMainActivity.onCreate complete")
  }

  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if (requestCode == REQ_SECOND) {
      val msg = data?.getStringExtra(FixtureSecondActivity.EXTRA_RESULT_MSG) ?: "(no extra)"
      refreshStatus("onActivityResult(code=$resultCode): $msg")
    }
  }

  override fun onDestroy() {
    dynamicReceiver?.let {
      try {
        unregisterReceiver(it)
      } catch (_: Throwable) {
      }
    }
    boundConn?.let {
      try {
        unbindService(it)
      } catch (_: Throwable) {
      }
    }
    super.onDestroy()
  }

  private fun ensureDynamicReceiver() {
    if (dynamicReceiver != null) return
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        dynamicHits++
      }
    }
    registerReceiver(receiver, IntentFilter(ACTION_PING), Context.RECEIVER_NOT_EXPORTED)
    dynamicReceiver = receiver
  }

  private fun buildPackageManagerProbe(): String {
    val selfInfo = runCatching {
      packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
    }.getOrNull()
    val resCheck = runCatching {
      packageManager.getResourcesForApplication(packageName).getString(R.string.fixture_title)
    }.getOrElse { "ERR: ${it.message}" }
    return "PM Probe: pkg=${selfInfo?.packageName} ver=${selfInfo?.versionName} resString=$resCheck"
  }

  private fun refreshStatus(lastAction: String) {
    val counter = prefs.getInt(KEY_COUNTER, 0)
    val fileText = File(filesDir, "fixture_note.txt").let {
      if (it.exists()) it.readText() else "(empty)"
    }
    val dbRows = runCatching { dbHelper.readAllSummary().size }.getOrDefault(-1)
    statusText.text = buildString {
      appendLine("Last Event: $lastAction")
      appendLine("App.onCreate: ${FixtureApplication.createdTimestamp} (pkg=${FixtureApplication.observedPackageName})")
      appendLine("Context.packageName: $packageName | opPkg: $opPackageName")
      appendLine("Process UID: ${Process.myUid()} | PID: ${Process.myPid()}")
      appendLine("filesDir: ${filesDir.absolutePath}")
      appendLine("dbPath: ${getDatabasePath(FixtureDbHelper.DB_NAME).absolutePath}")
      appendLine("SharedPrefs counter: $counter")
      appendLine("File content: $fileText")
      appendLine("SQLite row count: $dbRows")
    }
  }

  companion object {
    const val PREFS_NAME = "fixture_prefs"
    const val KEY_COUNTER = "counter"
    const val REQ_SECOND = 2001
    const val ACTION_PING = "com.jvirtu.fixture.ACTION_PING"
  }
}
