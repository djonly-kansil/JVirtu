package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.diagnostics.LogLevel
import com.example.registry.ImportConflictStatus
import com.example.registry.ImportPreview
import com.example.registry.InstalledAppCandidate
import com.example.registry.InstanceStatus
import com.example.registry.VirtualInstanceRecord
import com.example.registry.VirtualPackageRecord
import com.example.runtime.CompatibilityStatus
import com.example.runtime.CrashRecord
import com.example.runtime.SessionSnapshot
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      MyApplicationTheme {
        Stage3HostScreen()
      }
    }
  }
}

private sealed interface PendingConfirmAction {
  data class ClearData(val instance: VirtualInstanceRecord) : PendingConfirmAction

  data class DeleteInstance(val instance: VirtualInstanceRecord) : PendingConfirmAction

  data class DeletePackage(val pkg: VirtualPackageRecord) : PendingConfirmAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Stage3HostScreen(vm: PocViewModel = viewModel()) {
  val context = LocalContext.current
  val profile by vm.deviceProfile.collectAsStateWithLifecycle()
  val packages by vm.packages.collectAsStateWithLifecycle()
  val instances by vm.instances.collectAsStateWithLifecycle()
  val logs by vm.logs.collectAsStateWithLifecycle()
  val sessionSnapshots by vm.sessionSnapshots.collectAsStateWithLifecycle()
  val osInstalledMap by vm.osInstalledByPackage.collectAsStateWithLifecycle()
  val statusBanner by vm.statusBanner.collectAsStateWithLifecycle()
  val importProgress by vm.importProgress.collectAsStateWithLifecycle()
  val pendingPreview by vm.pendingPreview.collectAsStateWithLifecycle()
  val installedApps by vm.installedApps.collectAsStateWithLifecycle()
  val showInstalledScanner by vm.showInstalledScanner.collectAsStateWithLifecycle()

  var confirmAction by remember { mutableStateOf<PendingConfirmAction?>(null) }

