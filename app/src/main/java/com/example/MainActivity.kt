package com.example

import android.content.Intent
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
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FolderCopy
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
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
import com.example.engine.CloneShortcutHelper
import com.example.ui.JVirtuViewModel
import com.example.ui.navigation.LauncherRoute
import com.example.ui.navigation.StorageRoute
import com.example.ui.navigation.WebContainerRoute
import com.example.ui.screens.LauncherScreen
import com.example.ui.screens.StorageIsolationScreen
import com.example.ui.screens.WebContainerScreen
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
    val pendingShortcutClone by viewModel.pendingShortcutClone.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }

    val isInsideWebContainer = currentDestination?.hasRoute<WebContainerRoute>() == true

    LaunchedEffect(pendingShortcutCloneId) {
        if (pendingShortcutCloneId > 0L) {
            viewModel.handleShortcutIntent(pendingShortcutCloneId)
            onShortcutHandled()
        }
    }

    LaunchedEffect(pendingShortcutClone) {
        val target = pendingShortcutClone ?: return@LaunchedEffect
        viewModel.recordWebLaunch(target)
        navController.navigate(
            WebContainerRoute(
                cloneId = target.id,
                virtualSlot = target.virtualSlot,
                packageKey = target.packageKey,
                displayName = target.displayName,
                url = target.targetUrl ?: "https://web.whatsapp.com",
                webkitProfileName = target.webkitProfileName
            )
        )
        viewModel.consumePendingShortcutClone()
    }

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
                    val isStorage = currentDestination?.hasRoute<StorageRoute>() == true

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
                        selected = isStorage,
                        onClick = {
                            navController.navigate(StorageRoute) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (isStorage) Icons.Rounded.FolderCopy else Icons.Outlined.FolderCopy,
                                contentDescription = stringResource(R.string.nav_storage)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_storage)) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_storage")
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
                        onLaunchNativeClone = { viewModel.launchNativeClone(it) },
                        onOpenWebContainer = { clone ->
                            viewModel.recordWebLaunch(clone)
                            navController.navigate(
                                WebContainerRoute(
                                    cloneId = clone.id,
                                    virtualSlot = clone.virtualSlot,
                                    packageKey = clone.packageKey,
                                    displayName = clone.displayName,
                                    url = clone.targetUrl ?: "https://web.whatsapp.com",
                                    webkitProfileName = clone.webkitProfileName
                                )
                            )
                        },
                        onAddInstalledApp = { viewModel.cloneInstalledApp(it) },
                        onAddWebAccount = { name, url -> viewModel.cloneWebAccount(name, url) },
                        onRenameClone = { clone, newAlias -> viewModel.renameClone(clone, newAlias) },
                        onClearVirtualCache = { viewModel.clearVirtualCache(it) },
                        onCreateShortcut = { viewModel.createHomeShortcut(it) },
                        onToggleMuteClone = { viewModel.toggleCloneMuted(it) },
                        onSendTestPing = { viewModel.sendTestIsolationPing(it) },
                        onDeleteClone = { viewModel.deleteClone(it) }
                    )
                }

                composable<StorageRoute> {
                    StorageIsolationScreen(
                        uiState = uiState,
                        onRefreshTree = { viewModel.refreshVirtualTree() },
                        onClearSlotCache = { slot, pkg -> viewModel.clearVirtualCacheByPath(slot, pkg) }
                    )
                }

                composable<WebContainerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<WebContainerRoute>()
                    val matchingClone = uiState.clones.firstOrNull { it.id == route.cloneId }
                    WebContainerScreen(
                        virtualSlot = route.virtualSlot,
                        displayName = route.displayName,
                        initialUrl = route.url,
                        webkitProfileName = route.webkitProfileName,
                        onNavigateBack = { navController.popBackStack() },
                        onClearSlotCacheAndCookies = {
                            if (matchingClone != null) {
                                viewModel.clearVirtualCache(matchingClone)
                            } else {
                                viewModel.clearVirtualCacheByPath(route.virtualSlot, route.packageKey)
                            }
                        }
                    )
                }
            }
        }
    }
}
