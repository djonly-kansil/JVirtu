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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogEntry
import com.example.registry.VirtualInstanceRecord

@Composable
fun BackupAndLogsScreen(
  instances: List<VirtualInstanceRecord>,
  logs: List<RuntimeLogEntry>,
  onBackupInstance: (VirtualInstanceRecord, Boolean) -> Unit,
  onRestoreInstance: (VirtualInstanceRecord) -> Unit,
  onExportDiagnostics: () -> Unit,
  onClearLogs: () -> Unit,
) {
  var includeApkInBackup by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item { Spacer(Modifier.height(4.dp)) }

    item {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Per-Instance Backup & Validated Restore (ZIP v1)", style = MaterialTheme.typography.titleMedium)
          Text(
            "Stops active session before archiving. Restore checks packageName, signer SHA-256 digests, and per-file SHA-256 checksums before atomic swap.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = includeApkInBackup, onCheckedChange = { includeApkInBackup = it })
            Text("Include base/split APK inside backup ZIP", style = MaterialTheme.typography.bodySmall)
          }

          if (instances.isEmpty()) {
            Text("Create at least one instance in Apps tab to back up or restore.", style = MaterialTheme.typography.bodySmall)
          } else {
            instances.forEach { inst ->
              HorizontalDivider()
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(inst.displayName, fontWeight = FontWeight.SemiBold)
                  Text(inst.instanceId, style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  Button(onClick = { onBackupInstance(inst, includeApkInBackup) }) { Text("Backup") }
                  OutlinedButton(onClick = { onRestoreInstance(inst) }) { Text("Restore") }
                }
              }
            }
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
            Text("Runtime Logs (${logs.size})", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = onExportDiagnostics,
                modifier = Modifier.testTag("export_diagnostics_button"),
              ) {
                Text(stringResource(R.string.export_logs_saf))
              }
              TextButton(onClick = onClearLogs) { Text("Clear") }
            }
          }
          Text(
            "Default diagnostics export excludes Guest databases, files, and APKs for privacy.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          HorizontalDivider()
          val recent = logs.takeLast(50).reversed()
          if (recent.isEmpty()) {
            Text("No runtime events logged yet.", style = MaterialTheme.typography.bodySmall)
          } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              recent.forEach { entry ->
                Text(
                  text = entry.formatLine(),
                  style = MaterialTheme.typography.labelSmall,
                  fontFamily = FontFamily.Monospace,
                  color =
                    when (entry.level) {
                      LogLevel.ERROR -> MaterialTheme.colorScheme.error
                      LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                      LogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                    },
                )
              }
            }
          }
        }
      }
    }

    item { Spacer(Modifier.height(24.dp)) }
  }
}
