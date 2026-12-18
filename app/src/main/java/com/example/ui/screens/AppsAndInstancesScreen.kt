package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.diagnostics.DeviceProfile
import com.example.registry.InstanceStatus
import com.example.registry.InstanceStorageBreakdown
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.runtime.CompatibilityStatus
import com.example.runtime.CrashRecord
import com.example.runtime.SessionSnapshot
import com.example.ui.components.InstanceBadgePalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppsAndInstancesScreen(
  profile: DeviceProfile,
  packages: List<VirtualPackageRecord>,
  instances: List<VirtualInstanceRecord>,
  sessionsByInstance: Map<String, SessionSnapshot>,
  osInstalledMap: Map<String, Boolean>,
  breakdownProvider: (String) -> InstanceStorageBreakdown,
  crashProvider: (String) -> CrashRecord?,
  onImportSafClick: () -> Unit,
  onSaveFixtureClick: () -> Unit,
  onScanInstalledClick: () -> Unit,
  onCreateEmptyInstance: (VirtualPackageRecord) -> Unit,
  onDeletePackage: (VirtualPackageRecord) -> Unit,
  onLaunchInstance: (VirtualPackageRecord, VirtualInstanceRecord) -> Unit,
  onRestartInstance: (VirtualPackageRecord, VirtualInstanceRecord) -> Unit,
  onStopInstance: (VirtualInstanceRecord) -> Unit,
  onDuplicateWithData: (VirtualInstanceRecord) -> Unit,
  onRenameInstance: (VirtualInstanceRecord) -> Unit,
  onShowStorageDetails: (VirtualInstanceRecord, InstanceStorageBreakdown) -> Unit,
  onClearCache: (VirtualInstanceRecord) -> Unit,
  onClearData: (VirtualInstanceRecord) -> Unit,
  onDeleteInstance: (VirtualInstanceRecord) -> Unit,
) {
  LazyColumn(
    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item { Spacer(Modifier.height(4.dp)) }

    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("APK Importer & Multi-Instance Hub", style = MaterialTheme.typography.titleMedium)
          Text(
            text = stringResource(R.string.uid_warning, profile.hostUid),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = onImportSafClick,
              modifier = Modifier.weight(1f).testTag("import_apk_saf_button"),
            ) {
              Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(6.dp))
              Text(stringResource(R.string.import_apk_saf))
            }
            FilledTonalButton(
              onClick = onSaveFixtureClick,
              modifier = Modifier.weight(1f).testTag("export_fixture_saf_button"),
            ) {
              Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(6.dp))
              Text(stringResource(R.string.export_fixture_saf))
            }
          }
          OutlinedButton(
            onClick = onScanInstalledClick,
            modifier = Modifier.fillMaxWidth().testTag("scan_installed_apps_button"),
          ) {
            Icon(Icons.Default.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Scan Installed Apps (Best-Effort)")
          }
        }
      }
    }

    if (packages.isEmpty()) {
      item {
        Card(modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No Virtual Packages Yet", style = MaterialTheme.typography.titleSmall)
            Text(
              "1) Tap 'Save Fixture APK' to export the built-in Guest Fixture test APK, then 2) tap 'Import APK / Splits (SAF)' to register it without installing via Android Package Manager.",
              style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      }
    } else {
      items(packages, key = { it.virtualPackageId }) { pkg ->
        val pkgInstances = instances.filter { it.virtualPackageId == pkg.virtualPackageId }
        val osInstalled = osInstalledMap[pkg.packageName] == true

        Card(modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(pkg.label, style = MaterialTheme.typography.titleMedium)
                Text(pkg.packageName, style = MaterialTheme.typography.bodySmall)
              }
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pkg.mixedSigners) {
                  Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.testTag("mixed_signers_badge_${pkg.virtualPackageId}"),
                  ) {
                    Text(
                      text = "MIXED SIGNERS",
                      color = MaterialTheme.colorScheme.onTertiaryContainer,
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = FontWeight.Bold,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                  }
                }
                Surface(
                  color =
                    if (osInstalled) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primaryContainer,
                  shape = MaterialTheme.shapes.small,
                ) {
                  Text(
                    text = if (osInstalled) "OS INSTALLED" else "NOT IN OS PM",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  )
                }
                if (pkgInstances.isEmpty()) {
                  IconButton(onClick = { onDeletePackage(pkg) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete unused package")
                  }
                }
              }
            }

            val hostIs64Bit = profile.processAbi.contains("64")
            val abisOnly32Bit =
              pkg.supportedAbisInApk.any { it == "armeabi-v7a" || it == "armeabi" || it == "x86" } &&
                pkg.supportedAbisInApk.none { it == "arm64-v8a" || it == "x86_64" || it == "riscv64" }

            Text(
              text =
                "Ver: ${pkg.versionName} (${pkg.versionCode}) | min/target SDK: ${pkg.minSdk}/${pkg.targetSdk}\n" +
                  "ABIs: ${pkg.supportedAbisInApk.joinToString()} | Splits: ${pkg.splitNames.size} | Size: ${pkg.apkSizeBytes / 1024} KB\n" +
                  "Components: Acts=${pkg.declaredActivities.size} Svc=${pkg.declaredServices.size} Rx=${pkg.declaredReceivers.size} Prov=${pkg.declaredProviders.size}\n" +
                  "Signer (${pkg.signatureSchemes.joinToString("/").ifEmpty { "signed" }}): ${pkg.signerDigests.firstOrNull()?.take(24)}...",
              style = MaterialTheme.typography.bodySmall,
              fontFamily = FontFamily.Monospace,
            )

            if (hostIs64Bit && abisOnly32Bit) {
              Text(
                text = "32-bit-only native ABI on 64-bit Host (${profile.processAbi}): native libraries may require a 32-bit helper.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
              )
            }

            Button(
              onClick = { onCreateEmptyInstance(pkg) },
              modifier = Modifier.fillMaxWidth().testTag("create_instance_${pkg.virtualPackageId}"),
            ) {
              Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.size(6.dp))
              Text("Create Empty Instance")
            }

            pkgInstances.forEach { inst ->
              val session = sessionsByInstance[inst.instanceId]
              val crash = session?.lastCrash ?: crashProvider(inst.instanceId)
              val breakdown = breakdownProvider(inst.instanceId)
              val badgeColor =
                InstanceBadgePalette[inst.badgeColorIndex.mod(InstanceBadgePalette.size)]

              HorizontalDivider()
              Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(badgeColor))
                    Column {
                      Text(inst.displayName, fontWeight = FontWeight.SemiBold)
                      Text(
                        "virtual/${inst.slotIndex}/${inst.packageName.ifBlank { pkg.packageName }} • ${inst.status.name} • ${breakdown.totalBytes / 1024} KB" +
                          if (session != null) " • ${session.sessionId} (${session.state.name}, acts=${session.activeActivityCount})" else "",
                        style = MaterialTheme.typography.labelSmall,
                      )
                    }
                  }
                  if (inst.status == InstanceStatus.CRASHED && !inst.lastError.isNullOrBlank()) {
                    Icon(Icons.Default.Warning, contentDescription = inst.lastError, tint = MaterialTheme.colorScheme.error)
                  }
                  IconButton(onClick = { onRenameInstance(inst) }) {
                    Icon(Icons.Default.Edit, contentDescription = "Rename and customize badge")
                  }
                }

                if (session != null && session.adapterProbes.isNotEmpty()) {
                  Text(
                    text =
                      "Probes: " + session.adapterProbes.joinToString(" | ") { "${it.component}=${it.status.label}" },
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color =
                      if (session.adapterProbes.any { it.status == CompatibilityStatus.BLOCKED })
                        MaterialTheme.colorScheme.error
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
                if (!inst.lastError.isNullOrBlank() || crash != null) {
                  Text(
                    text = "Crash: ${crash?.exceptionClass ?: ""} ${crash?.message ?: inst.lastError.orEmpty()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                  )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  FilledTonalButton(
                    onClick = { onLaunchInstance(pkg, inst) },
                    modifier = Modifier.weight(1f).testTag("launch_${inst.instanceId}"),
                  ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Launch")
                  }
                  OutlinedButton(
                    onClick = { onRestartInstance(pkg, inst) },
                    modifier = Modifier.weight(1f).testTag("restart_${inst.instanceId}"),
                  ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Restart")
                  }
                  OutlinedButton(
                    onClick = { onStopInstance(inst) },
                    enabled = inst.status == InstanceStatus.RUNNING,
                    modifier = Modifier.weight(1f).testTag("stop_${inst.instanceId}"),
                  ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Stop")
                  }
                }

                FlowRow(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                ) {
                  TextButton(onClick = { onDuplicateWithData(inst) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Duplicate Data")
                  }
                  TextButton(onClick = { onShowStorageDetails(inst, breakdown) }) {
                    Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Storage")
                  }
                  TextButton(onClick = { onClearCache(inst) }) { Text("Clear Cache") }
                  TextButton(onClick = { onClearData(inst) }) { Text("Clear Data") }
                  IconButton(onClick = { onDeleteInstance(inst) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete instance")
                  }
                }
              }
            }
          }
        }
      }
    }

    item { Spacer(Modifier.height(24.dp)) }
  }
}
