package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.CompatibilityReportItem
import com.example.core.model.DeviceDiagnosticsInfo
import com.example.core.model.PerformanceMode
import com.example.data.db.VirtualInstanceEntity
import com.example.runtime.HostPermissionStatus
import com.example.runtime.PermissionBrokerEntry
import com.example.runtime.PermissionCategory
import com.example.runtime.RuntimeSessionSnapshot
import com.example.ui.components.ConsoleCard
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.StatusBlocked
import com.example.ui.theme.StatusHostMediated
import com.example.ui.theme.StatusPartial
import com.example.ui.theme.StatusWorking
import com.example.ui.viewmodel.HostProcessSnapshot

@Composable
fun RuntimeMonitorScreen(
  activeSessions: List<RuntimeSessionSnapshot>,
  instances: List<VirtualInstanceEntity>,
  processes: List<HostProcessSnapshot>,
  device: DeviceDiagnosticsInfo,
  currentMode: PerformanceMode,
  onRefresh: () -> Unit,
  onTrimIdle: () -> Unit,
  onStopInstance: (String) -> Unit,
  onRestartInstance: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val crashedInstances = instances.filter { it.runtimeState == "CRASHED" }
  val runningDbInstances = instances.filter { it.runtimeState == "RUNNING" }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "Runtime Monitor",
        subtitle = "Live process memory, session uptime, and crash recovery state. Mode: ${currentMode.label}",
      )
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MetricTile(
          label = "Avail RAM",
          value = formatBytes(device.availableRamBytes),
          accent = if (device.lowMemory) StatusBlocked else StatusWorking,
          modifier = Modifier.weight(1f),
        )
        MetricTile(
          label = "Processes",
          value = processes.size.toString(),
          accent = StatusHostMediated,
          modifier = Modifier.weight(1f),
        )
        MetricTile(
          label = "Running",
          value = runningDbInstances.size.toString(),
          accent = StatusWorking,
          modifier = Modifier.weight(1f),
        )
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = onRefresh,
          modifier = Modifier
            .weight(1f)
            .testTag("monitor_refresh_button"),
        ) {
          Text("Refresh Metrics")
        }
        Button(
          onClick = onTrimIdle,
          modifier = Modifier
            .weight(1f)
            .testTag("monitor_trim_idle_button"),
        ) {
          Text("Trim Idle")
        }
      }
    }

    if (processes.isNotEmpty()) {
      item {
        ConsoleCard {
          Text("Host & Stub OS Processes", style = MaterialTheme.typography.titleMedium)
          processes.forEach { p ->
            Text(
              text = "PID ${p.pid} • ${p.processName} • PSS ${(p.pssKb / 1024.0).let { "%.1f MB".format(it) }}",
              style = MaterialTheme.typography.labelSmall,
            )
          }
        }
      }
    }

    if (crashedInstances.isNotEmpty()) {
      item { SectionHeader(title = "Crashed Instances (${crashedInstances.size})") }
      items(crashedInstances, key = { "crash_${it.instanceId}" }) { inst ->
        ConsoleCard {
          Text("${inst.displayName} (CRASHED)", style = MaterialTheme.typography.titleMedium, color = StatusBlocked)
          Text(inst.lastCrashMessage ?: "Unknown crash", style = MaterialTheme.typography.labelSmall)
          Button(
            onClick = { onRestartInstance(inst.instanceId) },
            modifier = Modifier.testTag("recover_restart_${inst.instanceId}"),
          ) {
            Text("Restart Runtime (Keep Data)")
          }
        }
      }
    }

    item { SectionHeader(title = "Active Sessions (Main Process & Dispatched)") }

    if (activeSessions.isEmpty() && runningDbInstances.isEmpty()) {
      item {
        ConsoleCard {
          Text("No active Guest runtime sessions.", style = MaterialTheme.typography.bodyMedium)
        }
      }
    } else {
      items(runningDbInstances, key = { "run_${it.instanceId}" }) { inst ->
        val localSnap = activeSessions.firstOrNull { it.instanceId == inst.instanceId }
        ConsoleCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(inst.displayName, style = MaterialTheme.typography.titleMedium)
              Text(
                "Slot: ${inst.preferredProcessSlot} • Uptime: ${(localSnap?.uptimeMillis ?: 0L) / 1000}s",
                style = MaterialTheme.typography.labelSmall,
              )
              if (localSnap != null) {
                Text(
                  "Res: ${localSnap.resourceLoadMethod} • Attached fields: ${localSnap.attachedFields.size}",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              } else {
                Text(
                  "Running in secondary process (${inst.preferredProcessSlot}).",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            OutlinedButton(
              onClick = { onStopInstance(inst.instanceId) },
              modifier = Modifier.testTag("monitor_stop_${inst.instanceId}"),
            ) {
              Text("Stop")
            }
          }
        }
      }
    }
  }
}

