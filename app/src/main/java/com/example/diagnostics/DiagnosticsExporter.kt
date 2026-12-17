package com.example.diagnostics

import android.content.Context
import android.net.Uri
import com.example.data.db.JVirtuDatabase
import com.example.runtime.VirtualRuntimeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DiagnosticsExporter(
  private val context: Context,
  private val db: JVirtuDatabase,
  private val deviceProvider: DeviceDiagnosticsProvider,
) {

  suspend fun exportDiagnosticsZip(
    destinationUri: Uri,
    includeGuestMetadataDetails: Boolean = false,
  ): Result<Int> = withContext(Dispatchers.IO) {
    runCatching {
      val device = deviceProvider.collect()
      val runtime = VirtualRuntimeManager.getInstance(context)
      val sessions = runtime.activeSnapshots.value
      val compat = CompatibilityCatalog.buildMatrix(sessions, runtime.lastObservedTelemetry.value)
      val logs = db.runtimeLogDao().getRecentLogs(limit = 500)
      val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

      val deviceJson = JSONObject().apply {
        put("manufacturer", device.manufacturer)
        put("brand", device.brand)
        put("model", device.model)
        put("device", device.device)
        put("product", device.product)
        put("sdkInt", device.sdkInt)
        put("release", device.release)
        put("securityPatch", device.securityPatch)
        put("supportedAbis", JSONArray(device.supportedAbis))
        put("primaryProcessAbi", device.primaryProcessAbi)
        put("totalRamBytes", device.totalRamBytes)
        put("availableRamBytes", device.availableRamBytes)
        put("totalStorageBytes", device.totalStorageBytes)
        put("availableStorageBytes", device.availableStorageBytes)
        put("cpuCoreCount", device.cpuCoreCount)
        put("glEsVersion", device.glEsVersion)
        put("supportsVulkan", device.supportsVulkanHardwareLevel)
        put("ignoringBatteryOptimizations", device.ignoringBatteryOptimizations)
        put("backgroundRestricted", device.backgroundRestricted)
        put("suBinaryDetectedInfoOnly", device.suBinaryDetectedInfoOnly)
        put("hostPermissions", JSONObject(device.hostPermissions))
      }

      val compatArray = JSONArray().apply {
        compat.forEach { item ->
          put(
            JSONObject().apply {
              put("id", item.id)
              put("subsystem", item.subsystem)
              put("status", item.status.label)
              put("mechanism", item.mechanism)
              put("limitation", item.limitation)
              put("verifiedSource", item.verifiedSource)
            },
          )
        }
      }

      val logText = buildString {
        appendLine("# JVirtu Runtime & Lifecycle Log Export (Privacy-Safe Default)")
        appendLine("# Exported: ${df.format(Date())}")
        appendLine("# Device: ${device.manufacturer} ${device.model} | Android ${device.release} (API ${device.sdkInt}) | ABIs=${device.supportedAbis}")
        appendLine("# Note: Guest databases, files, and APKs are excluded unless explicitly exported via Backup.")
        appendLine()
        logs.reversed().forEach { log ->
          appendLine(
            "[${df.format(Date(log.timestampMillis))}] [${log.level}] pkg=${log.virtualPackageId} inst=${log.instanceId} sess=${log.sessionId} ${log.componentClass} :: ${log.lifecycleEvent} -> ${log.message}",
          )
          if (!log.stackTrace.isNullOrBlank()) {
            appendLine(log.stackTrace)
          }
        }
      }

      context.contentResolver.openOutputStream(destinationUri)?.use { rawOut ->
        ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
          zos.putNextEntry(ZipEntry("device_diagnostics.json"))
          zos.write(deviceJson.toString(2).toByteArray(Charsets.UTF_8))
          zos.closeEntry()

          zos.putNextEntry(ZipEntry("compatibility_matrix.json"))
          zos.write(compatArray.toString(2).toByteArray(Charsets.UTF_8))
          zos.closeEntry()

          zos.putNextEntry(ZipEntry("runtime_logs.txt"))
          zos.write(logText.toByteArray(Charsets.UTF_8))
          zos.closeEntry()

          if (includeGuestMetadataDetails) {
            val summary = JSONObject().apply {
              put("note", "User opted in to include non-secret virtual runtime session summary.")
              put("activeSessionsCount", sessions.size)
              put("recentLogCount", logs.size)
            }
            zos.putNextEntry(ZipEntry("guest_session_summary.json"))
            zos.write(summary.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
          }
        }
      } ?: throw IllegalStateException("Could not open SAF output stream for diagnostics export.")

      logs.size
    }
  }
}
