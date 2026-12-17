package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.DeviceDiagnosticsInfo
import com.example.core.model.PerformanceMode
import com.example.data.db.RuntimeLogEntity
import com.example.data.db.VirtualInstanceEntity
import com.example.data.prefs.HostSettingsState
import com.example.ui.components.ConsoleCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.StatusBlocked
import com.example.ui.theme.StatusHostMediated
import com.example.ui.theme.StatusWorking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogsDiagnosticsScreen(
  device: DeviceDiagnosticsInfo,
  logs: List<RuntimeLogEntity>,
  onRefreshDiagnostics: () -> Unit,
  onClearLogs: () -> Unit,
  onRequestExportDiagnostics: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  var showExportPrompt by remember { mutableStateOf(false) }
  var includeMetadataSummary by remember { mutableStateOf(false) }
  val df = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "Logs & Device Diagnostics",
        subtitle = "Real runtime hardware inspection and exportable lifecycle/crash logs for physical RMX315 verification.",
      )
    }

    item {
      ConsoleCard {
        Text("Device Runtime Profile", style = MaterialTheme.typography.titleMedium)
        Text("Hardware: ${device.manufacturer} (${device.brand}) • Model=${device.model} • Device=${device.device} • Product=${device.product}")
        Text("OS: Android ${device.release} (API ${device.sdkInt}) • Patch=${device.securityPatch}")
        Text("ABIs: ${device.supportedAbis.joinToString()} (Process ABI: ${device.primaryProcessAbi})", style = MaterialTheme.typography.labelSmall)
        Text("CPU Cores: ${device.cpuCoreCount} • GLES: ${device.glEsVersion} • Vulkan: ${device.supportsVulkanHardwareLevel}")
        Text("RAM: ${formatBytes(device.availableRamBytes)} free / ${formatBytes(device.totalRamBytes)} total (lowMem=${device.lowMemory})")
        Text("Storage: ${formatBytes(device.availableStorageBytes)} free / ${formatBytes(device.totalStorageBytes)} total")
        Text("Battery Opt Ignored: ${device.ignoringBatteryOptimizations} • Background Restricted: ${device.backgroundRestricted}")
        Text("Root su binary (info-only): ${if (device.suBinaryDetectedInfoOnly) "detected" else "not detected (non-root mode)"}")
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = onRefreshDiagnostics,
          modifier = Modifier
            .weight(1f)
            .testTag("diag_refresh_button"),
        ) {
          Text("Refresh")
        }
        Button(
          onClick = { showExportPrompt = true },
          modifier = Modifier
            .weight(1f)
            .testTag("diag_export_button"),
        ) {
          Text("Export ZIP")
        }
        OutlinedButton(
          onClick = onClearLogs,
          modifier = Modifier.testTag("diag_clear_logs_button"),
        ) {
          Text("Clear")
        }
      }
    }

    item { SectionHeader(title = "Runtime Event Log (${logs.size})") }

    if (logs.isEmpty()) {
      item {
        ConsoleCard {
          Text("No runtime events logged yet. Import and launch an instance to record lifecycle events.")
        }
      }
    } else {
      items(logs, key = { it.id }) { log ->
        ConsoleCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              "${df.format(Date(log.timestampMillis))} • ${log.lifecycleEvent}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
            StatusPill(
              label = log.level,
              tint = if (log.level == "ERROR") StatusBlocked else StatusWorking,
            )
          }
          Text(
            "inst=${log.instanceId} • ${log.componentClass}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(log.message, style = MaterialTheme.typography.bodyMedium)
          if (!log.stackTrace.isNullOrBlank()) {
            Text(
              log.stackTrace.take(500),
              style = MaterialTheme.typography.labelSmall,
              color = StatusBlocked,
            )
          }
        }
      }
    }
  }

  if (showExportPrompt) {
    AlertDialog(
      onDismissRequest = { showExportPrompt = false },
      title = { Text("Export Diagnostics Report") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            "Exports device profile, compatibility matrix, and runtime logs as a ZIP file. Guest databases, internal files, and APKs are never included.",
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
              checked = includeMetadataSummary,
              onCheckedChange = { includeMetadataSummary = it },
            )
            Spacer(Modifier.width(6.dp))
            Text("Include active session count summary")
          }
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            showExportPrompt = false
            onRequestExportDiagnostics(includeMetadataSummary)
          },
          modifier = Modifier.testTag("confirm_export_diagnostics"),
        ) {
          Text("Choose Save Location")
        }
      },
      dismissButton = {
        TextButton(onClick = { showExportPrompt = false }) { Text("Cancel") }
      },
    )
  }
}

