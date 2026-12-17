package com.example.ui

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.ui.components.CloneConfigDialog
import com.example.ui.components.CloneTarget
import com.example.ui.components.ConfirmationDialog
import com.example.ui.screens.BackupRestoreScreen
import com.example.ui.screens.CompatibilityReportScreen
import com.example.ui.screens.GuestDetailScreen
import com.example.ui.screens.ImportApkScreen
import com.example.ui.screens.InstanceManagerScreen
import com.example.ui.screens.LogsDiagnosticsScreen
import com.example.ui.screens.PermissionCenterScreen
import com.example.ui.screens.RuntimeMonitorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VirtualAppsScreen
import com.example.ui.viewmodel.JVirtuViewModel

object JVirtuRoutes {
  const val HOME = "virtual_apps"
  const val IMPORT = "import_apk"
  const val GUEST_DETAIL = "guest_detail"
  const val INSTANCES = "instance_manager"
  const val MONITOR = "runtime_monitor"
  const val PERMISSIONS = "permission_center"
  const val COMPATIBILITY = "compatibility_report"
  const val LOGS = "logs_diagnostics"
  const val BACKUP = "backup_restore"
  const val SETTINGS = "settings"
}

private data class PrimaryNavItem(
  val route: String,
  val label: String,
  val icon: ImageVector,
)

