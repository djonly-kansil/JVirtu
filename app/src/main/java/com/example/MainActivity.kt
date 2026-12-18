package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.compat.PlatformProbes
import com.example.registry.VirtualInstanceRecord
import com.example.ui.components.HostActionDialogHost
import com.example.ui.components.ImportPreviewDialog
import com.example.ui.components.InstalledAppsDialog
import com.example.ui.components.PendingHostAction
import com.example.ui.screens.AppsAndInstancesScreen
import com.example.ui.screens.BackupAndLogsScreen
import com.example.ui.screens.PermissionsAndAlertsScreen
import com.example.ui.screens.RuntimeAndMatrixScreen
import com.example.ui.theme.MyApplicationTheme

private enum class HostTab(val labelRes: Int) {
  APPS(R.string.nav_apps),
  RUNTIME(R.string.nav_runtime),
  PERMISSIONS(R.string.nav_permissions),
  BACKUP_LOGS(R.string.nav_backup_logs),
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      MyApplicationTheme {
        JVirtuHostScreen()
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JVirtuHostScreen(vm: PocViewModel = viewModel()) {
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
  val performanceMode by vm.performanceMode.collectAsStateWithLifecycle()
  val telemetry by vm.telemetry.collectAsStateWithLifecycle()
  val networkProbe by vm.networkProbe.collectAsStateWithLifecycle()
  val hardwareProbes by vm.hardwareProbes.collectAsStateWithLifecycle()
  val gmsProbe by vm.gmsProbe.collectAsStateWithLifecycle()
  val gmsStatus by vm.gmsEnvironmentStatus.collectAsStateWithLifecycle()
  val ignoringBatteryOpt by vm.ignoringBatteryOpt.collectAsStateWithLifecycle()
  val selectedPolicyInstance by vm.selectedInstanceForPolicy.collectAsStateWithLifecycle()
  val permissionAudit by vm.permissionAudit.collectAsStateWithLifecycle()
  val hasPostNotificationPerm by vm.hasPostNotificationPerm.collectAsStateWithLifecycle()

  var currentTab by remember { mutableStateOf(HostTab.APPS) }
  var pendingAction by remember { mutableStateOf<PendingHostAction?>(null) }
  var pendingBackupTarget by remember { mutableStateOf<Pair<VirtualInstanceRecord, Boolean>?>(null) }
  var pendingRestoreTarget by remember { mutableStateOf<VirtualInstanceRecord?>(null) }

  val importMultipleApksLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      if (uris.isNotEmpty()) vm.inspectApksFromSaf(uris)
    }

  val exportFixtureLauncher =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { uri -> if (uri != null) vm.exportBuiltInFixtureApk(uri) }

  val exportDiagnosticsLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      if (uri != null) vm.exportDiagnosticsZip(uri)
    }

