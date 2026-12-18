package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.model.ClonedAppRecord
import com.example.core.model.ProcessLifecycleState
import com.example.core.model.VirtualProcessRecord
import com.example.core.model.VirtualSpace
import com.example.core.model.VirtualSurfaceMode
import com.example.ui.JVirtuUiState
import com.example.ui.components.AbiChip
import com.example.ui.components.AppIconBadge
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.formatByteSize
import com.example.ui.theme.JVirtuThemeExtras

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpacesScreen(
    state: JVirtuUiState,
    loadIcon: (String) -> Drawable?,
    onSelectSpace: (Int) -> Unit,
    onCreateSpace: () -> Unit,
    onRenameSpace: (Int, String) -> Unit,
    onDeleteSpace: (Int) -> Unit,
    onSyncGms: () -> Unit,
    onImportApkUris: (List<Uri>) -> Unit,
    onStopActiveSpace: () -> Unit,
    onSelectSurfaceMode: (VirtualSurfaceMode) -> Unit,
    onLaunchClone: (ClonedAppRecord) -> Unit,
    onPinShortcut: (ClonedAppRecord) -> Unit,
    onForceStopClone: (Int, String) -> Unit,
    onClearCloneData: (Int, String) -> Unit,
    onRemoveClone: (Int, String) -> Unit,
    onNavigateToCatalog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }
    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            onImportApkUris(uris)
        }
    }

    var inspectedClone by remember { mutableStateOf<ClonedAppRecord?>(null) }
    var pendingDeleteClone by remember { mutableStateOf<ClonedAppRecord?>(null) }
    var pendingClearDataClone by remember { mutableStateOf<ClonedAppRecord?>(null) }
    var pendingDeleteSpace by remember { mutableStateOf<VirtualSpace?>(null) }
    var pendingRenameSpace by remember { mutableStateOf<VirtualSpace?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    val activeSpace = state.activeSpace
    val clones = state.activeSpaceClones

    val launchWithNotifCheck: (ClonedAppRecord) -> Unit = { clone ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
        onLaunchClone(clone)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            SpacesHeaderSection(
                onCreateSpace = onCreateSpace,
                onSyncGms = onSyncGms,
                isMutating = state.isMutating,
            )
        }

        if (state.isBootstrapping || state.isMutating) {
            item {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                )
            }
        }

        item {
            SpaceSlotSwitcher(
                spaces = state.spaces,
                selectedUserId = activeSpace?.userId ?: 0,
                onSelectSpace = onSelectSpace,
                onCreateSpace = onCreateSpace,
            )
        }

        if (activeSpace != null) {
            item {
                ActiveSpaceTelemetryCard(
                    space = activeSpace,
                    onRequestRenameSpace = {
                        renameDraft = activeSpace.label
                        pendingRenameSpace = activeSpace
                    },
                    onRequestDeleteSpace = if (activeSpace.userId > 0) {
                        { pendingDeleteSpace = activeSpace }
                    } else {
                        null
                    },
                )
            }

            item {
                SpaceQuickActionsRow(
                    isMutating = state.isMutating || state.isImportingApk,
                    onInstallApk = {
                        apkPickerLauncher.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/zip",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    },
                    onStopSlot = onStopActiveSpace,
                )
            }
        }

        item {
            SurfaceModeSelectorCard(
                selectedMode = state.selectedSurfaceMode,
                onSelectMode = onSelectSurfaceMode,
            )
        }

        if (clones.isEmpty()) {
            item {
                EmptySpaceCard(onCloneFirstApp = onNavigateToCatalog)
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Aplikasi di ${activeSpace?.label ?: "Virtual 0"}",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "${clones.size} klon",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            items(
                items = clones,
                key = { "${it.userId}:${it.packageName}" },
            ) { clone ->
                val activeProcess = state.activeProcesses["${clone.userId}:${clone.packageName}"]
                ClonedAppCard(
                    clone = clone,
                    process = activeProcess,
                    loadIcon = loadIcon,
                    onLaunch = { launchWithNotifCheck(clone) },
                    onPinShortcut = { onPinShortcut(clone) },
                    onForceStop = { onForceStopClone(clone.userId, clone.packageName) },
                    onInspect = { inspectedClone = clone },
                    onRequestClearData = { pendingClearDataClone = clone },
                    onRequestDelete = { pendingDeleteClone = clone },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    inspectedClone?.let { clone ->
        ModalBottomSheet(
            onDismissRequest = { inspectedClone = null },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            CloneInspectionSheet(
                clone = clone,
                loadIcon = loadIcon,
                onClearData = {
                    inspectedClone = null
                    pendingClearDataClone = clone
                },
                onClose = { inspectedClone = null },
            )
        }
    }

    pendingDeleteClone?.let { clone ->
        AlertDialog(
            onDismissRequest = { pendingDeleteClone = null },
            title = { Text(stringResource(R.string.confirm_remove_title)) },
            text = {
                Text(
                    "${clone.appName} (${clone.packageName}) di Virtual ${clone.userId}: " +
                        stringResource(R.string.confirm_remove_body),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRemoveClone(clone.userId, clone.packageName)
                        pendingDeleteClone = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_remove_clone_button"),
                ) {
                    Text(stringResource(R.string.action_confirm_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteClone = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingClearDataClone?.let { clone ->
        AlertDialog(
            onDismissRequest = { pendingClearDataClone = null },
            title = { Text(stringResource(R.string.confirm_clear_data_title)) },
            text = {
                Text(
                    "${clone.appName} (Virtual ${clone.userId}): " +
                        stringResource(R.string.confirm_clear_data_body),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onClearCloneData(clone.userId, clone.packageName)
                        pendingClearDataClone = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_clear_data_button"),
                ) {
                    Text(stringResource(R.string.action_confirm_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClearDataClone = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingDeleteSpace?.let { space ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSpace = null },
            title = { Text(stringResource(R.string.confirm_delete_space_title)) },
            text = {
                Text(
                    "${space.label} (user/${space.userId}): " +
                        stringResource(R.string.confirm_delete_space_body),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteSpace(space.userId)
                        pendingDeleteSpace = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_delete_space_button"),
                ) {
                    Text(stringResource(R.string.action_confirm_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSpace = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingRenameSpace?.let { space ->
        AlertDialog(
            onDismissRequest = { pendingRenameSpace = null },
            title = { Text(stringResource(R.string.rename_space_title)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.rename_space_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_space_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameSpace(space.userId, renameDraft)
                        pendingRenameSpace = null
                    },
                    enabled = renameDraft.trim().isNotEmpty(),
                    modifier = Modifier.testTag("confirm_rename_space_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRenameSpace = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SpacesHeaderSection(
    onCreateSpace: () -> Unit,
    onSyncGms: () -> Unit,
    isMutating: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.spaces_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.spaces_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onCreateSpace,
                enabled = !isMutating,
                modifier = Modifier.testTag("create_space_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_new_space))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onSyncGms,
                enabled = !isMutating,
                modifier = Modifier.testTag("sync_gms_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_sync_gms))
            }
        }
    }
}

@Composable
private fun SpaceSlotSwitcher(
    spaces: List<VirtualSpace>,
    selectedUserId: Int,
    onSelectSpace: (Int) -> Unit,
    onCreateSpace: () -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(spaces, key = { it.userId }) { space ->
            val selected = space.userId == selectedUserId
            val status = JVirtuThemeExtras.status
            Surface(
                modifier = Modifier
                    .testTag("space_slot_${space.userId}")
                    .clickable { onSelectSpace(space.userId) },
                shape = RoundedCornerShape(16.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surface
                },
                border = BorderStroke(
                    width = if (selected) 1.5.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        status.hairlineBorder
                    },
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Layers,
                        contentDescription = stringResource(R.string.cd_space_icon),
                        tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = space.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = "user/${space.userId} • ${space.clonedCount} app",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            Surface(
                modifier = Modifier
                    .testTag("quick_add_space_chip")
                    .clickable { onCreateSpace() },
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.action_new_space),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "+ Slot",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveSpaceTelemetryCard(
    space: VirtualSpace,
    onRequestRenameSpace: () -> Unit,
    onRequestDeleteSpace: (() -> Unit)?,
) {
    val status = JVirtuThemeExtras.status
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        ),
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_space_card"),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, status.hairlineBorder),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .background(gradient)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = space.label,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "MAC ${space.wifiMacAddress} • /virtual/data/user/${space.userId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val gmsReady = space.gmsSynced && space.gsfSynced
                    StatusPill(
                        text = stringResource(if (gmsReady) R.string.gms_synced_badge else R.string.gms_missing_badge),
                        icon = if (gmsReady) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                        tone = if (gmsReady) PillTone.VERIFIED else PillTone.WARNING,
                        iconContentDescription = stringResource(R.string.cd_gms_status),
                    )
                    IconButton(
                        onClick = onRequestRenameSpace,
                        modifier = Modifier.testTag("rename_space_button_${space.userId}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.action_rename_space),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (onRequestDeleteSpace != null) {
                        IconButton(
                            onClick = onRequestDeleteSpace,
                            modifier = Modifier.testTag("delete_space_button_${space.userId}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.action_delete_space),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TelemetryMiniStat(
                    icon = Icons.Rounded.Security,
                    label = "GMS + GSF Internal",
                    value = if (space.gmsSynced) "Terisolasi Root" else "Host Pending",
                    modifier = Modifier.weight(1f),
                )
                TelemetryMiniStat(
                    icon = Icons.Rounded.SdStorage,
                    label = "Android/data Slot",
                    value = formatByteSize(space.externalBytes),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SpaceQuickActionsRow(
    isMutating: Boolean,
    onInstallApk: () -> Unit,
    onStopSlot: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("space_quick_actions_row"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FilledTonalButton(
            onClick = onInstallApk,
            enabled = !isMutating,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("quick_install_apk_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.UploadFile,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.action_install_apk),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        OutlinedButton(
            onClick = onStopSlot,
            enabled = !isMutating,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("quick_stop_slot_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(stringResource(R.string.action_stop_slot))
        }
    }
}

@Composable
private fun SurfaceModeSelectorCard(
    selectedMode: VirtualSurfaceMode,
    onSelectMode: (VirtualSurfaceMode) -> Unit,
) {
    val status = JVirtuThemeExtras.status
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("surface_mode_selector_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, status.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.surface_mode_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(VirtualSurfaceMode.entries) { mode ->
                    val selected = mode == selectedMode
                    val icon = when (mode) {
                        VirtualSurfaceMode.HOST_CONTAINER -> Icons.Rounded.Layers
                        VirtualSurfaceMode.SEPARATE_TASK_WINDOW -> Icons.AutoMirrored.Rounded.OpenInNew
                        VirtualSurfaceMode.FLOATING_WINDOW -> Icons.Rounded.PictureInPictureAlt
                    }
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("surface_mode_${mode.name}")
                            .clickable { onSelectMode(mode) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else status.hairlineBorder,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMiniStat(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ClonedAppCard(
    clone: ClonedAppRecord,
    process: VirtualProcessRecord?,
    loadIcon: (String) -> Drawable?,
    onLaunch: () -> Unit,
    onPinShortcut: () -> Unit,
    onForceStop: () -> Unit,
    onInspect: () -> Unit,
    onRequestClearData: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val status = JVirtuThemeExtras.status
    val isRunning = process != null && process.state != ProcessLifecycleState.STOPPED

    AnimatedVisibility(
        visible = true,
        enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("cloned_app_card_${clone.packageName}"),
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(
                width = if (isRunning) 1.5.dp else 1.dp,
                color = if (isRunning) status.verified else status.hairlineBorder,
            ),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppIconBadge(packageName = clone.packageName, loadIcon = loadIcon, size = 46.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = clone.appName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${clone.packageName} • v${clone.versionName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onInspect,
                        modifier = Modifier.testTag("inspect_clone_${clone.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = stringResource(R.string.action_launch_stage1_info),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    IconButton(
                        onClick = onRequestClearData,
                        modifier = Modifier.testTag("clear_data_clone_${clone.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CleaningServices,
                            contentDescription = stringResource(R.string.action_clear_clone_data),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    IconButton(
                        onClick = onRequestDelete,
                        modifier = Modifier.testTag("delete_clone_${clone.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.action_remove_clone),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = "UID ${clone.virtualUid}",
                        icon = Icons.Rounded.Memory,
                        tone = PillTone.PRIMARY,
                    )
                    if (clone.splitApkPaths.isNotEmpty()) {
                        StatusPill(
                            text = "Split x${clone.splitApkPaths.size}",
                            icon = Icons.Rounded.Layers,
                            tone = PillTone.PRIMARY,
                            modifier = Modifier.testTag("split_badge_${clone.packageName}"),
                        )
                    }
                    if (isRunning && process != null) {
                        val pidText = if (process.pid > 0) {
                            "PID ${process.pid} • ${process.processSuffix}"
                        } else {
                            "Memulai ${process.processSuffix}…"
                        }
                        StatusPill(
                            text = pidText,
                            icon = Icons.Rounded.CheckCircle,
                            tone = if (process.pid > 0) PillTone.VERIFIED else PillTone.PRIMARY,
                            modifier = Modifier.testTag("pid_badge_${clone.packageName}"),
                        )
                    }
                    clone.supportedAbis.take(2).forEach { abi ->
                        AbiChip(abi = abi)
                    }
                }

                Text(
                    text = "Android/data → virtual/${clone.userId}/${clone.packageName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onLaunch,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("launch_clone_${clone.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_launch_clone))
                    }

                    IconButton(
                        onClick = onPinShortcut,
                        modifier = Modifier.testTag("pin_shortcut_${clone.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PushPin,
                            contentDescription = stringResource(R.string.action_pin_shortcut),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    if (isRunning) {
                        OutlinedButton(
                            onClick = onForceStop,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("force_stop_clone_${clone.packageName}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PowerSettingsNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_force_stop))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySpaceCard(onCloneFirstApp: () -> Unit) {
    val status = JVirtuThemeExtras.status
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("empty_space_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, status.hairlineBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(14.dp)
                        .size(32.dp),
                )
            }
            Text(
                text = stringResource(R.string.empty_space_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.empty_space_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onCloneFirstApp,
                modifier = Modifier.testTag("empty_clone_cta_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_clone_first_app))
            }
        }
    }
}

@Composable
private fun CloneInspectionSheet(
    clone: ClonedAppRecord,
    loadIcon: (String) -> Drawable?,
    onClearData: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIconBadge(packageName = clone.packageName, loadIcon = loadIcon, size = 48.dp)
            Column {
                Text(clone.appName, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${clone.packageName} • Slot Virtual ${clone.userId}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        PathDetailRow(label = "Internal CE (user/${clone.userId})", path = clone.internalDataPath)
        PathDetailRow(label = "Internal DE (user_de/${clone.userId})", path = clone.internalDeDataPath)
        PathDetailRow(label = "External Isolated (Android/data)", path = clone.externalDataPath)

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
        ) {
            Text(
                text = "Isolasi lengkap: direktori CE/DE & Android/data per slot, PLT/GOT I/O native, Resources/LoadedApk, akun, identitas perangkat, serta notifikasi berlabel [Virtual ${clone.userId}].",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(12.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onClearData,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .weight(1f)
                    .testTag("sheet_clear_data_button"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CleaningServices,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_clear_clone_data))
            }

            Button(
                onClick = onClose,
                modifier = Modifier
                    .weight(1f)
                    .testTag("close_inspect_sheet_button"),
            ) {
                Text("Tutup")
            }
        }
    }
}

@Composable
private fun PathDetailRow(label: String, path: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = path,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
