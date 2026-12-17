package com.example.diagnostics

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class LogLevel {
  INFO,
  WARN,
  ERROR,
}

data class RuntimeLogEntry(
  val timestamp: String,
  val level: LogLevel,
  val packageId: String,
  val instanceId: String,
  val sessionId: String,
  val component: String,
  val event: String,
  val detail: String = "",
) {
  fun formatLine(): String =
    buildString {
      append("[$timestamp] [${level.name}] ")
      append("pkg=$packageId inst=$instanceId sess=$sessionId ")
      append("comp=$component event=$event")
      if (detail.isNotBlank()) append(" | $detail")
    }
}

object RuntimeLogStore {
  private const val MAX_ENTRIES = 500
  private val lock = Any()
  private val entriesList = mutableListOf<RuntimeLogEntry>()
  private val _entries = MutableStateFlow<List<RuntimeLogEntry>>(emptyList())
  val entries: StateFlow<List<RuntimeLogEntry>> = _entries.asStateFlow()

  private var logFile: File? = null

  fun init(context: Context) {
    synchronized(lock) {
      val dir = File(context.filesDir, "virtual/logs").apply { mkdirs() }
      val file = File(dir, "runtime.log")
      logFile = file
      if (entriesList.isEmpty() && file.exists()) {
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList()).takeLast(100)
        lines.forEach { line ->
          entriesList.add(
            RuntimeLogEntry(
              timestamp = "saved",
              level = LogLevel.INFO,
              packageId = "-",
              instanceId = "-",
              sessionId = "-",
              component = "LogStore",
              event = "RESTORED_LINE",
              detail = line,
            )
          )
        }
        _entries.value = entriesList.toList()
      }
    }
  }

  fun log(
    level: LogLevel = LogLevel.INFO,
    packageId: String = "-",
    instanceId: String = "-",
    sessionId: String = "-",
    component: String,
    event: String,
    detail: String = "",
    throwable: Throwable? = null,
  ) {
    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
    val fullDetail =
      if (throwable != null) {
        val trace = throwable.stackTraceToString().take(1500)
        if (detail.isBlank()) trace else "$detail\n$trace"
      } else {
        detail
      }
    val entry =
      RuntimeLogEntry(
        timestamp = ts,
        level = level,
        packageId = packageId,
        instanceId = instanceId,
        sessionId = sessionId,
        component = component,
        event = event,
        detail = fullDetail,
      )
    synchronized(lock) {
      entriesList.add(entry)
      if (entriesList.size > MAX_ENTRIES) {
        entriesList.removeAt(0)
      }
      _entries.value = entriesList.toList()
      runCatching { logFile?.appendText(entry.formatLine() + "\n") }
    }
  }

  fun clear() {
    synchronized(lock) {
      entriesList.clear()
      _entries.value = emptyList()
      runCatching { logFile?.writeText("") }
    }
  }

  fun exportDiagnosticsZip(context: Context, outStream: OutputStream) {
    val profile = DeviceProfileReader.read(context)
    val snapshot = synchronized(lock) { entriesList.toList() }
    val summary =
      buildString {
        appendLine("JVirtu Diagnostics Report")
        appendLine("Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())}")
        appendLine("Device: ${profile.manufacturer} ${profile.brand} ${profile.model} (${profile.device}/${profile.product})")
        appendLine("OS: Android ${profile.release} (API ${profile.sdkInt}, patch ${profile.securityPatch})")
        appendLine("ABIs: ${profile.supportedAbis.joinToString()} | Process ABI: ${profile.processAbi}")
        appendLine("RAM: ${profile.availableRamMb}/${profile.totalRamMb} MB | Storage: ${profile.availableStorageMb}/${profile.totalStorageMb} MB")
        appendLine("Host Pkg: ${profile.hostPackageName} | Host UID: ${profile.hostUid}")
        appendLine("Note: Guest private files/databases/APKs are excluded from default diagnostics export.")
      }

    ZipOutputStream(outStream).use { zip ->
      zip.putNextEntry(ZipEntry("device_profile.txt"))
      zip.write(summary.toByteArray(Charsets.UTF_8))
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("runtime_logs.txt"))
      val logBody = snapshot.joinToString("\n") { it.formatLine() }
      zip.write(logBody.toByteArray(Charsets.UTF_8))
      zip.closeEntry()
    }
  }
}