  val createBackupZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
      val target = pendingBackupTarget
      pendingBackupTarget = null
      if (uri != null && target != null) {
        vm.backupInstance(target.first, target.second, uri)
      }
    }

  val restoreBackupZipLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val target = pendingRestoreTarget
      pendingRestoreTarget = null
      if (uri != null && target != null) {
        vm.restoreInstance(target, uri)
      }
    }

  val requestNotificationPermLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      vm.refreshEnvironment()
    }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useNavigationRail = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        TopAppBar(
          title = {
            Column {
              Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
              Text(stringResource(R.string.poc_subtitle), style = MaterialTheme.typography.labelMedium)
            }
          },
          actions = {
            IconButton(
              onClick = { vm.refreshEnvironment() },
              modifier = Modifier.testTag("refresh_env_button"),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = "Refresh device and runtime state")
            }
          },
        )
      },
      bottomBar = {
        if (!useNavigationRail) {
          NavigationBar {
            HostTab.entries.forEach { tab ->
              NavigationBarItem(
                selected = currentTab == tab,
                onClick = { currentTab = tab },
                icon = { Icon(tabIcon(tab), contentDescription = null) },
                label = { Text(stringResource(tab.labelRes)) },
                modifier = Modifier.testTag("nav_${tab.name.lowercase()}"),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (useNavigationRail) {
          NavigationRail {
            HostTab.entries.forEach { tab ->
              NavigationRailItem(
                selected = currentTab == tab,
                onClick = { currentTab = tab },
                icon = { Icon(tabIcon(tab), contentDescription = null) },
                label = { Text(stringResource(tab.labelRes)) },
                modifier = Modifier.testTag("rail_${tab.name.lowercase()}"),
              )
            }
          }
        }

        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
          importProgress?.let { prog ->
            Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
              Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(prog.stageLabel, style = MaterialTheme.typography.labelMedium)
                LinearProgressIndicator(
                  progress = { prog.fraction.coerceIn(0f, 1f) },
                  modifier = Modifier.fillMaxWidth(),
                )
              }
            }
          }

          statusBanner?.let { msg ->
            Card(
              colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(text = msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.dismissBanner() }) { Text("OK") }
              }
            }
          }

          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when (currentTab) {
              HostTab.APPS ->
                AppsAndInstancesScreen(
                  profile = profile,
                  packages = packages,
                  instances = instances,
                  sessionsByInstance = sessionSnapshots.associateBy { it.instanceId },
                  osInstalledMap = osInstalledMap,
                  breakdownProvider = { vm.instanceStorageBreakdown(it) },
                  crashProvider = { vm.readLastCrash(it) },
                  onImportSafClick = {
                    importMultipleApksLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                  },
                  onSaveFixtureClick = { exportFixtureLauncher.launch("guest_fixture_poc.apk") },
                  onScanInstalledClick = { vm.scanInstalledLauncherApps() },
                  onCreateEmptyInstance = { pkg -> vm.createEmptyInstance(pkg.virtualPackageId) },
                  onDeletePackage = { pkg -> pendingAction = PendingHostAction.DeletePackage(pkg) },
                  onLaunchInstance = { pkg, inst -> vm.launchInstance(context, pkg, inst) },
                  onRestartInstance = { pkg, inst -> vm.restartInstance(context, pkg, inst) },
                  onStopInstance = { inst -> vm.stopInstance(inst.instanceId) },
                  onDuplicateWithData = { inst -> vm.duplicateInstanceWithData(inst) },
                  onRenameInstance = { inst -> pendingAction = PendingHostAction.RenameAndBadge(inst) },
                  onShowStorageDetails = { inst, brk ->
                    pendingAction = PendingHostAction.StorageDetails(inst, brk)
                  },
                  onClearCache = { inst -> pendingAction = PendingHostAction.ClearCache(inst) },
                  onClearData = { inst -> pendingAction = PendingHostAction.ClearData(inst) },
                  onDeleteInstance = { inst -> pendingAction = PendingHostAction.DeleteInstance(inst) },
                )

              HostTab.RUNTIME ->
                RuntimeAndMatrixScreen(
                  profile = profile,
                  sessions = sessionSnapshots,
                  telemetry = telemetry,
                  performanceMode = performanceMode,
                  networkProbe = networkProbe,
                  hardwareProbes = hardwareProbes,
                  gmsProbe = gmsProbe,
                  gmsStatus = gmsStatus,
                  ignoringBatteryOpt = ignoringBatteryOpt,
                  matrix = vm.compatibilityMatrix,
                  onSelectPerformanceMode = { vm.setPerformanceMode(it) },
                  onOpenBatterySettings = { context.startActivity(PlatformProbes.buildBatterySettingsIntent()) },
                  onStopSession = { instanceId -> vm.stopInstance(instanceId) },
                  onToggleVirtualGmsEnabled = { vm.setVirtualGmsEnabled(it) },
                  onToggleVirtualGmsPerSlot = { vm.setVirtualGmsPerSlotIsolation(it) },
                  onProvisionVirtualGms = { vm.provisionVirtualGmsAndGsf() },
                  onImportGmsSafClick = {
                    importMultipleApksLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                  },
                )

              HostTab.PERMISSIONS ->
                PermissionsAndAlertsScreen(
                  instances = instances,
                  selectedInstanceId = selectedPolicyInstance,
                  auditRows = permissionAudit,
                  hasNotificationPerm = hasPostNotificationPerm,
                  onSelectInstance = { vm.selectPolicyInstance(it) },
                  onTogglePolicy = { instId, perm, allowed ->
                    vm.toggleInstancePermissionPolicy(instId, perm, allowed)
                  },
                  onRequestNotificationPerm = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                      requestNotificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                  },
                  onSendTestNotification = { inst -> vm.sendTestInstanceNotification(inst) },
                )

              HostTab.BACKUP_LOGS ->
                BackupAndLogsScreen(
                  instances = instances,
                  logs = logs,
                  onBackupInstance = { inst, includeApk ->
                    pendingBackupTarget = inst to includeApk
                    createBackupZipLauncher.launch("jvirtu_${inst.instanceId}_backup.zip")
                  },
                  onRestoreInstance = { inst ->
                    pendingRestoreTarget = inst
                    restoreBackupZipLauncher.launch(arrayOf("application/zip", "*/*"))
                  },
                  onExportDiagnostics = {
                    exportDiagnosticsLauncher.launch("jvirtu_diagnostics_${System.currentTimeMillis()}.zip")
                  },
                  onClearLogs = { vm.clearLogs() },
                )
            }
          }
        }
      }
    }
  }

  pendingPreview?.let { preview ->
    ImportPreviewDialog(
      preview = preview,
      hostUid = profile.hostUid,
      onMixedSignersConfirmChange = { confirmed -> vm.setMixedSignersConfirmed(confirmed) },
      onSaveReportToLogs = { vm.saveInspectionReportToLogs(preview) },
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

  HostActionDialogHost(
    pendingAction = pendingAction,
    onDismiss = { pendingAction = null },
    onConfirmClearCache = { vm.clearInstanceCache(it.instanceId) },
    onConfirmClearData = { vm.clearInstanceData(it.instanceId) },
    onConfirmDeleteInstance = { vm.deleteInstance(it.instanceId) },
    onConfirmDeletePackage = { vm.deletePackageIfUnused(it.virtualPackageId) },
    onConfirmRenameAndBadge = { inst, newName, colorIdx ->
      vm.renameInstance(inst.instanceId, newName)
      vm.updateBadgeColor(inst.instanceId, colorIdx)
    },
  )
}

private fun tabIcon(tab: HostTab) =
  when (tab) {
    HostTab.APPS -> Icons.Default.Apps
    HostTab.RUNTIME -> Icons.Default.Memory
    HostTab.PERMISSIONS -> Icons.Default.Security
    HostTab.BACKUP_LOGS -> Icons.Default.Backup
  }
