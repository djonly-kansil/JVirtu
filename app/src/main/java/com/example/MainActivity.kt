package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.JVirtuViewModel
import com.example.ui.navigation.IsolationRoute
import com.example.ui.navigation.LauncherRoute
import com.example.ui.navigation.SpacesRoute
import com.example.ui.navigation.WebContainerRoute
import com.example.ui.screens.CreateSpaceDialog
import com.example.ui.screens.IsolationCenterScreen
import com.example.ui.screens.LauncherScreen
import com.example.ui.screens.SpaceManagerScreen
import com.example.ui.screens.WebContainerScreen
import com.example.ui.theme.JVirtuTheme
import com.example.ui.theme.VaultObsidian

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(VaultObsidian.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(VaultObsidian.toArgb())
        )
        setContent {
            JVirtuTheme {
                JVirtuAppRoot()
            }
        }
    }
}

@Composable
fun JVirtuAppRoot(
    viewModel: JVirtuViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateSpaceDialog by remember { mutableStateOf(false) }

    val isInsideWebContainer = currentDestination?.hasRoute<WebContainerRoute>() == true

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (!isInsideWebContainer) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    val isLauncher = currentDestination?.hasRoute<LauncherRoute>() == true
                    val isIsolation = currentDestination?.hasRoute<IsolationRoute>() == true
                    val isSpaces = currentDestination?.hasRoute<SpacesRoute>() == true

                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    NavigationBarItem(
                        selected = isLauncher,
                        onClick = {
                            navController.navigate(LauncherRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (isLauncher) Icons.Rounded.Dashboard else Icons.Outlined.Dashboard,
                                contentDescription = stringResource(R.string.nav_launcher)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_launcher)) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_launcher")
                    )

                    NavigationBarItem(
                        selected = isIsolation,
                        onClick = {
                            navController.navigate(IsolationRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (isIsolation) Icons.Rounded.Shield else Icons.Outlined.Shield,
                                contentDescription = stringResource(R.string.nav_isolation)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_isolation)) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_isolation")
                    )

                    NavigationBarItem(
                        selected = isSpaces,
                        onClick = {
                            navController.navigate(SpacesRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (isSpaces) Icons.Rounded.Layers else Icons.Outlined.Layers,
                                contentDescription = stringResource(R.string.nav_spaces)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_spaces)) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_spaces")
                    )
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
            NavHost(
                navController = navController,
                startDestination = LauncherRoute,
                modifier = if (isInsideWebContainer) Modifier.fillMaxSize() else Modifier.padding(innerPadding)
            ) {
                composable<LauncherRoute> {
                    LauncherScreen(
                        uiState = uiState,
                        onSelectSpace = { viewModel.selectSpace(it) },
                        onOpenCreateSpace = { showCreateSpaceDialog = true },
                        onResumeSpace = { viewModel.toggleSpaceHibernated(it) },
                        onLaunchNativeEntry = { viewModel.launchNativeEntry(it) },
                        onOpenWebContainer = { entry, space ->
                            viewModel.recordWebLaunch(entry)
                            navController.navigate(
                                WebContainerRoute(
                                    entryId = entry.id,
                                    spaceId = space.id,
                                    spaceName = space.name,
                                    displayName = entry.displayName,
                                    url = entry.targetUrl ?: "https://web.whatsapp.com",
                                    webkitProfileName = space.webkitProfileName,
                                    accentColorHex = space.accentColorHex
                                )
                            )
                        },
                        onRemoveEntry = { viewModel.removeClonedEntry(it) },
                        onAddInstalledApp = { viewModel.addInstalledAppToActiveSpace(it) },
                        onAddWebAccount = { name, url -> viewModel.addWebAccountToActiveSpace(name, url) }
                    )
                }

                composable<IsolationRoute> {
                    IsolationCenterScreen(
                        uiState = uiState,
                        onSelectSpace = { viewModel.selectSpace(it) },
                        onOpenCreateSpace = { showCreateSpaceDialog = true },
                        onToggleMute = { viewModel.toggleSpaceMuted(it) },
                        onClearWebData = { viewModel.clearWebDataForSpace(it) },
                        onSendTestPing = { viewModel.sendTestIsolationPing(it) }
                    )
                }

                composable<SpacesRoute> {
                    SpaceManagerScreen(
                        uiState = uiState,
                        onSelectSpace = { spaceId ->
                            viewModel.selectSpace(spaceId)
                            navController.navigate(LauncherRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onToggleHibernate = { viewModel.toggleSpaceHibernated(it) },
                        onDeleteSpace = { viewModel.deleteSpace(it) },
                        onOpenCreateSpace = { showCreateSpaceDialog = true }
                    )
                }

                composable<WebContainerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<WebContainerRoute>()
                    val activeSpace = uiState.spaces.firstOrNull { it.id == route.spaceId }
                    WebContainerScreen(
                        spaceName = route.spaceName,
                        displayName = route.displayName,
                        initialUrl = route.url,
                        webkitProfileName = route.webkitProfileName,
                        accentColorHex = route.accentColorHex,
                        onNavigateBack = { navController.popBackStack() },
                        onLogCookiesCleared = {
                            if (activeSpace != null) {
                                viewModel.clearWebDataForSpace(activeSpace)
                            }
                        }
                    )
                }
            }
        }
    }

    if (showCreateSpaceDialog) {
        CreateSpaceDialog(
            onDismiss = { showCreateSpaceDialog = false },
            onConfirm = { name, colorHex, iconKey ->
                viewModel.createSpace(name, colorHex, iconKey)
                showCreateSpaceDialog = false
            }
        )
    }
}
