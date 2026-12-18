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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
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
        Stage1PocScreen()
      }
    }
  }
}

private sealed interface PendingConfirmAction {
  data class ClearData(val instance: VirtualInstanceRecord) : PendingConfirmAction

  data class DeleteInstance(val instance: VirtualInstanceRecord) : PendingConfirmAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Stage1PocScreen(vm: PocViewModel = viewModel()) {
  val context = LocalContext.current
  val profile by vm.deviceProfile.collectAsStateWithLifecycle()
  val packages by vm.packages.collectAsStateWithLifecycle()
  val instances by vm.instances.collectAsStateWithLifecycle()
  val logs by vm.logs.collectAsStateWithLifecycle()
  val sessionSnapshots by vm.sessionSnapshots.collectAsStateWithLifecycle()
  val osInstalledMap by vm.osInstalledByPackage.collectAsStateWithLifecycle()
  val statusBanner by vm.statusBanner.collectAsStateWithLifecycle()
  val isBusy by vm.isBusy.collectAsStateWithLifecycle()

  var confirmAction by remember { mutableStateOf<PendingConfirmAction?>(null) }

  val importApkLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) vm.importApkViaSaf(uri)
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
        if (isBusy) {
          item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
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
              Text("Stage 1 APK Import (SAF)", style = MaterialTheme.typography.titleMedium)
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
                    importApkLauncher.launch(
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
            }
          }
        }

        if (packages.isEmpty()) {
          item {
            Card(modifier = Modifier.fillMaxWidth()) {
              Text(
                text =
                  "No Guest APK imported yet. Save the separate Guest Fixture APK via SAF, then import it via Import APK (SAF).",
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
    null -> Unit
  }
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
      }

      Text(
        text =
          "Ver: ${pkg.versionName} (${pkg.versionCode}) | min/target SDK: ${pkg.minSdk}/${pkg.targetSdk}\n" +
            "ABIs: ${pkg.supportedAbisInApk.joinToString()} | Size: ${pkg.apkSizeBytes / 1024} KB\n" +
            "App: ${pkg.applicationClassName ?: "(default)"}\n" +
            "Factory: ${pkg.appComponentFactoryClassName ?: "(default)"}\n" +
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