@Composable
fun BackupRestoreScreen(
  instances: List<VirtualInstanceEntity>,
  onCreateBackup: (String, Boolean) -> Unit,
  onRestoreBackup: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var includeApk by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "Backup & Restore",
        subtitle = "Versioned ZIP archives with per-file SHA-256 verification, signer checks, and atomic restore swap.",
      )
    }

    item {
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Include Base APK in Backup", style = MaterialTheme.typography.titleMedium)
            Text(
              "Default off (data-only). Turn on to archive the Guest base APK alongside instance files.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = includeApk,
            onCheckedChange = { includeApk = it },
            modifier = Modifier.testTag("backup_include_apk_switch"),
          )
        }
        Button(
          onClick = onRestoreBackup,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("restore_backup_button"),
        ) {
          Text("Restore Instance from Backup ZIP (SAF)")
        }
      }
    }

    items(instances, key = { "bak_${it.instanceId}" }) { inst ->
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(inst.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
              "Data: ${formatBytes(inst.storageBytes)} • ID: ${inst.instanceId}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          OutlinedButton(
            onClick = { onCreateBackup(inst.instanceId, includeApk) },
            modifier = Modifier.testTag("backup_inst_${inst.instanceId}"),
          ) {
            Text("Backup ZIP")
          }
        }
      }
    }
  }
}

@Composable
fun SettingsScreen(
  settings: HostSettingsState,
  onSelectMode: (PerformanceMode) -> Unit,
  onToggleDynamicAccent: (Boolean) -> Unit,
  onToggleVerboseLogging: (Boolean) -> Unit,
  onChangeMaxCap: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "Runtime & Host Settings",
        subtitle = "Configure resource guardrails, visual accent, logging, and official Android battery settings.",
      )
    }

    item {
      ConsoleCard {
        Text("Performance & Resource Policy", style = MaterialTheme.typography.titleMedium)
        PerformanceMode.entries.forEach { mode ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(mode.label, style = MaterialTheme.typography.titleMedium)
              Text(
                mode.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            FilterChip(
              selected = settings.performanceMode == mode,
              onClick = { onSelectMode(mode) },
              label = { Text(if (settings.performanceMode == mode) "Active" else "Select") },
              modifier = Modifier.testTag("mode_${mode.name}"),
            )
          }
        }
      }
    }

    item {
      ConsoleCard {
        Text("Active Instance Cap (RAM Guardrail)", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          (1..4).forEach { cap ->
            FilterChip(
              selected = settings.maxActiveInstancesCap == cap,
              onClick = { onChangeMaxCap(cap) },
              label = { Text("$cap max") },
              modifier = Modifier.testTag("cap_$cap"),
            )
          }
        }
      }
    }

    item {
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Material You Dynamic Accent", style = MaterialTheme.typography.titleMedium)
            Text("Adapts console primary tint to Android 13 wallpaper.", style = MaterialTheme.typography.bodyMedium)
          }
          Switch(
            checked = settings.dynamicAccentEnabled,
            onCheckedChange = onToggleDynamicAccent,
            modifier = Modifier.testTag("settings_dynamic_accent_switch"),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Verbose Lifecycle Logging", style = MaterialTheme.typography.titleMedium)
            Text("Records detailed Guest intent & Activity attach telemetry.", style = MaterialTheme.typography.bodyMedium)
          }
          Switch(
            checked = settings.verboseRuntimeLogging,
            onCheckedChange = onToggleVerboseLogging,
            modifier = Modifier.testTag("settings_verbose_logs_switch"),
          )
        }
      }
    }

    item {
      ConsoleCard {
        Text("System Battery Settings", style = MaterialTheme.typography.titleMedium)
        Text(
          "Uses official Android App Details settings. JVirtu never guarantees permanent background survival when force-stopped.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
          onClick = {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
              data = Uri.fromParts("package", context.packageName, null)
            }
            runCatching { context.startActivity(intent) }
          },
          modifier = Modifier.testTag("open_app_battery_settings"),
        ) {
          Text("Open Android App Info")
        }
      }
    }

    item {
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Security & UID Boundary", style = MaterialTheme.typography.titleMedium)
          StatusPill(label = "HOST UID", tint = StatusHostMediated)
        }
        Text(
          "All in-process and :guest0/:guest1 instances share the Linux UID of com.jvirtu.virtual. Storage separation is logical, not an Android multi-user OS sandbox.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
