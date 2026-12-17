package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.ui.components.ConfirmationDialog
import com.example.ui.components.ConsoleCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.StatusBlocked
import com.example.ui.theme.StatusHostMediated
import com.example.ui.theme.StatusPartial
import com.example.ui.theme.StatusWorking
import org.json.JSONArray

@Composable
fun GuestDetailScreen(
  pkg: VirtualPackageEntity?,
  instances: List<VirtualInstanceEntity>,
  onBack: () -> Unit,
  onCreateEmptyInstance: (String) -> Unit,
  onOpenInstanceManager: (String) -> Unit,
  onDeletePackage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var confirmDeletePkg by remember { mutableStateOf(false) }

  if (pkg == null) {
    Column(modifier = modifier.fillMaxSize().padding(16.dp)) {
      OutlinedButton(onClick = onBack) { Text("Back") }
      Spacer(Modifier.height(12.dp))
      Text("Select a virtual package from Virtual Apps to view details.")
    }
    return
  }

  val activities = remember(pkg.activitiesJson) { parseJsonArray(pkg.activitiesJson) }
  val services = remember(pkg.servicesJson) { parseJsonArray(pkg.servicesJson) }
  val receivers = remember(pkg.receiversJson) { parseJsonArray(pkg.receiversJson) }
  val providers = remember(pkg.providersJson) { parseJsonArray(pkg.providersJson) }
  val abis = remember(pkg.supportedAbisJson) { parseJsonArray(pkg.supportedAbisJson) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("guest_detail_back")) {
          Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        SectionHeader(title = pkg.label, subtitle = pkg.packageName)
      }
    }

    item {
      ConsoleCard {
        Text("Package Metadata", style = MaterialTheme.typography.titleMedium)
        Text("Version: ${pkg.versionName} (${pkg.versionCode}) • minSdk ${pkg.minSdk} / targetSdk ${pkg.targetSdk}")
        Text("Signer SHA-256: ${pkg.signerSha256}", style = MaterialTheme.typography.labelSmall)
        Text("Base SHA-256: ${pkg.baseApkSha256}", style = MaterialTheme.typography.labelSmall)
        Text("APK Footprint: ${formatBytes(pkg.totalApkBytes)} • ABIs: ${abis.ifEmpty { listOf("noarch") }.joinToString()}")
        Text("Activities: ${activities.size} | Services: ${services.size} | Receivers: ${receivers.size} | Providers: ${providers.size}")
        if (pkg.applicationClassName != null) {
          Text("Application: ${pkg.applicationClassName}", style = MaterialTheme.typography.labelSmall)
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { onCreateEmptyInstance(pkg.virtualPackageId) },
          modifier = Modifier
            .weight(1f)
            .testTag("create_empty_instance_button"),
        ) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Create Empty Instance")
        }
        OutlinedButton(
          onClick = { confirmDeletePkg = true },
          modifier = Modifier.testTag("delete_package_button"),
        ) {
          Icon(Icons.Default.Delete, contentDescription = "Delete Package", tint = StatusBlocked)
        }
      }
    }

    item {
      SectionHeader(title = "Instances (${instances.size})", subtitle = "Tap any instance to manage, clone, clear data, or launch")
    }

    items(instances, key = { it.instanceId }) { inst ->
      Surface(
        onClick = { onOpenInstanceManager(inst.instanceId) },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("detail_instance_${inst.instanceId}"),
      ) {
        Row(
          modifier = Modifier.padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(inst.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
              "${inst.instanceId} • slot=${inst.preferredProcessSlot} • ${formatBytes(inst.storageBytes)}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          val stateColor = when (inst.runtimeState) {
            "RUNNING" -> StatusWorking
            "CRASHED" -> StatusBlocked
            else -> StatusPartial
          }
          StatusPill(label = inst.runtimeState, tint = stateColor)
        }
      }
    }
  }

  if (confirmDeletePkg) {
    ConfirmationDialog(
      title = "Delete Virtual Package?",
      message = "Removing ${pkg.label} will delete all ${instances.size} instance(s) and their private Guest storage.",
      confirmLabel = "Delete Package",
      isDestructive = true,
      onConfirm = {
        confirmDeletePkg = false
        onDeletePackage(pkg.virtualPackageId)
      },
      onDismiss = { confirmDeletePkg = false },
    )
  }
}

