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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.engine.CloneShortcutHelper
import com.example.ui.JVirtuViewModel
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

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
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
            LauncherScreen(
                uiState = uiState,
                externalInspectClone = pendingInspectClone,
                onConsumedExternalInspect = { viewModel.consumePendingInspectClone() },
                onAddInstalledApp = { viewModel.cloneInstalledApp(it) },
                onImportApkUri = { uri, onComplete -> viewModel.importApkFromUri(uri, onComplete) },
                onLaunchHostApp = { viewModel.launchHostAppExplicitly(it) },
                onRenameClone = { clone, newAlias -> viewModel.renameClone(clone, newAlias) },
                onClearVirtualCache = { viewModel.clearVirtualCache(it) },
                onCreateShortcut = { viewModel.createHomeShortcut(it) },
                onToggleMuteClone = { viewModel.toggleCloneMuted(it) },
                onDeleteClone = { viewModel.deleteClone(it) },
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}
