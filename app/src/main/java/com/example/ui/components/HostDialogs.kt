package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.registry.ImportConflictStatus
import com.example.registry.ImportPreview
import com.example.registry.InstalledAppCandidate
import com.example.registry.InstanceStorageBreakdown
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.runtime.CompatibilityStatus

sealed interface PendingHostAction {
  data class ClearCache(val instance: VirtualInstanceRecord) : PendingHostAction
  data class ClearData(val instance: VirtualInstanceRecord) : PendingHostAction
  data class DeleteInstance(val instance: VirtualInstanceRecord) : PendingHostAction
  data class DeletePackage(val pkg: VirtualPackageRecord) : PendingHostAction
  data class RenameAndBadge(val instance: VirtualInstanceRecord) : PendingHostAction
  data class StorageDetails(
    val instance: VirtualInstanceRecord,
    val breakdown: InstanceStorageBreakdown,
  ) : PendingHostAction
}

val InstanceBadgePalette =
  listOf(
    Color(0xFF0061A4),
    Color(0xFF006874),
    Color(0xFF984061),
    Color(0xFF4D6705),
    Color(0xFF8B5000),
    Color(0xFF5D5392),
  )

@Composable
fun CompatibilityBadge(status: CompatibilityStatus, modifier: Modifier = Modifier) {
  val (bg, fg) =
    when (status) {
      CompatibilityStatus.WORKING ->
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
      CompatibilityStatus.HOST_MEDIATED,
      CompatibilityStatus.PARTIAL ->
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
      CompatibilityStatus.EXPERIMENTAL ->
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
      CompatibilityStatus.BLOCKED,
      CompatibilityStatus.UNSUPPORTED ->
        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
      CompatibilityStatus.NOT_TESTED ->
        MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
  Surface(color = bg, shape = MaterialTheme.shapes.small, modifier = modifier) {
    Text(
      text = status.label,
      color = fg,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

@Composable
fun ImportPreviewDialog(
  preview: ImportPreview,
  hostUid: Int,
  onConfirm: () -> Unit,
  onCancel: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("APK Inspection & Security Check") },
    text = {
      Column(
        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(text = "${preview.label} (${preview.packageName})", fontWeight = FontWeight.Bold)
        Text(
          text =
            "Status: ${preview.conflictStatus.name}\n" +
              "Version: ${preview.versionName} (${preview.versionCode})\n" +
              "minSdk/targetSdk: ${preview.minSdk}/${preview.targetSdk}\n" +
              "ABIs: ${preview.combinedAbis.joinToString()}\n" +
              "Splits: ${if (preview.splits.isEmpty()) "None" else preview.splits.joinToString { it.splitName }}\n" +
              "Components: Acts=${preview.declaredActivities.size} Svc=${preview.declaredServices.size} Rx=${preview.declaredReceivers.size} Prov=${preview.declaredProviders.size}\n" +
              "Signer SHA-256: ${preview.signerDigests.firstOrNull()?.take(32)}...\n" +
              "APK SHA-256: ${preview.baseApkSha256.take(32)}...",
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
        )
        if (preview.blockingReasons.isNotEmpty()) {
          Text(
            text = "BLOCKED:\n" + preview.blockingReasons.joinToString("\n") { "• $it" },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
          )
        }
        if (preview.warnings.isNotEmpty()) {
          Text(
            text = "WARNINGS:\n" + preview.warnings.joinToString("\n") { "• $it" },
            color = MaterialTheme.colorScheme.tertiary,
            style = MaterialTheme.typography.bodySmall,
          )
        }
        Text(
          text = stringResource(R.string.trust_notice, hostUid),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = preview.canCommit,
        modifier = Modifier.testTag("confirm_import_button"),
      ) {
        Text(
          when (preview.conflictStatus) {
            ImportConflictStatus.VALID_UPDATE -> "Update Package"
            ImportConflictStatus.VERSION_DOWNGRADE -> "Downgrade Anyway"
            else -> "Register Package"
          }
        )
      }
    },
    dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
  )
}

@Composable
fun InstalledAppsDialog(
  candidates: List<InstalledAppCandidate>,
  onSelect: (InstalledAppCandidate) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Installed Launcher Apps (Best-Effort)") },
    text = {
      if (candidates.isEmpty()) {
        Text("No visible third-party launcher apps detected. Use SAF Import to pick APK files directly.")
      } else {
        LazyColumn(
          modifier = Modifier.heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(candidates, key = { it.packageName }) { app ->
            Card(modifier = Modifier.fillMaxWidth(), onClick = { onSelect(app) }) {
              Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(app.label, fontWeight = FontWeight.SemiBold)
                Text(
                  "${app.packageName} • v${app.versionName} • splits=${app.splitApkPaths.size}",
                  style = MaterialTheme.typography.labelSmall,
                )
                Text(
                  text = if (app.isBaseReadable) "APK readable -> Tap to inspect" else app.unreadableReason.orEmpty(),
                  style = MaterialTheme.typography.labelSmall,
                  color = if (app.isBaseReadable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
  )
}

@Composable
fun HostActionDialogHost(
  pendingAction: PendingHostAction?,
  onDismiss: () -> Unit,
  onConfirmClearCache: (VirtualInstanceRecord) -> Unit,
  onConfirmClearData: (VirtualInstanceRecord) -> Unit,
  onConfirmDeleteInstance: (VirtualInstanceRecord) -> Unit,
  onConfirmDeletePackage: (VirtualPackageRecord) -> Unit,
  onConfirmRenameAndBadge: (VirtualInstanceRecord, String, Int) -> Unit,
) {
  when (pendingAction) {
    is PendingHostAction.ClearCache -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear Instance Cache") },
        text = { Text("Clear cache and compiled DEX cache for ${pendingAction.instance.displayName}? Persistent data is kept.") },
        confirmButton = {
          TextButton(onClick = { onConfirmClearCache(pendingAction.instance); onDismiss() }) { Text("Clear Cache") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PendingHostAction.ClearData -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear Instance Data") },
        text = { Text("Permanently erase SharedPreferences, files, and SQLite databases for ${pendingAction.instance.displayName}?") },
        confirmButton = {
          TextButton(onClick = { onConfirmClearData(pendingAction.instance); onDismiss() }) { Text("Clear Data") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PendingHostAction.DeleteInstance -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete Instance") },
        text = { Text("Remove ${pendingAction.instance.displayName} and delete its isolated directory?") },
        confirmButton = {
          TextButton(onClick = { onConfirmDeleteInstance(pendingAction.instance); onDismiss() }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PendingHostAction.DeletePackage -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete Virtual Package") },
        text = { Text("Remove ${pendingAction.pkg.label} (${pendingAction.pkg.packageName}) from JVirtu registry?") },
        confirmButton = {
          TextButton(onClick = { onConfirmDeletePackage(pendingAction.pkg); onDismiss() }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PendingHostAction.RenameAndBadge -> {
      var text by remember(pendingAction.instance.instanceId) { mutableStateOf(pendingAction.instance.displayName) }
      var selectedColor by remember(pendingAction.instance.instanceId) { mutableIntStateOf(pendingAction.instance.badgeColorIndex) }
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename & Badge Color") },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
              value = text,
              onValueChange = { text = it },
              label = { Text("Instance display name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("rename_instance_input"),
            )
            Text("Badge Color", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              InstanceBadgePalette.forEachIndexed { idx, color ->
                val isSelected = idx == selectedColor
                Box(
                  modifier =
                    Modifier
                      .minimumInteractiveComponentSize()
                      .size(36.dp)
                      .clip(CircleShape)
                      .background(color)
                      .border(
                        width = if (isSelected) 3.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                        shape = CircleShape,
                      )
                      .clickable { selectedColor = idx },
                )
              }
            }
          }
        },
        confirmButton = {
          Button(
            onClick = {
              onConfirmRenameAndBadge(pendingAction.instance, text, selectedColor)
              onDismiss()
            },
            enabled = text.isNotBlank(),
            modifier = Modifier.testTag("confirm_rename_button"),
          ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
      )
    }
    is PendingHostAction.StorageDetails -> {
      val b = pendingAction.breakdown
      AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Storage: ${pendingAction.instance.displayName}") },
        text = {
          Text(
            text =
              "Files: ${b.filesBytes / 1024} KB (${b.filesBytes} B)\n" +
                "SharedPreferences: ${b.sharedPrefsBytes / 1024} KB (${b.sharedPrefsBytes} B)\n" +
                "Databases (SQLite): ${b.databasesBytes / 1024} KB (${b.databasesBytes} B)\n" +
                "Cache & Code Cache: ${b.cacheBytes / 1024} KB (${b.cacheBytes} B)\n" +
                "Other & Config: ${b.otherBytes / 1024} KB (${b.otherBytes} B)\n\n" +
                "Total: ${b.totalBytes / 1024} KB",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
          )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
      )
    }
    null -> Unit
  }
}
