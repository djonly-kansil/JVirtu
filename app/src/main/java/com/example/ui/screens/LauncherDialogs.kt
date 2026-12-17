package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ClonedAppEntity
import com.example.engine.InstalledAppsHelper
import com.example.engine.VirtualFsManager
import com.example.ui.components.slotAccentColor
import com.example.ui.theme.WarningAmber
import java.io.File

@Composable
fun CloneRuntimeStatusDialog(
    clone: ClonedAppEntity,
    onDismiss: () -> Unit,
    onLaunchContainer: () -> Unit,
    onOpenHostApp: () -> Unit
) {
    val context = LocalContext.current
    val virtualPath = remember(clone) {
        VirtualFsManager.getDisplayPath(context, clone.virtualSlot, clone.packageKey)
    }
    val hostInstalled = remember(clone.packageKey) {
        InstalledAppsHelper.isPackageInstalled(context, clone.packageKey)
    }
    val hasStagedApk = remember(clone.apkPath) {
        !clone.apkPath.isNullOrBlank() && File(clone.apkPath).exists()
    }
    val splitCount = remember(clone.splitApkPaths) {
        clone.splitApkPaths.split("|").count { it.isNotBlank() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    R.string.runtime_dialog_title,
                    clone.displayName,
                    clone.virtualSlot,
                    clone.assignedProcSlot
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.runtime_dialog_path_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "$virtualPath (Proses :vproc${clone.assignedProcSlot})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        if (hasStagedApk) {
                            Text(
                                text = stringResource(
                                    R.string.runtime_dialog_apk_staged,
                                    "splits/base.apk (+$splitCount split)"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        if (clone.activeAbi.isNotBlank() || clone.targetSdk > 0) {
                            Text(
                                text = "ABI=${clone.activeAbi.ifBlank { "noarch" }} • targetSdk=${clone.targetSdk} • ${clone.componentSummary.ifBlank { "Komponen teraudit" }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (clone.signingSha256.isNotBlank()) {
                            Text(
                                text = "SHA-256: ${clone.signingSha256}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (clone.hasGmsDependency) {
                    Text(
                        text = "Peringatan GMS: APK ini memakai Google Play Services. Verifikasi sertifikat & layanan GMS diblokir di container non-root.",
                        style = MaterialTheme.typography.bodySmall,
                        color = WarningAmber
                    )
                }
                if (clone.missingHostPermissions.isNotBlank()) {
                    Text(
                        text = "Izin di luar manifest host: ${clone.missingHostPermissions}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onLaunchContainer,
                modifier = Modifier.testTag("runtime_launch_container_button")
            ) {
                Text(stringResource(R.string.runtime_dialog_launch_container, clone.assignedProcSlot))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hostInstalled && clone.packageKey != context.packageName) {
                    TextButton(
                        onClick = onOpenHostApp,
                        modifier = Modifier.testTag("runtime_open_host_button")
                    ) {
                        Text(stringResource(R.string.runtime_dialog_open_host))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.runtime_dialog_close))
                }
            }
        }
    )
}

@Composable
fun CloneActionsSheetContent(
    clone: ClonedAppEntity,
    onRenameClick: () -> Unit,
    onClearCacheClick: () -> Unit,
    onCreateShortcutClick: () -> Unit,
    onToggleMuteClick: () -> Unit,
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
                    text = "virtual/${clone.virtualSlot}/${clone.packageKey} (:vproc${clone.assignedProcSlot})",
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
    tint: Color = MaterialTheme.colorScheme.onBackground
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
fun RenameAliasDialog(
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