@SuppressLint("UnusedBoxWithConstraintsScope")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JVirtuAppShell(
  viewModel: JVirtuViewModel,
  modifier: Modifier = Modifier,
) {
  val navController = rememberNavController()
  val snackbarHostState = remember { SnackbarHostState() }

  val packages by viewModel.packages.collectAsStateWithLifecycle()
  val instances by viewModel.instances.collectAsStateWithLifecycle()
  val activeSessions by viewModel.activeSessions.collectAsStateWithLifecycle()
  val stagedInspection by viewModel.stagedInspection.collectAsStateWithLifecycle()
  val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
  val deviceDiagnostics by viewModel.deviceDiagnostics.collectAsStateWithLifecycle()
  val permissionEntries by viewModel.permissionEntries.collectAsStateWithLifecycle()
  val compatibilityItems by viewModel.compatibilityItems.collectAsStateWithLifecycle()
  val logs by viewModel.recentLogs.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val processes by viewModel.processSnapshots.collectAsStateWithLifecycle()
  val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
  val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
  val selectedPackageId by viewModel.selectedPackageId.collectAsStateWithLifecycle()
  val selectedInstanceId by viewModel.selectedInstanceId.collectAsStateWithLifecycle()

  var pendingLaunchConfirm by remember {
    mutableStateOf<Pair<VirtualInstanceEntity, VirtualPackageEntity?>?>(null)
  }
  var activeCloneTarget by remember { mutableStateOf<CloneTarget?>(null) }
  var pendingBackupSpec by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
  var pendingDiagIncludeSummary by remember { mutableStateOf(false) }

  LaunchedEffect(statusBanner) {
    statusBanner?.let { msg ->
      snackbarHostState.showSnackbar(msg)
      viewModel.clearStatusBanner()
    }
  }

  val openApkSafLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenMultipleDocuments(),
  ) { uris ->
    if (uris.isNotEmpty()) {
      viewModel.stageApkUris(uris)
      navController.navigate(JVirtuRoutes.IMPORT) {
        launchSingleTop = true
      }
    }
  }

  val exportFixtureLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
  ) { uri ->
    uri?.let { viewModel.exportFixtureApk(it) }
  }

  val createBackupLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri ->
    val spec = pendingBackupSpec
    pendingBackupSpec = null
    if (uri != null && spec != null) {
      viewModel.backupInstance(spec.first, uri, spec.second)
    }
  }

  val restoreBackupLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument(),
  ) { uri ->
    uri?.let { viewModel.restoreBackup(it) }
  }

  val exportDiagnosticsLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/zip"),
  ) { uri ->
    uri?.let { viewModel.exportDiagnostics(it, pendingDiagIncludeSummary) }
  }

  val primaryItems = remember {
    listOf(
      PrimaryNavItem(JVirtuRoutes.HOME, "Clones", Icons.Default.Apps),
      PrimaryNavItem(JVirtuRoutes.INSTANCES, "Manage", Icons.Default.Layers),
      PrimaryNavItem(JVirtuRoutes.MONITOR, "Monitor", Icons.Default.Memory),
      PrimaryNavItem(JVirtuRoutes.COMPATIBILITY, "Matrix", Icons.Default.FactCheck),
      PrimaryNavItem(JVirtuRoutes.LOGS, "Logs", Icons.Default.BugReport),
    )
  }

  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentDest = navBackStackEntry?.destination

  fun navigateSingleTop(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) {
        saveState = true
      }
      launchSingleTop = true
      restoreState = true
    }
  }

  val requestSafeLaunch: (VirtualInstanceEntity, VirtualPackageEntity?) -> Unit = { inst, pkg ->
    pendingLaunchConfirm = inst to pkg
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = {
        TopAppBar(
          title = { Text("JVirtu", style = MaterialTheme.typography.titleLarge) },
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
          ),
          actions = {
            IconButton(
              onClick = { navigateSingleTop(JVirtuRoutes.IMPORT) },
              modifier = Modifier.testTag("top_nav_import"),
            ) {
              Icon(Icons.Default.AddCircleOutline, contentDescription = "Import APK")
            }
            IconButton(
              onClick = { navigateSingleTop(JVirtuRoutes.PERMISSIONS) },
              modifier = Modifier.testTag("top_nav_permissions"),
            ) {
              Icon(Icons.Default.Security, contentDescription = "Permission Center")
            }
            IconButton(
              onClick = { navigateSingleTop(JVirtuRoutes.BACKUP) },
              modifier = Modifier.testTag("top_nav_backup"),
            ) {
              Icon(Icons.Default.Backup, contentDescription = "Backup and Restore")
            }
            IconButton(
              onClick = { navigateSingleTop(JVirtuRoutes.SETTINGS) },
              modifier = Modifier.testTag("top_nav_settings"),
            ) {
              Icon(Icons.Default.Settings, contentDescription = "Settings")
            }
          },
        )
      },
      bottomBar = {
        if (!useRail) {
          NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            primaryItems.forEach { item ->
              val selected = currentDest?.hierarchy?.any { it.route == item.route } == true
              NavigationBarItem(
                selected = selected,
                onClick = { navigateSingleTop(item.route) },
                icon = { Icon(item.icon, contentDescription = item.label) },
                label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.testTag("nav_${item.route}"),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        if (useRail) {
          NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
            primaryItems.forEach { item ->
              val selected = currentDest?.hierarchy?.any { it.route == item.route } == true
              NavigationRailItem(
                selected = selected,
                onClick = { navigateSingleTop(item.route) },
                icon = { Icon(item.icon, contentDescription = item.label) },
                label = { Text(item.label) },
                modifier = Modifier.testTag("rail_${item.route}"),
              )
            }
          }
        }

        NavHost(
          navController = navController,
          startDestination = JVirtuRoutes.HOME,
          modifier = Modifier.weight(1f),
        ) {
          composable(JVirtuRoutes.HOME) {
            val pendingPermCount = remember(permissionEntries) {
              viewModel.pendingRuntimePermissions().size
            }
            VirtualAppsScreen(
              packages = packages,
              instances = instances,
              installedApps = installedApps,
              device = deviceDiagnostics,
              activeSessionCount = activeSessions.size,
              pendingRuntimePermCount = pendingPermCount,
              onPickApkClick = {
                openApkSafLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
              },
              onExportFixtureClick = {
                exportFixtureLauncher.launch("jvirtu_fixture_basic.apk")
              },
              onRescanInstalled = { viewModel.scanInstalledLaunchableApps() },
              onOpenPermissionsClick = { navigateSingleTop(JVirtuRoutes.PERMISSIONS) },
              onOpenPackageDetail = { pkgId ->
                viewModel.selectPackage(pkgId)
                navController.navigate(JVirtuRoutes.GUEST_DETAIL)
              },
              onBatchClonePackage = { pkg ->
                activeCloneTarget = CloneTarget.VirtualPackage(pkg)
              },
              onCloneInstalledApp = { candidate ->
                activeCloneTarget = CloneTarget.InstalledApp(candidate)
              },
              onQuickLaunchInstance = requestSafeLaunch,
              onOpenInstanceManager = { instId ->
                viewModel.selectInstance(instId)
                navigateSingleTop(JVirtuRoutes.INSTANCES)
              },
            )
          }

          composable(JVirtuRoutes.IMPORT) {
            ImportApkScreen(
              stagedInspection = stagedInspection,
              installedApps = installedApps,
              isBusy = isBusy,
              onPickApkViaSaf = {
                openApkSafLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
              },
              onExportFixtureClick = {
                exportFixtureLauncher.launch("jvirtu_fixture_basic.apk")
              },
              onScanInstalledApps = { viewModel.scanInstalledLaunchableApps() },
              onStageInstalledCandidate = { candidate ->
                viewModel.stageInstalledCandidate(candidate)
              },
              onQuickCloneInstalled = { candidate ->
                activeCloneTarget = CloneTarget.InstalledApp(candidate)
              },
              onCommitImport = {
                viewModel.commitStagedImport { pkgId ->
                  viewModel.selectPackage(pkgId)
                  navController.navigate(JVirtuRoutes.GUEST_DETAIL)
                }
              },
              onDiscardStaged = { viewModel.clearStagedInspection() },
            )
          }

          composable(JVirtuRoutes.GUEST_DETAIL) {
            val selectedPkg = packages.firstOrNull { it.virtualPackageId == selectedPackageId }
              ?: packages.firstOrNull()
            val pkgInstances = selectedPkg?.let { p ->
              instances.filter { it.virtualPackageId == p.virtualPackageId }
            }.orEmpty()
            GuestDetailScreen(
              pkg = selectedPkg,
              instances = pkgInstances,
              onBack = { navController.popBackStack() },
              onBatchClonePackage = { pkg ->
                activeCloneTarget = CloneTarget.VirtualPackage(pkg)
              },
              onOpenInstanceManager = { instId ->
                viewModel.selectInstance(instId)
                navigateSingleTop(JVirtuRoutes.INSTANCES)
              },
              onDeletePackage = { pkgId ->
                viewModel.deleteVirtualPackage(pkgId)
                navController.popBackStack()
              },
            )
          }

          composable(JVirtuRoutes.INSTANCES) {
            val pkgMap = remember(packages) { packages.associateBy { it.virtualPackageId } }
            InstanceManagerScreen(
              instances = instances,
              packagesById = pkgMap,
              selectedInstanceId = selectedInstanceId,
              onSelectInstance = { viewModel.selectInstance(it) },
              onCreateEmptyInstance = { viewModel.createEmptyInstance(it) },
              onDuplicateWithData = { viewModel.duplicateInstanceWithData(it) },
              onRenameInstance = { id, name -> viewModel.renameInstance(id, name) },
              onChangeProcessSlot = { id, slot -> viewModel.updateInstanceSlot(id, slot) },
              onLaunchInstance = requestSafeLaunch,
              onStopInstance = { viewModel.stopInstance(it) },
              onRestartInstance = { viewModel.restartInstance(it) },
              onClearCache = { viewModel.clearInstanceCache(it) },
              onClearData = { viewModel.clearInstanceData(it) },
              onDeleteInstance = { viewModel.deleteInstance(it) },
            )
          }

          composable(JVirtuRoutes.MONITOR) {
            RuntimeMonitorScreen(
              activeSessions = activeSessions,
              instances = instances,
              processes = processes,
              device = deviceDiagnostics,
              currentMode = settings.performanceMode,
              onRefresh = { viewModel.refreshDiagnostics() },
              onTrimIdle = { viewModel.trimIdleSessionsNow() },
              onStopInstance = { viewModel.stopInstance(it) },
              onRestartInstance = { viewModel.restartInstance(it) },
            )
          }

          composable(JVirtuRoutes.PERMISSIONS) {
            val pendingRuntime = remember(permissionEntries) {
              viewModel.pendingRuntimePermissions()
            }
            PermissionCenterScreen(
              instances = instances,
              selectedInstanceId = selectedInstanceId ?: instances.firstOrNull()?.instanceId,
              entries = permissionEntries,
              pendingRuntimePermissions = pendingRuntime,
              onSelectInstance = { viewModel.selectInstance(it) },
              onTogglePolicy = { instId, perm, allowed ->
                viewModel.setInstancePermissionPolicy(instId, perm, allowed)
              },
              onPermissionsUpdated = { viewModel.refreshDiagnostics() },
            )
          }

          composable(JVirtuRoutes.COMPATIBILITY) {
            CompatibilityReportScreen(items = compatibilityItems)
          }

          composable(JVirtuRoutes.LOGS) {
            LogsDiagnosticsScreen(
              device = deviceDiagnostics,
              logs = logs,
              onRefreshDiagnostics = { viewModel.refreshDiagnostics() },
              onClearLogs = { viewModel.clearAllLogs() },
              onRequestExportDiagnostics = { includeSummary ->
                pendingDiagIncludeSummary = includeSummary
                exportDiagnosticsLauncher.launch("jvirtu_diagnostics_${System.currentTimeMillis()}.zip")
              },
            )
          }

          composable(JVirtuRoutes.BACKUP) {
            BackupRestoreScreen(
              instances = instances,
              onCreateBackup = { instId, includeApk ->
                pendingBackupSpec = instId to includeApk
                createBackupLauncher.launch("jvirtu_backup_${instId}.zip")
              },
              onRestoreBackup = {
                restoreBackupLauncher.launch(arrayOf("application/zip", "*/*"))
              },
            )
          }

          composable(JVirtuRoutes.SETTINGS) {
            SettingsScreen(
              settings = settings,
              onSelectMode = { viewModel.setPerformanceMode(it) },
              onToggleDynamicAccent = { viewModel.setDynamicAccent(it) },
              onToggleVerboseLogging = { viewModel.setVerboseLogging(it) },
              onChangeMaxCap = { viewModel.setMaxActiveCap(it) },
            )
          }
        }
      }
    }
  }

  pendingLaunchConfirm?.let { (inst, pkg) ->
    ConfirmationDialog(
      title = "Launch Virtual Instance?",
      message = buildString {
        appendLine("Instance: ${inst.displayName}")
        appendLine("Package: ${pkg?.packageName ?: inst.virtualPackageId}")
        appendLine("Signer SHA-256: ${pkg?.signerSha256?.take(24) ?: "unknown"}...")
        appendLine("Process Slot: ${inst.preferredProcessSlot}")
        append("Warning: Guest code executes under JVirtu Host UID (com.jvirtu.virtual). Only run APKs you trust.")
      },
      confirmLabel = "Launch Guest",
      onConfirm = {
        pendingLaunchConfirm = null
        viewModel.launchInstance(inst.instanceId)
      },
      onDismiss = { pendingLaunchConfirm = null },
    )
  }

  activeCloneTarget?.let { target ->
    val existingPkg = packages.firstOrNull { it.packageName == target.packageName }
    val existingForTarget = existingPkg?.let { p ->
      instances.filter { it.virtualPackageId == p.virtualPackageId }
    }.orEmpty()
    CloneConfigDialog(
      target = target,
      existingInstances = existingForTarget,
      onConfirmClone = { count, labelPrefix, accentHex, slot, copyFromId ->
        activeCloneTarget = null
        when (target) {
          is CloneTarget.InstalledApp -> {
            viewModel.cloneInstalledAppBatch(
              candidate = target.candidate,
              count = count,
              customLabelPrefix = labelPrefix,
              accentColorHex = accentHex,
              preferredSlot = slot,
              copyFromInstanceId = copyFromId,
            )
          }
          is CloneTarget.VirtualPackage -> {
            viewModel.batchCreateClonesForPackage(
              virtualPackageId = target.pkg.virtualPackageId,
              count = count,
              customLabelPrefix = labelPrefix,
              accentColorHex = accentHex,
              preferredSlot = slot,
              copyFromInstanceId = copyFromId,
            )
          }
        }
      },
      onDismiss = { activeCloneTarget = null },
    )
  }
}
