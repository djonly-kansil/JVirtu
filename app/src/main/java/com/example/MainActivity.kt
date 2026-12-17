package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.CloneShortcutHelper
import com.example.ui.JVirtuViewModel
import com.example.ui.screens.AuditScreen
import com.example.ui.screens.ContainerTestScreen
import com.example.ui.screens.LauncherScreen
import com.example.ui.theme.JVirtuTheme
import com.example.ui.theme.VaultObsidian

class MainActivity : ComponentActivity() {

    private var shortcutCloneIdState = mutableLongStateOf(-1L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractShortcutExtra(intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(VaultObsidian.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(VaultObsidian.toArgb())
        )
        setContent {
            JVirtuTheme {
                JVirtuAppRoot(
                    pendingShortcutCloneId = shortcutCloneIdState.longValue,
                    onShortcutHandled = { shortcutCloneIdState.longValue = -1L }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractShortcutExtra(intent)
    }

    private fun extractShortcutExtra(intent: Intent?) {
        val cloneId = intent?.getLongExtra(CloneShortcutHelper.EXTRA_LAUNCH_CLONE_ID, -1L) ?: -1L
        if (cloneId > 0L) {
            shortcutCloneIdState.longValue = cloneId
        }
    }
}

@Composable
fun JVirtuAppRoot(
    pendingShortcutCloneId: Long = -1L,
    onShortcutHandled: () -> Unit = {},
    viewModel: JVirtuViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pendingInspectClone by viewModel.pendingInspectClone.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    BackHandler(enabled = selectedTab != 0) {
        selectedTab = 0
    }

    LaunchedEffect(pendingShortcutCloneId) {
        if (pendingShortcutCloneId > 0L) {
            viewModel.handleShortcutIntent(pendingShortcutCloneId)
            onShortcutHandled()
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    val navLabels = listOf(
        stringResource(R.string.nav_launcher),
        stringResource(R.string.nav_audit),
        stringResource(R.string.nav_diagnostics)
    )
    val navSelectedIcons = listOf(Icons.Rounded.Apps, Icons.Rounded.Security, Icons.Rounded.Science)
    val navUnselectedIcons = listOf(Icons.Outlined.Apps, Icons.Outlined.Security, Icons.Outlined.Science)
    val navTags = listOf("nav_launcher", "nav_audit", "nav_diagnostics")

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        navLabels.forEachIndexed { idx, label ->
                            NavigationBarItem(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                modifier = Modifier.testTag(navTags[idx]),
                                icon = {
                                    Icon(
                                        imageVector = if (selectedTab == idx) navSelectedIcons[idx] else navUnselectedIcons[idx],
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, maxLines = 1) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            if (uiState.isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            modifier = Modifier.fillMaxHeight(),
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            navLabels.forEachIndexed { idx, label ->
                                NavigationRailItem(
                                    selected = selectedTab == idx,
                                    onClick = { selectedTab = idx },
                                    modifier = Modifier.testTag(navTags[idx]),
                                    icon = {
                                        Icon(
                                            imageVector = if (selectedTab == idx) navSelectedIcons[idx] else navUnselectedIcons[idx],
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label, maxLines = 1) }
                                )
                            }
                        }
                    }

                    when (selectedTab) {
                        0 -> LauncherScreen(
                            uiState = uiState,
                            externalInspectClone = pendingInspectClone,
                            onConsumedExternalInspect = { viewModel.consumePendingInspectClone() },
                            onAddInstalledApp = { viewModel.cloneInstalledApp(it) },
                            onImportApkUris = { uris, onComplete -> viewModel.importApkUris(uris, onComplete) },
                            onLaunchContainer = { viewModel.launchCloneInIsolatedContainer(it) },
                            onLaunchHostApp = { viewModel.launchHostAppExplicitly(it) },
                            onRenameClone = { clone, newAlias -> viewModel.renameClone(clone, newAlias) },
                            onClearVirtualCache = { viewModel.clearVirtualCache(it) },
                            onCreateShortcut = { viewModel.createHomeShortcut(it) },
                            onToggleMuteClone = { viewModel.toggleCloneMuted(it) },
                            onDeleteClone = { viewModel.deleteClone(it) },
                            modifier = Modifier.weight(1f)
                        )

                        1 -> AuditScreen(
                            deviceSnapshot = uiState.deviceSnapshot,
                            frameworkAudit = uiState.frameworkAudit,
                            componentAudit = uiState.componentAudit,
                            modifier = Modifier.weight(1f)
                        )

                        else -> ContainerTestScreen(
                            uiState = uiState,
                            onInstallJVirtuClone = { viewModel.installJVirtuSelfClone() },
                            onRunFullSuite = { viewModel.runFullContainerSuite(it) },
                            onLaunchStubActivity = { viewModel.launchCloneInIsolatedContainer(it) },
                            onRunCrashContainment = { viewModel.runCrashContainmentTest(it) },
                            onRefreshProcesses = { viewModel.refreshProcessSnapshots() },
                            onClearReports = { viewModel.clearDiagnosticReports() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