@Composable
fun PermissionCenterScreen(
  instances: List<VirtualInstanceEntity>,
  selectedInstanceId: String?,
  entries: List<PermissionBrokerEntry>,
  pendingRuntimePermissions: List<String>,
  onSelectInstance: (String) -> Unit,
  onTogglePolicy: (String, String, Boolean) -> Unit,
  onPermissionsUpdated: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var selectedCategory by remember { mutableStateOf(PermissionCategory.ALL) }

  val singlePermissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) {
    onPermissionsUpdated()
  }

  val multiPermissionLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions(),
  ) {
    onPermissionsUpdated()
  }

  val filteredEntries = remember(entries, selectedCategory) {
    if (selectedCategory == PermissionCategory.ALL) entries
    else entries.filter { it.category == selectedCategory }
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "Permission Center",
        subtitle = "Host Android 13 OS permissions vs. per-clone logical policy. Clones share Host UID and inherit Host grants unless blocked per clone.",
      )
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (pendingRuntimePermissions.isNotEmpty()) {
          Button(
            onClick = { multiPermissionLauncher.launch(pendingRuntimePermissions.toTypedArray()) },
            modifier = Modifier
              .weight(1f)
              .testTag("request_all_runtime_perms_button"),
          ) {
            Text("Grant All Runtime (${pendingRuntimePermissions.size})")
          }
        } else {
          StatusPill(label = "All Host Runtime Permissions Granted", tint = StatusWorking)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          OutlinedButton(
            onClick = { singlePermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            modifier = Modifier.testTag("request_notifications_perm_button"),
          ) {
            Text("Notifications")
          }
        }
      }
    }

    item {
      Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        PermissionCategory.entries.forEach { cat ->
          FilterChip(
            selected = selectedCategory == cat,
            onClick = { selectedCategory = cat },
            label = { Text(cat.label) },
            modifier = Modifier.testTag("perm_cat_${cat.name}"),
          )
        }
      }
    }

    if (instances.isNotEmpty()) {
      item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            "Target Clone Policy",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            instances.forEach { inst ->
              FilterChip(
                selected = inst.instanceId == selectedInstanceId,
                onClick = { onSelectInstance(inst.instanceId) },
                label = { Text(inst.displayName) },
                modifier = Modifier.testTag("perm_inst_chip_${inst.instanceId}"),
              )
            }
          }
        }
      }
    }

    items(filteredEntries, key = { it.permissionName }) { entry ->
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(entry.displayTitle, style = MaterialTheme.typography.titleMedium)
            Text(
              entry.permissionName,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          StatusBadge(status = entry.effectiveStatus)
        }
        Text(entry.purpose, style = MaterialTheme.typography.bodyMedium)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          StatusPill(
            label = entry.hostStatus.label,
            tint = when (entry.hostStatus) {
              HostPermissionStatus.GRANTED_BY_HOST -> StatusWorking
              HostPermissionStatus.NEEDS_OS_CONSENT -> StatusPartial
              HostPermissionStatus.DENIED_BY_HOST -> StatusPartial
              HostPermissionStatus.REQUIRES_SYSTEM_PRIVILEGE -> StatusBlocked
              HostPermissionStatus.NOT_APPLICABLE -> StatusHostMediated
            },
          )
          if (entry.hostStatus == HostPermissionStatus.NEEDS_OS_CONSENT) {
            OutlinedButton(
              onClick = { singlePermissionLauncher.launch(entry.permissionName) },
              modifier = Modifier.testTag("grant_os_${entry.permissionName}"),
            ) {
              Text("Grant OS")
            }
          } else if (selectedInstanceId != null && entry.hostStatus == HostPermissionStatus.GRANTED_BY_HOST) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("Clone Policy", style = MaterialTheme.typography.bodyMedium)
              Spacer(Modifier.width(8.dp))
              Switch(
                checked = entry.instancePolicyAllowed,
                onCheckedChange = { allowed ->
                  onTogglePolicy(selectedInstanceId, entry.permissionName, allowed)
                },
                modifier = Modifier.testTag("perm_switch_${entry.displayTitle}"),
              )
            }
          }
        }
        Text(
          entry.limitationNote,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
fun CompatibilityReportScreen(
  items: List<CompatibilityReportItem>,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    item {
      SectionHeader(
        title = "Compatibility Report",
        subtitle = "Honest subsystem readiness for Android 13 (API 33). No unverified claims or hidden-API exemption hacks.",
      )
    }

    items(items, key = { it.id }) { item ->
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = item.subsystem,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
          )
          Spacer(Modifier.width(8.dp))
          StatusBadge(status = item.status)
        }
        Text(
          text = "Mechanism: ${item.mechanism}",
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          text = "Limits: ${item.limitation}",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = "Evidence: ${item.verifiedSource}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}
