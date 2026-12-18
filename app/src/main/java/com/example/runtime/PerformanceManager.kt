package com.example.runtime

import android.app.ActivityManager
import android.content.Context
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.storage.VirtualStorageManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

enum class PerformanceMode(
  val title: String,
  val maxConcurrentSessions: Int,
  val trimIdleCachesOnStop: Boolean,
  val description: String,
) {
  PERFORMANCE(
    title = "Performance",
    maxConcurrentSessions = 4,
    trimIdleCachesOnStop = false,
    description = "Keeps up to 4 concurrent Guest sessions when Host RAM allows; skips automatic cache trim.",
  ),
  BALANCED(
    title = "Balanced",
    maxConcurrentSessions = 2,
    trimIdleCachesOnStop = false,
    description = "Default mode. Caps concurrent active sessions to 2 and stops the oldest session when exceeded.",
  ),
  BATTERY_SAVING(
    title = "Battery Saving",
    maxConcurrentSessions = 1,
    trimIdleCachesOnStop = true,
    description = "Single active Guest session at a time; trims cache and stops prior sessions immediately on switch.",
  ),
}

data class RuntimeResourceTelemetry(
  val heapUsedMb: Long,
  val heapMaxMb: Long,
  val systemAvailRamMb: Long,
  val systemLowMemory: Boolean,
  val activeSessionCount: Int,
)

private data class StoredSettings(val performanceMode: String = PerformanceMode.BALANCED.name)

/**
 * Stage 14 Performance & Resource Manager.
 */
class PerformanceManager(private val storageManager: VirtualStorageManager) {
  private val settingsFile = File(storageManager.registryDir(), "settings.json")
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val settingsAdapter = moshi.adapter(StoredSettings::class.java).indent("  ")

  @Volatile
  var currentMode: PerformanceMode = loadMode()
    private set

  private fun loadMode(): PerformanceMode {
    if (!settingsFile.exists()) return PerformanceMode.BALANCED
    return runCatching {
      val parsed = settingsAdapter.fromJson(settingsFile.readText(Charsets.UTF_8))
      PerformanceMode.valueOf(parsed?.performanceMode ?: PerformanceMode.BALANCED.name)
    }.getOrDefault(PerformanceMode.BALANCED)
  }

  fun setPerformanceMode(mode: PerformanceMode) {
    currentMode = mode
    storageManager.writeAtomicText(settingsFile, settingsAdapter.toJson(StoredSettings(mode.name)))
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      component = "PerformanceManager",
      event = "PERFORMANCE_MODE_CHANGED",
      detail = "mode=${mode.name} maxConcurrent=${mode.maxConcurrentSessions}",
    )
  }

  fun determineEvictionsForLaunch(
    targetInstanceId: String,
    activeSessions: List<GuestRuntimeSession>,
  ): List<String> =
    determineEvictionsForLaunchEntries(
      targetInstanceId = targetInstanceId,
      activeEntries = activeSessions.map { it.instanceId to it.startedAtMillis },
    )

  fun determineEvictionsForLaunchEntries(
    targetInstanceId: String,
    activeEntries: List<Pair<String, Long>>,
  ): List<String> {
    val others =
      activeEntries
        .filter { it.first != targetInstanceId }
        .sortedBy { it.second }
    val allowedOthers = (currentMode.maxConcurrentSessions - 1).coerceAtLeast(0)
    val overflow = others.size - allowedOthers
    return if (overflow > 0) {
      others.take(overflow).map { it.first }
    } else {
      emptyList()
    }
  }

  fun readTelemetry(context: Context, activeSessionCount: Int): RuntimeResourceTelemetry {
    val rt = Runtime.getRuntime()
    val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
    val maxMb = rt.maxMemory() / (1024L * 1024L)
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)
    return RuntimeResourceTelemetry(
      heapUsedMb = usedMb,
      heapMaxMb = maxMb,
      systemAvailRamMb = memInfo.availMem / (1024L * 1024L),
      systemLowMemory = memInfo.lowMemory,
      activeSessionCount = activeSessionCount,
    )
  }
}
