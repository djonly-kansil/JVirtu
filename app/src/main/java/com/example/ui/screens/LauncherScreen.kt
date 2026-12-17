package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ClonedAppEntity
import com.example.data.ClonedEntryType
import com.example.engine.InstalledAppInfo
import com.example.engine.InstalledAppsHelper
import com.example.ui.JVirtuUiState
import com.example.ui.components.ClonedAppGridTile
import com.example.ui.components.SingleSpaceVaultBanner
import com.example.ui.components.slotAccentColor
import com.example.ui.theme.ElectricCyan

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherScreen(
    uiState: JVirtuUiState,
    onLaunchNativeClone: (ClonedAppEntity) -> Unit,
    onOpenWebContainer: (ClonedAppEntity) -> Unit,
    onAddInstalledApp: (InstalledAppInfo) -> Unit,
    onAddWebAccount: (String, String) -> Unit,
    onRenameClone: (ClonedAppEntity, String) -> Unit,
    onClearVirtualCache: (ClonedAppEntity) -> Unit,
    onCreateShortcut: (ClonedAppEntity) -> Unit,
    onToggleMuteClone: (ClonedAppEntity) -> Unit,
    onSendTestPing: (ClonedAppEntity) -> Unit,
    onDeleteClone: (ClonedAppEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    var showPickerSheet by remember { mutableStateOf(false) }
    var actionTargetClone by remember { mutableStateOf<ClonedAppEntity?>(null) }
    var renameTargetClone by remember { mutableStateOf<ClonedAppEntity?>(null) }
    var deleteTargetClone by remember { mutableStateOf<ClonedAppEntity?>(null) }

    val activeSlotCount = remember(uiState.clones) {
        uiState.clones.map { it.virtualSlot }.distinct().size
    }
    val totalStorageBytes = uiState.virtualTree?.totalBytes ?: 0L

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
                    totalStorageBytes = totalStorageBytes,
                    multiProfileSupported = uiState.multiProfileSupported,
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
                        onLaunch = {
                            if (clone.entryType == ClonedEntryType.WEB_CONTAINER.name) {
                                onOpenWebContainer(clone)
                            } else {
                                onLaunchNativeClone(clone)
                            }
                        },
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
                onCloneInstalledApp = { app ->
                    onAddInstalledApp(app)
                    showPickerSheet = false
                },
                onCloneWebAccount = { name, url ->
                    onAddWebAccount(name, url)
                    showPickerSheet = false
                }
            )
        }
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
                onToggleMuteClick = {
                    onToggleMuteClone(latestClone)
                },
                onSendTestPingClick = {
                    onSendTestPing(latestClone)
                },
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
    onCloneInstalledApp: (InstalledAppInfo) -> Unit,
    onCloneWebAccount: (String, String) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }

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
                modifier = Modifier.testTag("picker_tab_web"),
                text = { Text(stringResource(R.string.picker_tab_web), maxLines = 1) }
            )
        }

        if (selectedTab == 0) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.picker_search_apps)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null
                    )
                },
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else if (filteredApps.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(350.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredApps, key = { it.packageName }) { app ->
                        val count = cloneCountFor(app.packageName)
                        val nextSlot = nextSlotFor(app.packageName)
                        val nextColor = slotAccentColor(nextSlot)

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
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
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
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
                                        text = app.label,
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
                                        color = if (count > 0) nextColor else MaterialTheme.colorScheme.onSurfaceVariant,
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "presets_header") {
                    Text(
                        text = stringResource(R.string.picker_web_presets),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                items(InstalledAppsHelper.webAppPresets, key = { it.id }) { preset ->
                    val hostKey = Uri.parse(preset.url).host?.removePrefix("www.") ?: preset.id
                    val count = cloneCountFor(hostKey)
                    val nextSlot = nextSlotFor(hostKey)
                    val nextColor = slotAccentColor(nextSlot)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("preset_${preset.id}")
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                onCloneWebAccount(preset.title, preset.url)
                            },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                tint = nextColor,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = if (count > 0) {
                                        "${stringResource(R.string.picker_cloned_count_format, count)} • ${stringResource(R.string.picker_next_slot_format, nextSlot)}"
                                    } else {
                                        preset.url
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (count > 0) nextColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = nextColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "v$nextSlot",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = nextColor,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                item(key = "custom_web_form") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.picker_web_custom_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            OutlinedTextField(
                                value = customName,
                                onValueChange = { customName = it },
                                label = { Text(stringResource(R.string.picker_web_name_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_web_name_input")
                            )
                            OutlinedTextField(
                                value = customUrl,
                                onValueChange = { customUrl = it },
                                label = { Text(stringResource(R.string.picker_web_url_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_web_url_input")
                            )
                            Button(
                                onClick = { onCloneWebAccount(customName, customUrl) },
                                enabled = customName.isNotBlank() && customUrl.isNotBlank(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("create_custom_web_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricCyan,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            ) {
                                Text(stringResource(R.string.picker_add_web_button))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloneActionsSheetContent(
    clone: ClonedAppEntity,
    onRenameClick: () -> Unit,
    onClearCacheClick: () -> Unit,
    onCreateShortcutClick: () -> Unit,
    onToggleMuteClick: () -> Unit,
    onSendTestPingClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val slotColor = slotAccentColor(clone.virtualSlot)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = slotColor.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, slotColor.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "v${clone.virtualSlot}",
                    style = MaterialTheme.typography.titleMedium,
                    color = slotColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = clone.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "virtual/${clone.virtualSlot}/${clone.packageKey}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        ActionSheetRow(
            icon = Icons.Rounded.Edit,
            title = stringResource(R.string.action_sheet_rename),
            onClick = onRenameClick,
            testTag = "action_rename"
        )
        ActionSheetRow(
            icon = Icons.Rounded.CleaningServices,
            title = stringResource(R.string.action_sheet_clear_cache),
            onClick = onClearCacheClick,
            testTag = "action_clear_cache"
        )
        ActionSheetRow(
            icon = Icons.Rounded.AddToHomeScreen,
            title = stringResource(R.string.action_sheet_create_shortcut),
            onClick = onCreateShortcutClick,
            testTag = "action_create_shortcut"
        )

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (clone.isNotificationsMuted) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = slotColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.action_sheet_mute_notif),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                Switch(
                    checked = clone.isNotificationsMuted,
                    onCheckedChange = { onToggleMuteClick() },
                    modifier = Modifier.testTag("action_mute_switch")
                )
            }
        }

        ActionSheetRow(
            icon = Icons.Rounded.NotificationsActive,
            title = stringResource(R.string.action_sheet_test_notif),
            onClick = onSendTestPingClick,
            testTag = "action_test_notif"
        )
        ActionSheetRow(
            icon = Icons.Rounded.DeleteOutline,
            title = stringResource(R.string.action_sheet_delete),
            tint = MaterialTheme.colorScheme.error,
            onClick = onDeleteClick,
            testTag = "action_delete_clone"
        )
    }
}

@Composable
private fun ActionSheetRow(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    testTag: String,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onBackground
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = tint
            )
        }
    }
}

@Composable
private fun RenameAliasDialog(
    initialAlias: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var alias by remember(initialAlias) { mutableStateOf(initialAlias) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_rename_title)) },
        text = {
            OutlinedTextField(
                value = alias,
                onValueChange = { alias = it },
                label = { Text(stringResource(R.string.action_rename_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_alias_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(alias) },
                enabled = alias.isNotBlank(),
                modifier = Modifier.testTag("confirm_rename_button")
            ) {
                Text(stringResource(R.string.action_rename_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