  val importMultipleApksLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) vm.inspectApksFromSaf(uris)
    }

  val exportFixtureLauncher =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri ->
      if (uri != null) vm.exportBuiltInFixtureApk(uri)
    }

  val exportDiagnosticsLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      if (uri != null) vm.exportDiagnosticsZip(uri)
    }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
            Text(
              stringResource(R.string.poc_subtitle),
              style = MaterialTheme.typography.labelMedium,
            )
          }
        },
        actions = {
          IconButton(
            onClick = { vm.refreshEnvironment() },
            modifier = Modifier.testTag("refresh_env_button"),
          ) {
            Icon(Icons.Default.Refresh, contentDescription = "Refresh device and OS state")
          }
        },
      )
    }
  ) { innerPadding ->
    Box(
      modifier = Modifier.fillMaxSize().padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      LazyColumn(
        modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        importProgress?.let { prog ->
          item {
            Card(modifier = Modifier.fillMaxWidth()) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(prog.stageLabel, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(
                  progress = { prog.fraction.coerceIn(0f, 1f) },
                  modifier = Modifier.fillMaxWidth(),
                )
              }
            }
          }
        }

        statusBanner?.let { msg ->
          item {
            Card(
              colors =
                CardDefaults.cardColors(
                  containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = msg,
                  style = MaterialTheme.typography.bodySmall,
                  modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.dismissBanner() }) { Text("OK") }
              }
            }
          }
        }

        item {
          Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("Device & Host Profile", style = MaterialTheme.typography.titleMedium)
              Text(
                text =
                  "Device: ${profile.manufacturer} ${profile.brand} ${profile.model} (${profile.device})\n" +
                    "OS: Android ${profile.release} (API ${profile.sdkInt}, patch ${profile.securityPatch})\n" +
                    "ABIs: ${profile.supportedAbis.joinToString()} | Process: ${profile.processAbi}\n" +
                    "RAM: ${profile.availableRamMb}/${profile.totalRamMb} MB | Storage: ${profile.availableStorageMb}/${profile.totalStorageMb} MB | Cores: ${profile.cpuCores}\n" +
                    "Host: ${profile.hostPackageName} (UID ${profile.hostUid}) | Root su detected: ${profile.rootBinaryDetected}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
              )
            }
          }
        }

        item {
          Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text("Virtual APK Importer (SAF & Best-Effort Scan)", style = MaterialTheme.typography.titleMedium)
              Text(
                text = stringResource(R.string.uid_warning, profile.hostUid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Button(
                  onClick = {
                    importMultipleApksLauncher.launch(
                      arrayOf("application/vnd.android.package-archive", "*/*")
                    )
                  },
                  modifier = Modifier.weight(1f).testTag("import_apk_saf_button"),
                ) {
                  Icon(Icons.Default.FileOpen, contentDescription = null)
                  Spacer(Modifier.padding(4.dp))
                  Text(stringResource(R.string.import_apk_saf))
                }
                FilledTonalButton(
                  onClick = { exportFixtureLauncher.launch("guest_fixture_poc.apk") },
                  modifier = Modifier.weight(1f).testTag("export_fixture_saf_button"),
                ) {
                  Icon(Icons.Default.SaveAlt, contentDescription = null)
                  Spacer(Modifier.padding(4.dp))
                  Text(stringResource(R.string.export_fixture_saf))
                }
              }
              OutlinedButton(
                onClick = { vm.scanInstalledLauncherApps() },
                modifier = Modifier.fillMaxWidth().testTag("scan_installed_apps_button"),
              ) {
                Icon(Icons.Default.Apps, contentDescription = null)
                Spacer(Modifier.padding(4.dp))
                Text("Scan Installed Apps (Best-Effort / Non-Private)")
              }
            }
          }
        }

        if (packages.isEmpty()) {
          item {
            Card(modifier = Modifier.fillMaxWidth()) {
              Text(
                text =
                  "No Guest APK registered yet. Select base APK (plus optional split APKs) via SAF, or save the built-in Guest Fixture APK first.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
              )
            }
          }
        } else {
          items(packages, key = { it.virtualPackageId }) { pkg ->
            val pkgInstances = instances.filter { it.virtualPackageId == pkg.virtualPackageId }
            val osInstalled = osInstalledMap[pkg.packageName] == true
            GuestPackageCard(
              pkg = pkg,
              instances = pkgInstances,
              sessionsByInstance = sessionSnapshots.associateBy { it.instanceId },
              osInstalled = osInstalled,
              storageKbProvider = { vm.instanceStorageKb(it) },
              crashProvider = { vm.readLastCrash(it) },
              onCreateEmptyInstance = { vm.createEmptyInstance(pkg.virtualPackageId) },
              onDeletePackage = { confirmAction = PendingConfirmAction.DeletePackage(pkg) },
              onLaunchInstance = { inst -> vm.launchInstance(context, pkg, inst) },
              onRestartInstance = { inst -> vm.restartInstance(context, pkg, inst) },
              onStopInstance = { inst -> vm.stopInstance(inst.instanceId) },
              onClearInstance = { inst -> confirmAction = PendingConfirmAction.ClearData(inst) },
              onDeleteInstance = { inst -> confirmAction = PendingConfirmAction.DeleteInstance(inst) },
            )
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
                    onClick = {
                      exportDiagnosticsLauncher.launch("jvirtu_diagnostics_${System.currentTimeMillis()}.zip")
                    },
                    modifier = Modifier.testTag("export_diagnostics_button"),
                  ) {
                    Text(stringResource(R.string.export_logs_saf))
                  }
                  TextButton(onClick = { vm.clearLogs() }) { Text("Clear") }
                }
              }
              HorizontalDivider()
              val recent = logs.takeLast(30).reversed()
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
  }

  pendingPreview?.let { preview ->
    ImportPreviewDialog(
      preview = preview,
      hostUid = profile.hostUid,
      onConfirm = { vm.confirmImportPreview() },
      onCancel = { vm.cancelImportPreview() },
    )
  }

  if (showInstalledScanner) {
    InstalledAppsDialog(
      candidates = installedApps,
      onSelect = { vm.inspectInstalledAppCandidate(it) },
      onDismiss = { vm.dismissInstalledScanner() },
    )
  }

  when (val action = confirmAction) {
    is PendingConfirmAction.ClearData -> {
      AlertDialog(
        onDismissRequest = { confirmAction = null },
        title = { Text("Clear Instance Data") },
        text = { Text("Delete SharedPreferences, files, and SQLite DB for ${action.instance.displayName}?") },
        confirmButton = {
          TextButton(
            onClick = {
              vm.clearInstanceData(action.instance.instanceId)
              confirmAction = null
            }
          ) { Text("Clear") }
        },
        dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } },
      )
    }
    is PendingConfirmAction.DeleteInstance -> {
      AlertDialog(
        onDismissRequest = { confirmAction = null },
        title = { Text("Delete Instance") },
        text = { Text("Permanently remove ${action.instance.displayName} and its data directory?") },
        confirmButton = {
          TextButton(
            onClick = {
              vm.deleteInstance(action.instance.instanceId)
              confirmAction = null
            }
          ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } },
      )
    }
    is PendingConfirmAction.DeletePackage -> {
      AlertDialog(
        onDismissRequest = { confirmAction = null },
        title = { Text("Delete Virtual Package") },
        text = { Text("Remove ${action.pkg.label} (${action.pkg.packageName}) from JVirtu registry?") },
        confirmButton = {
          TextButton(
            onClick = {
              vm.deletePackageIfUnused(action.pkg.virtualPackageId)
              confirmAction = null
            }
          ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("Cancel") } },
      )
    }
    null -> Unit
  }
}

