package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ClonedAppEntity
import com.example.engine.InstalledAppInfo
import com.example.ui.JVirtuUiState
import com.example.ui.components.ClonedAppGridTile
import com.example.ui.components.SingleSpaceVaultBanner
import com.example.ui.components.slotAccentColor
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.IsolationEmerald

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherScreen(
    uiState: JVirtuUiState,
    externalInspectClone: ClonedAppEntity?,
    onConsumedExternalInspect: () -> Unit,
    onAddInstalledApp: (InstalledAppInfo) -> Unit,
    onImportApkUris: (List<Uri>, onComplete: () -> Unit) -> Unit,
    onLaunchContainer: (ClonedAppEntity) -> Unit,
    onLaunchHostApp: (ClonedAppEntity) -> Unit,
    onRenameClone: (ClonedAppEntity, String) -> Unit,
    onClearVirtualCache: (ClonedAppEntity) -> Unit,
    onCreateShortcut: (ClonedAppEntity) -> Unit,
    onToggleMuteClone: (ClonedAppEntity) -> Unit,
    onDeleteClone: (ClonedAppEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var showPickerSheet by remember { mutableStateOf(false) }
    var actionTargetClone by remember { mutableStateOf<ClonedAppEntity?>(null) }
    var runtimeInspectClone by remember { mutableStateOf<ClonedAppEntity?>(null) }
    var renameTargetClone by remember { mutableStateOf<ClonedAppEntity?>(null) }
    var deleteTargetClone by remember { mutableStateOf<ClonedAppEntity?>(null) }

    LaunchedEffect(externalInspectClone) {
        if (externalInspectClone != null) {
            runtimeInspectClone = externalInspectClone
            onConsumedExternalInspect()
        }
    }

    val activeSlotCount = remember(uiState.clones) {
        uiState.clones.map { it.virtualSlot }.distinct().size
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "vault_banner") {
                SingleSpaceVaultBanner(
                    cloneCount = uiState.clones.size,
                    activeSlotCount = activeSlotCount,
                    virtualRootDisplayPath = uiState.virtualRootDisplayPath,
                    totalVirtualBytes = uiState.totalVirtualBytes,
                    onAddCloneClick = { showPickerSheet = true }
                )
            }

            if (uiState.clones.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "empty_clones") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(42.dp)
                            )
                            Text(
                                text = stringResource(R.string.launcher_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = stringResource(R.string.launcher_empty_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = { showPickerSheet = true },
                                modifier = Modifier.testTag("empty_add_clone_button"),
                                border = BorderStroke(1.dp, ElectricCyan)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.launcher_add_clone),
                                    color = ElectricCyan
                                )
                            }
                        }
                    }
                }
            } else {
                items(uiState.clones, key = { it.id }) { clone ->
                    ClonedAppGridTile(
                        clone = clone,
                        onInspectOrLaunch = { runtimeInspectClone = clone },
                        onOpenActions = { actionTargetClone = clone }
                    )
                }

                item(span = { GridItemSpan(maxLineSpan) }, key = "long_press_hint") {
                    Text(
                        text = stringResource(R.string.launcher_long_press_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    )
                }
            }
        }
    }

    if (showPickerSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPickerSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            ClonePickerContent(
                existingClones = uiState.clones,
                installedApps = uiState.installedApps,
                isLoadingApps = uiState.isLoadingApps,
                isImportingApk = uiState.isImportingApk,
                onCloneInstalledApp = { app ->
                    onAddInstalledApp(app)
                    showPickerSheet = false
                },
                onImportApkUris = { uris ->
                    onImportApkUris(uris) {
                        showPickerSheet = false
                    }
                }
            )
        }
    }

    runtimeInspectClone?.let { clone ->
        CloneRuntimeStatusDialog(
            clone = clone,
            onDismiss = { runtimeInspectClone = null },
            onLaunchContainer = {
                runtimeInspectClone = null
                onLaunchContainer(clone)
            },
            onOpenHostApp = {
                runtimeInspectClone = null
                onLaunchHostApp(clone)
            }
        )
    }

    actionTargetClone?.let { selectedClone ->
        val latestClone = uiState.clones.firstOrNull { it.id == selectedClone.id } ?: selectedClone
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { actionTargetClone = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            CloneActionsSheetContent(
                clone = latestClone,
                onRenameClick = {
                    actionTargetClone = null
                    renameTargetClone = latestClone
                },
                onClearCacheClick = {
                    actionTargetClone = null
                    onClearVirtualCache(latestClone)
                },
                onCreateShortcutClick = {
                    actionTargetClone = null
                    onCreateShortcut(latestClone)
                },
                onToggleMuteClick = { onToggleMuteClone(latestClone) },
                onDeleteClick = {
                    actionTargetClone = null
                    deleteTargetClone = latestClone
                }
            )
        }
    }

    renameTargetClone?.let { target ->
        RenameAliasDialog(
            initialAlias = target.displayName,
            onDismiss = { renameTargetClone = null },
            onConfirm = { newName ->
                onRenameClone(target, newName)
                renameTargetClone = null
            }
        )
    }

    deleteTargetClone?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTargetClone = null },
            title = { Text(stringResource(R.string.action_delete_confirm_title, target.displayName)) },
            text = {
                Text(
                    stringResource(
                        R.string.action_delete_confirm_msg,
                        target.virtualSlot,
                        target.packageKey
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteClone(target)
                        deleteTargetClone = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(stringResource(R.string.action_delete_confirm_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetClone = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun ClonePickerContent(
    existingClones: List<ClonedAppEntity>,
    installedApps: List<InstalledAppInfo>,
    isLoadingApps: Boolean,
    isImportingApk: Boolean,
    onCloneInstalledApp: (InstalledAppInfo) -> Unit,
    onImportApkUris: (List<Uri>) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    val singleOrArchiveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) onImportApkUris(listOf(uri))
        }
    )

    val multiSplitLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            if (uris.isNotEmpty()) onImportApkUris(uris)
        }
    )

    fun nextSlotFor(packageKey: String): Int {
        val used = existingClones.filter { it.packageKey == packageKey }.map { it.virtualSlot }.toSet()
        var candidate = 0
        while (used.contains(candidate)) candidate++
        return candidate
    }

    fun cloneCountFor(packageKey: String): Int {
        return existingClones.count { it.packageKey == packageKey }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.picker_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.clip(RoundedCornerShape(14.dp))
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                modifier = Modifier.testTag("picker_tab_apps"),
                text = { Text(stringResource(R.string.picker_tab_apps), maxLines = 1) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                modifier = Modifier.testTag("picker_tab_import_apk"),
                text = { Text(stringResource(R.string.picker_tab_import_apk), maxLines = 1) }
            )
        }

        if (selectedTab == 0) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.picker_search_apps)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_installed_apps_input")
            )

            val filteredApps = remember(installedApps, searchQuery) {
                if (searchQuery.isBlank()) installedApps
                else installedApps.filter {
                    it.label.contains(searchQuery, ignoreCase = true) ||
                        it.packageName.contains(searchQuery, ignoreCase = true)
                }
            }

            if (isLoadingApps) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else if (filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.picker_no_apps_found),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(350.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        val count = cloneCountFor(app.packageName)
                        val nextSlot = nextSlotFor(app.packageName)
                        val nextColor = if (app.isSelfHostApp) IsolationEmerald else slotAccentColor(nextSlot)

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            border = BorderStroke(
                                1.dp,
                                if (app.isSelfHostApp) IsolationEmerald.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                if (app.icon != null) {
                                    Image(
                                        bitmap = app.icon,
                                        contentDescription = app.label,
                                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Apps,
                                        contentDescription = app.label,
                                        modifier = Modifier.size(36.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (app.isSelfHostApp) "${app.label} (Uji Virtual)" else app.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (count > 0) {
                                            "${stringResource(R.string.picker_cloned_count_format, count)} • ${stringResource(R.string.picker_next_slot_format, nextSlot)}"
                                        } else {
                                            app.packageName
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (count > 0 || app.isSelfHostApp) nextColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Button(
                                    onClick = { onCloneInstalledApp(app) },
                                    modifier = Modifier.testTag("clone_app_${app.packageName}"),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = nextColor,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                ) {
                                    Text(
                                        text = "${stringResource(R.string.picker_clone_action)} v$nextSlot",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = stringResource(R.string.picker_import_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.picker_import_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )

                    if (isImportingApk) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = ElectricCyan
                            )
                            Text(
                                text = stringResource(R.string.picker_import_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                color = ElectricCyan
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                singleOrArchiveLauncher.launch(
                                    arrayOf(
                                        "application/vnd.android.package-archive",
                                        "application/zip",
                                        "application/octet-stream"
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxWidth().testTag("select_apk_file_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCyan,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.picker_import_button))
                        }

                        OutlinedButton(
                            onClick = {
                                multiSplitLauncher.launch(arrayOf("application/vnd.android.package-archive"))
                            },
                            modifier = Modifier.fillMaxWidth().testTag("select_split_apks_button"),
                            border = BorderStroke(1.dp, ElectricCyan)
                        ) {
                            Text(
                                text = stringResource(R.string.picker_import_multi_button),
                                color = ElectricCyan
                            )
                        }
                    }
                }
            }
        }
    }
}
