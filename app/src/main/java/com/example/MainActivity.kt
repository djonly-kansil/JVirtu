package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Layers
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.JVirtuViewModel
import com.example.ui.screens.CatalogScreen
import com.example.ui.screens.EngineScreen
import com.example.ui.screens.SpacesScreen
import com.example.ui.theme.JVirtuTheme

const val ROUTE_SPACES = "spaces"
const val ROUTE_CATALOG = "catalog"
const val ROUTE_ENGINE = "engine"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val JVirtuDestinations = listOf(
    NavDestination(
        route = ROUTE_SPACES,
        labelRes = R.string.nav_spaces,
        selectedIcon = Icons.Rounded.Layers,
        unselectedIcon = Icons.Outlined.Layers,
        testTag = "nav_spaces_tab",
    ),
    NavDestination(
        route = ROUTE_CATALOG,
        labelRes = R.string.nav_catalog,
        selectedIcon = Icons.Rounded.Apps,
        unselectedIcon = Icons.Outlined.Apps,
        testTag = "nav_catalog_tab",
    ),
    NavDestination(
        route = ROUTE_ENGINE,
        labelRes = R.string.nav_engine,
        selectedIcon = Icons.Rounded.AccountTree,
        unselectedIcon = Icons.Outlined.AccountTree,
        testTag = "nav_engine_tab",
    ),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            JVirtuTheme {
                JVirtuApp()
            }
        }
    }
}

@Composable
fun JVirtuApp(
    viewModel: JVirtuViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_SPACES
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner, state.errorMessage) {
        val message = state.errorMessage ?: state.statusBanner
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearBanner()
        }
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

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
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        JVirtuDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = stringResource(dest.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag),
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
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        JVirtuDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            val label = stringResource(dest.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = label,
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_SPACES,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 840.dp),
                    ) {
                        composable(ROUTE_SPACES) {
                            SpacesScreen(
                                state = state,
                                loadIcon = viewModel::getAppIcon,
                                onSelectSpace = viewModel::selectSpace,
                                onCreateSpace = { viewModel.createSpace() },
                                onRenameSpace = viewModel::renameSpace,
                                onDeleteSpace = viewModel::deleteSpace,
                                onSyncGms = viewModel::syncHostGmsAndGsf,
                                onImportApkUris = viewModel::importApkUrisToActiveSpace,
                                onStopActiveSpace = viewModel::stopActiveSpaceProcesses,
                                onSelectSurfaceMode = viewModel::selectSurfaceMode,
                                onLaunchClone = viewModel::launchClone,
                                onPinShortcut = viewModel::pinCloneShortcut,
                                onForceStopClone = viewModel::forceStopClone,
                                onClearCloneData = viewModel::clearCloneData,
                                onRemoveClone = viewModel::removeClone,
                                onNavigateToCatalog = { navigateTo(ROUTE_CATALOG) },
                            )
                        }
                        composable(ROUTE_CATALOG) {
                            CatalogScreen(
                                state = state,
                                loadIcon = viewModel::getAppIcon,
                                onSearchChange = viewModel::updateSearchQuery,
                                onSelectFilter = viewModel::selectCatalogFilter,
                                onRescan = viewModel::rescanCatalog,
                                onCloneToSlot = viewModel::cloneApp,
                                onCreateSpaceAndClone = viewModel::createSpaceAndClone,
                            )
                        }
                        composable(ROUTE_ENGINE) {
                            EngineScreen(
                                state = state,
                                onVerifyTree = viewModel::refreshDiagnostics,
                                onSyncGms = viewModel::syncHostGmsAndGsf,
                                onInstallHooks = viewModel::installNativeHooks,
                                onSyncRules = viewModel::syncNativeRules,
                                onPathInputChange = viewModel::updatePathTestInput,
                                onRunPathTest = viewModel::runPathTest,
                                onForceStopProcess = viewModel::forceStopClone,
                                onForceStopAll = viewModel::forceStopAllProcesses,
                                onRefreshProcesses = viewModel::refreshProcessTelemetry,
                            )
                        }
                    }
                }
            }
        }
    }
}