@Composable
private fun ImportPreviewDialog(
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
        Text(
          text = "${preview.label} (${preview.packageName})",
          fontWeight = FontWeight.Bold,
        )
        Text(
          text =
            "Status: ${preview.conflictStatus.name}\n" +
              "Version: ${preview.versionName} (${preview.versionCode})\n" +
              "minSdk/targetSdk: ${preview.minSdk}/${preview.targetSdk}\n" +
              "ABIs: ${preview.combinedAbis.joinToString()}\n" +
              "Splits: ${if (preview.splits.isEmpty()) "None" else preview.splits.joinToString { it.splitName }}\n" +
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
          text =
            "Trust notice: Only import APKs you trust. Guest code runs inside Host UID $hostUid without an OS-level UID sandbox.",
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
private fun InstalledAppsDialog(
  candidates: List<InstalledAppCandidate>,
  onSelect: (InstalledAppCandidate) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Installed Launcher Apps (Best-Effort)") },
    text = {
      if (candidates.isEmpty()) {
        Text("No other launcher apps visible to JVirtu. Use SAF Import to select APK files directly.")
      } else {
        LazyColumn(
          modifier = Modifier.heightIn(max = 380.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(candidates, key = { it.packageName }) { app ->
            Card(
              modifier = Modifier.fillMaxWidth(),
              onClick = { onSelect(app) },
            ) {
              Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(app.label, fontWeight = FontWeight.SemiBold)
                Text(
                  "${app.packageName} • v${app.versionName} • splits=${app.splitApkPaths.size}",
                  style = MaterialTheme.typography.labelSmall,
                )
                Text(
                  text = if (app.isBaseReadable) "APK readable -> Tap to inspect" else app.unreadableReason.orEmpty(),
                  style = MaterialTheme.typography.labelSmall,
                  color =
                    if (app.isBaseReadable) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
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
private fun GuestPackageCard(
  pkg: VirtualPackageRecord,
  instances: List<VirtualInstanceRecord>,
  sessionsByInstance: Map<String, SessionSnapshot>,
  osInstalled: Boolean,
  storageKbProvider: (String) -> Long,
  crashProvider: (String) -> CrashRecord?,
  onCreateEmptyInstance: () -> Unit,
  onDeletePackage: () -> Unit,
  onLaunchInstance: (VirtualInstanceRecord) -> Unit,
  onRestartInstance: (VirtualInstanceRecord) -> Unit,
  onStopInstance: (VirtualInstanceRecord) -> Unit,
  onClearInstance: (VirtualInstanceRecord) -> Unit,
  onDeleteInstance: (VirtualInstanceRecord) -> Unit,
) {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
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
          if (instances.isEmpty()) {
            IconButton(onClick = onDeletePackage) {
              Icon(Icons.Default.Delete, contentDescription = "Delete unused package")
            }
          }
        }
      }

      Text(
        text =
          "Ver: ${pkg.versionName} (${pkg.versionCode}) | min/target SDK: ${pkg.minSdk}/${pkg.targetSdk}\n" +
            "ABIs: ${pkg.supportedAbisInApk.joinToString()} | Splits: ${pkg.splitNames.size} | Size: ${pkg.apkSizeBytes / 1024} KB\n" +
            "App: ${pkg.applicationClassName ?: "(default)"} | Factory: ${pkg.appComponentFactoryClassName ?: "(default)"}\n" +
            "Launch Activity: ${pkg.launchActivityClassName ?: "(none)"}\n" +
            "Signer SHA-256: ${pkg.signerDigests.firstOrNull()?.take(24)}...",
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
      )

      Button(
        onClick = onCreateEmptyInstance,
        modifier = Modifier.fillMaxWidth().testTag("create_instance_${pkg.virtualPackageId}"),
      ) {
        Icon(Icons.Default.Add, contentDescription = null)
        Spacer(Modifier.padding(4.dp))
        Text("Create Empty Instance")
      }

      instances.forEach { inst ->
        val activeSession = sessionsByInstance[inst.instanceId]
        val crashRecord = activeSession?.lastCrash ?: crashProvider(inst.instanceId)
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(inst.displayName, fontWeight = FontWeight.SemiBold)
              Text(
                "${inst.instanceId} • ${inst.status.name} • ${storageKbProvider(inst.instanceId)} KB" +
                  if (activeSession != null) " • ${activeSession.sessionId} (${activeSession.state.name}, acts=${activeSession.activeActivityCount})"
                  else "",
                style = MaterialTheme.typography.labelSmall,
              )
            }
            if (inst.status == InstanceStatus.CRASHED && !inst.lastError.isNullOrBlank()) {
              Icon(
                Icons.Default.Warning,
                contentDescription = inst.lastError,
                tint = MaterialTheme.colorScheme.error,
              )
            }
          }
          if (activeSession != null && activeSession.adapterProbes.isNotEmpty()) {
            Text(
              text =
                "Runtime Probes: " +
                  activeSession.adapterProbes.joinToString(" | ") { "${it.component}=${it.status.label}" },
              style = MaterialTheme.typography.labelSmall,
              fontFamily = FontFamily.Monospace,
              color =
                if (activeSession.adapterProbes.any { it.status == CompatibilityStatus.BLOCKED })
                  MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (!inst.lastError.isNullOrBlank() || crashRecord != null) {
            Text(
              text =
                "Crash: ${crashRecord?.exceptionClass ?: ""} ${crashRecord?.message ?: inst.lastError.orEmpty()}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            FilledTonalButton(
              onClick = { onLaunchInstance(inst) },
              modifier = Modifier.weight(1f).testTag("launch_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.PlayArrow, contentDescription = null)
              Text("Launch")
            }
            OutlinedButton(
              onClick = { onRestartInstance(inst) },
              modifier = Modifier.weight(1f).testTag("restart_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = null)
              Text("Restart")
            }
            OutlinedButton(
              onClick = { onStopInstance(inst) },
              enabled = inst.status == InstanceStatus.RUNNING,
              modifier = Modifier.weight(1f).testTag("stop_${inst.instanceId}"),
            ) {
              Icon(Icons.Default.Stop, contentDescription = null)
              Text("Stop")
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(onClick = { onClearInstance(inst) }) { Text("Clear Data") }
            IconButton(onClick = { onDeleteInstance(inst) }) {
              Icon(Icons.Default.Delete, contentDescription = "Delete instance")
            }
          }
        }
      }
    }
  }
}