@Composable
fun InstanceManagerScreen(
  instances: List<VirtualInstanceEntity>,
  packagesById: Map<String, VirtualPackageEntity>,
  selectedInstanceId: String?,
  onSelectInstance: (String) -> Unit,
  onCreateEmptyInstance: (String) -> Unit,
  onDuplicateWithData: (String) -> Unit,
  onRenameInstance: (String, String) -> Unit,
  onChangeProcessSlot: (String, RuntimeProcessSlot) -> Unit,
  onLaunchInstance: (VirtualInstanceEntity, VirtualPackageEntity?) -> Unit,
  onStopInstance: (String) -> Unit,
  onRestartInstance: (String) -> Unit,
  onClearCache: (String) -> Unit,
  onClearData: (String) -> Unit,
  onDeleteInstance: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var renameTarget by remember { mutableStateOf<VirtualInstanceEntity?>(null) }
  var clearDataTarget by remember { mutableStateOf<VirtualInstanceEntity?>(null) }
  var deleteTarget by remember { mutableStateOf<VirtualInstanceEntity?>(null) }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "Instance Manager",
        subtitle = "Distinct actions: Create Empty Instance vs. Duplicate With Data. Each instance maps to isolated storage.",
      )
    }

    if (instances.isEmpty()) {
      item {
        ConsoleCard {
          Text("No instances yet", style = MaterialTheme.typography.titleMedium)
          Text(
            "Import an APK first to create your first virtual instance.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      items(instances, key = { it.instanceId }) { inst ->
        val pkg = packagesById[inst.virtualPackageId]
        val isSelected = inst.instanceId == selectedInstanceId
        ConsoleCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(inst.displayName, style = MaterialTheme.typography.titleMedium)
              Text(
                "${pkg?.label ?: inst.virtualPackageId} • ${inst.instanceId}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                "Storage: ${formatBytes(inst.storageBytes)} • Process: ${inst.preferredProcessSlot}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            StatusPill(
              label = inst.runtimeState,
              tint = when (inst.runtimeState) {
                "RUNNING" -> StatusWorking
                "CRASHED" -> StatusBlocked
                else -> StatusHostMediated
              },
            )
          }

          if (!inst.lastCrashMessage.isNullOrBlank()) {
            Text(
              text = "Last crash: ${inst.lastCrashMessage}",
              style = MaterialTheme.typography.labelSmall,
              color = StatusBlocked,
            )
          }

          // Process slot selector (Host / :guest0 / :guest1)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RuntimeProcessSlot.entries.forEach { slot ->
              FilterChip(
                selected = inst.preferredProcessSlot == slot.slotId,
                onClick = { onChangeProcessSlot(inst.instanceId, slot) },
                label = { Text(slot.processSuffix) },
                modifier = Modifier.testTag("slot_${inst.instanceId}_${slot.slotId}"),
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = {
                onSelectInstance(inst.instanceId)
                onLaunchInstance(inst, pkg)
              },
              modifier = Modifier
                .weight(1f)
                .testTag("launch_inst_${inst.instanceId}"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Launch")
            }
            OutlinedButton(
              onClick = { onStopInstance(inst.instanceId) },
              modifier = Modifier.testTag("stop_inst_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(16.dp))
            }
            OutlinedButton(
              onClick = { onRestartInstance(inst.instanceId) },
              modifier = Modifier.testTag("restart_inst_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.RestartAlt, contentDescription = "Restart", modifier = Modifier.size(16.dp))
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = { onCreateEmptyInstance(inst.virtualPackageId) },
              modifier = Modifier
                .weight(1f)
                .testTag("create_empty_from_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("New Empty")
            }
            OutlinedButton(
              onClick = { onDuplicateWithData(inst.instanceId) },
              modifier = Modifier
                .weight(1f)
                .testTag("duplicate_data_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Clone Data")
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            TextButton(onClick = { renameTarget = inst }) {
              Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text("Rename")
            }
            TextButton(onClick = { onClearCache(inst.instanceId) }) {
              Text("Clear Cache")
            }
            TextButton(onClick = { clearDataTarget = inst }) {
              Text("Clear Data", color = StatusPartial)
            }
            TextButton(onClick = { deleteTarget = inst }) {
              Text("Delete", color = StatusBlocked)
            }
          }
        }
      }
    }
  }

  renameTarget?.let { target ->
    var draftName by remember(target.instanceId) { mutableStateOf(target.displayName) }
    AlertDialog(
      onDismissRequest = { renameTarget = null },
      title = { Text("Rename Instance") },
      text = {
        OutlinedTextField(
          value = draftName,
          onValueChange = { draftName = it },
          label = { Text("Instance Display Name") },
          singleLine = true,
        )
      },
      confirmButton = {
        TextButton(onClick = {
          onRenameInstance(target.instanceId, draftName)
          renameTarget = null
        }) { Text("Save") }
      },
      dismissButton = {
        TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
      },
    )
  }

  clearDataTarget?.let { target ->
    ConfirmationDialog(
      title = "Clear Instance Data?",
      message = "All SharedPreferences, files, and SQLite databases inside '${target.displayName}' will be wiped.",
      confirmLabel = "Clear Data",
      isDestructive = true,
      onConfirm = {
        onClearData(target.instanceId)
        clearDataTarget = null
      },
      onDismiss = { clearDataTarget = null },
    )
  }

  deleteTarget?.let { target ->
    ConfirmationDialog(
      title = "Delete Instance?",
      message = "Permanently delete '${target.displayName}' and its virtual storage directory?",
      confirmLabel = "Delete",
      isDestructive = true,
      onConfirm = {
        onDeleteInstance(target.instanceId)
        deleteTarget = null
      },
      onDismiss = { deleteTarget = null },
    )
  }
}

private fun parseJsonArray(json: String): List<String> = runCatching {
  val arr = JSONArray(json)
  List(arr.length()) { arr.getString(it) }
}.getOrDefault(emptyList())
