package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.compat.CompatibilityMatrixRow
import com.example.compat.GmsEnvironmentStatus
import com.example.compat.GmsProbeResult
import com.example.compat.HardwareFeatureProbe
import com.example.compat.NetworkProbeResult
import com.example.diagnostics.DeviceProfile
import com.example.runtime.PerformanceMode
import com.example.runtime.RuntimeResourceTelemetry
import com.example.runtime.SessionSnapshot
import com.example.ui.components.CompatibilityBadge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RuntimeAndMatrixScreen(
  profile: DeviceProfile,
  sessions: List<SessionSnapshot>,
  telemetry: RuntimeResourceTelemetry,
  performanceMode: PerformanceMode,
  networkProbe: NetworkProbeResult,
  hardwareProbes: List<HardwareFeatureProbe>,
  gmsProbe: GmsProbeResult,
  gmsStatus: GmsEnvironmentStatus,
  ignoringBatteryOpt: Boolean,
  matrix: List<CompatibilityMatrixRow>,
  onSelectPerformanceMode: (PerformanceMode) -> Unit,
  onOpenBatterySettings: () -> Unit,
  onStopSession: (String) -> Unit,
  onToggleVirtualGmsEnabled: (Boolean) -> Unit,
  onToggleVirtualGmsPerSlot: (Boolean) -> Unit,
  onProvisionVirtualGms: () -> Unit,
  onImportGmsSafClick: () -> Unit,
) {
  LazyColumn(
    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item { Spacer(Modifier.height(4.dp)) }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Device & Host Telemetry", style = MaterialTheme.typography.titleMedium)
          Text(
            text =
              "Device: ${profile.manufacturer} ${profile.brand} ${profile.model} (${profile.device})\n" +
                "OS: Android ${profile.release} (API ${profile.sdkInt}, patch ${profile.securityPatch})\n" +
                "ABIs: ${profile.supportedAbis.joinToString()} | Process: ${profile.processAbi}\n" +
                "JVM Heap: ${telemetry.heapUsedMb}/${telemetry.heapMaxMb} MB | System Avail RAM: ${telemetry.systemAvailRamMb} MB (low=${telemetry.systemLowMemory})\n" +
                "Storage: ${profile.availableStorageMb}/${profile.totalStorageMb} MB | Cores: ${profile.cpuCores}\n" +
                "Root su binary: ${profile.rootBinaryDetected} | Battery Opt Ignored: $ignoringBatteryOpt",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
          )
          OutlinedButton(onClick = onOpenBatterySettings) {
            Text("Open Official Android Battery Optimization Settings")
          }
        }
      }
    }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Virtual GMS & GSF Subsystem", style = MaterialTheme.typography.titleMedium)
              Text(
                "DualSpace-style per-slot com.google.android.gms + com.google.android.gsf container isolation",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            CompatibilityBadge(gmsStatus.overallStatus)
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Enable Virtual GMS & GSF", style = MaterialTheme.typography.bodyMedium)
            Switch(
              checked = gmsStatus.enabled,
              onCheckedChange = onToggleVirtualGmsEnabled,
              modifier = Modifier.testTag("switch_virtual_gms_enabled"),
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Isolate CE/DE data/user/<slot> & user_de/<slot>", style = MaterialTheme.typography.bodyMedium)
            Switch(
              checked = gmsStatus.perSlotDataIsolation,
              enabled = gmsStatus.enabled,
              onCheckedChange = onToggleVirtualGmsPerSlot,
              modifier = Modifier.testTag("switch_virtual_gms_per_slot"),
            )
          }

          HorizontalDivider()
          Text(
            text =
              "GMS (${gmsStatus.gms.sourceMode}): v${gmsStatus.gms.versionName ?: "-"} (${gmsStatus.gms.versionCode ?: 0}) | readable=${gmsStatus.gms.isApkReadable}\n" +
                "  Signer: ${gmsStatus.gms.signerSha256?.take(24) ?: "unavailable"}\n" +
                "GSF (${gmsStatus.gsf.sourceMode}): v${gmsStatus.gsf.versionName ?: "-"} (${gmsStatus.gsf.versionCode ?: 0}) | readable=${gmsStatus.gsf.isApkReadable}\n" +
                "Play Store (${gmsStatus.vending.sourceMode}): v${gmsStatus.vending.versionName ?: "-"}\n" +
                "System Metadata (data/system/*.ini): ${gmsStatus.systemMetadataReady} | Slots: ${gmsStatus.provisionedSlots.joinToString()}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
          )
          Text(
            text = gmsStatus.summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = onProvisionVirtualGms,
              modifier = Modifier.weight(1f).testTag("provision_gms_slots_button"),
            ) {
              Text("Sync GMS/GSF Slots")
            }
            FilledTonalButton(
              onClick = onImportGmsSafClick,
              modifier = Modifier.weight(1f).testTag("import_gms_saf_button"),
            ) {
              Text("Import GMS APK (SAF)")
            }
          }
        }
      }
    }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Performance & Session Policy", style = MaterialTheme.typography.titleMedium)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PerformanceMode.entries.forEach { mode ->
              FilterChip(
                selected = mode == performanceMode,
                onClick = { onSelectPerformanceMode(mode) },
                label = { Text(mode.title) },
              )
            }
          }
          Text(
            text = "${performanceMode.description} (Max active concurrent sessions: ${performanceMode.maxConcurrentSessions})",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Active Runtime Sessions (${sessions.size})", style = MaterialTheme.typography.titleMedium)
          if (sessions.isEmpty()) {
            Text("No active Guest sessions running right now.", style = MaterialTheme.typography.bodySmall)
          } else {
            sessions.forEach { sess ->
              HorizontalDivider()
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text("${sess.instanceId} • ${sess.sessionId}", fontWeight = FontWeight.SemiBold)
                  Text(
                    "State=${sess.state.name} | Native=${sess.selectedNativeAbi} (${sess.extractedNativeCount} .so) | Stack=${if (sess.taskStack.isEmpty()) "empty" else sess.taskStack.joinToString(" -> ")}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                  )
                }
                OutlinedButton(onClick = { onStopSession(sess.instanceId) }) { Text("Stop") }
              }
            }
          }
        }
      }
    }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Network, Hardware & Google Play Services Probes", style = MaterialTheme.typography.titleMedium)
          Text(
            text =
              "Network: connected=${networkProbe.isConnected}, transport=${networkProbe.transportLabel}, validated=${networkProbe.isValidated}, metered=${networkProbe.isMetered}\n${networkProbe.note}",
            style = MaterialTheme.typography.bodySmall,
          )
          HorizontalDivider()
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Google Play Services (GMS)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            CompatibilityBadge(gmsProbe.status)
          }
          Text(gmsProbe.detail, style = MaterialTheme.typography.bodySmall)
          HorizontalDivider()
          hardwareProbes.forEach { hw ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(hw.featureName, style = MaterialTheme.typography.labelLarge)
                Text(hw.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              CompatibilityBadge(hw.status)
            }
          }
        }
      }
    }

    item {
      Text("Android 13 Compatibility Matrix", style = MaterialTheme.typography.titleMedium)
    }

    items(matrix, key = { it.capability }) { row ->
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(row.capability, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            CompatibilityBadge(row.status)
          }
          Text("Category: ${row.category}", style = MaterialTheme.typography.labelSmall)
          Text("Evidence: ${row.evidence}", style = MaterialTheme.typography.bodySmall)
          Text(
            "Limitation: ${row.limitation}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    item { Spacer(Modifier.height(24.dp)) }
  }
}
