package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.DeviceCapacityReport
import com.example.core.model.HostGmsStatus
import com.example.core.model.NativeEngineStatus
import com.example.core.model.PathTranslationResult
import com.example.core.model.RedirectCategory
import com.example.core.model.RedirectRule
import com.example.core.model.StorageIsolationReport
import com.example.core.model.TreeCategory
import com.example.core.model.VirtualProcessRecord
import com.example.core.model.VirtualTreeNode
import com.example.core.virtual.VirtualPaths
import com.example.ui.JVirtuUiState
import com.example.ui.components.AbiChip
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.components.formatByteSize
import com.example.ui.theme.JVirtuThemeExtras

@Composable
fun EngineScreen(
    state: JVirtuUiState,
    onVerifyTree: () -> Unit,
    onSyncGms: () -> Unit,
    onInstallHooks: () -> Unit,
    onSyncRules: () -> Unit,
    onPathInputChange: (String) -> Unit,
    onRunPathTest: (String?) -> Unit,
    onForceStopProcess: (Int, String) -> Unit,
    onForceStopAll: () -> Unit,
    onRefreshProcesses: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val report = state.isolationReport
    val gmsStatus = state.hostGmsStatus
    val firstClonePkg = state.activeSpaceClones.firstOrNull()?.packageName ?: "com.example.demo"

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.engine_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.engine_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        text = stringResource(R.string.engine_stage_banner),
                        icon = Icons.Rounded.AccountTree,
                        tone = PillTone.PRIMARY,
                    )
                    AbiChip(abi = "arm64-v8a")
                    AbiChip(abi = "armeabi-v7a")
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onVerifyTree,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("verify_tree_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_verify_tree))
                    }
                    FilledTonalButton(
                        onClick = onSyncGms,
                        enabled = !state.isMutating,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("engine_sync_gms_button"),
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

        item {
            ProcessPoolMonitorCard(
                capacity = state.capacityReport,
                processes = state.runningProcessList,
                onRefresh = onRefreshProcesses,
                onForceStop = onForceStopProcess,
                onForceStopAll = onForceStopAll,
            )
        }

        item {
            NativeEngineCard(
                status = state.nativeStatus,
                onInstallHooks = onInstallHooks,
                onSyncRules = onSyncRules,
            )
        }

        item {
            PathTesterCard(
                input = state.pathTestInput,
                result = state.pathTestResult,
                sampleClonePackage = firstClonePkg,
                onInputChange = onPathInputChange,
                onRunTest = onRunPathTest,
            )
        }

        if (report != null) {
            item {
                GmsIsolationCard(report = report, gmsStatus = gmsStatus)
            }
            item {
                ExternalIsolationCard(report = report)
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.native_rules_title, state.nativeStatus.activeSlotId),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "${state.redirectRules.size} aturan",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        items(
            items = state.redirectRules,
            key = { it.id },
        ) { rule ->
            RedirectRuleRow(rule = rule)
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.engine_tree_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "${state.treeNodes.size} node",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        items(
            items = state.treeNodes,
            key = { it.relativePath },
        ) { node ->
            TreeNodeRow(node = node)
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ProcessPoolMonitorCard(
    capacity: DeviceCapacityReport?,
    processes: List<VirtualProcessRecord>,
    onRefresh: () -> Unit,
    onForceStop: (Int, String) -> Unit,
    onForceStopAll: () -> Unit,
) {
    val colors = JVirtuThemeExtras.status
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("process_pool_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, colors.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.process_pool_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                StatusPill(
                    text = "Slot Tanpa Batas",
                    icon = Icons.Rounded.CheckCircle,
                    tone = PillTone.VERIFIED,
                )
            }

            if (capacity != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusPill(
                        text = "RAM Bebas: ${formatByteSize(capacity.availableRamBytes)}",
                        icon = Icons.Rounded.Memory,
                        tone = if (capacity.lowMemory) PillTone.WARNING else PillTone.PRIMARY,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        text = "Storage Bebas: ${formatByteSize(capacity.freeInternalBytes)}",
                        icon = Icons.Rounded.SdStorage,
                        tone = PillTone.NEUTRAL,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = "Proses aktif: ${capacity.activeProcessCount}/${capacity.stubPoolCapacity} stub OS (:v0–:v19) • ${capacity.logicalSpacesCount} ruang • ${capacity.logicalClonesCount} klon",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (processes.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "Belum ada proses klon berjalan. Tekan Luncurkan pada kartu klon di tab Ruang.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else {
                processes.forEach { proc ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("active_process_row_${proc.slotKey}"),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${proc.appName} (Virtual ${proc.userId})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "PID ${if (proc.pid > 0) proc.pid else "..."} • ${proc.processSuffix} • ${if (proc.classLoaderReady) "ClassLoader OK" else "Kontainer"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.verified,
                                )
                            }
                            IconButton(
                                onClick = { onForceStop(proc.userId, proc.packageName) },
                                modifier = Modifier.testTag("engine_force_stop_${proc.slotKey}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PowerSettingsNew,
                                    contentDescription = stringResource(R.string.action_force_stop),
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("refresh_processes_button"),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_refresh_processes))
                }
                if (processes.isNotEmpty()) {
                    Button(
                        onClick = onForceStopAll,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("force_stop_all_button"),
                    ) {
                        Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_force_stop_all))
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeEngineCard(
    status: NativeEngineStatus,
    onInstallHooks: () -> Unit,
    onSyncRules: () -> Unit,
) {
    val colors = JVirtuThemeExtras.status
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("native_engine_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, colors.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.native_engine_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                StatusPill(
                    text = if (status.libraryLoaded) "JNI Loaded" else "CI NDK Ready",
                    icon = if (status.libraryLoaded) Icons.Rounded.CheckCircle else Icons.Rounded.Bolt,
                    tone = if (status.libraryLoaded) PillTone.VERIFIED else PillTone.PRIMARY,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(
                    text = "ABI: ${status.nativeAbi}",
                    icon = Icons.Rounded.Terminal,
                    tone = PillTone.NEUTRAL,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = if (status.hooksInstalled) {
                        "PLT Aktif (${status.hookedSymbolsCount})"
                    } else {
                        "${status.registeredRuleCount} Aturan Siap"
                    },
                    icon = if (status.hooksInstalled) Icons.Rounded.CheckCircle else Icons.Rounded.Shield,
                    tone = if (status.hooksInstalled) PillTone.VERIFIED else PillTone.PRIMARY,
                    modifier = Modifier.weight(1f),
                )
            }

            Text(
                text = "Engine: ${status.nativeVersion} • Slot aktif: Virtual ${status.activeSlotId}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onInstallHooks,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("install_plt_hooks_button"),
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_install_hooks))
                }
                OutlinedButton(
                    onClick = onSyncRules,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("sync_native_rules_button"),
                ) {
                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_sync_rules))
                }
            }
        }
    }
}

@Composable
private fun PathTesterCard(
    input: String,
    result: PathTranslationResult?,
    sampleClonePackage: String,
    onInputChange: (String) -> Unit,
    onRunTest: (String?) -> Unit,
) {
    val colors = JVirtuThemeExtras.status
    val presets = listOf(
        "GMS CE" to "/data/user/0/${VirtualPaths.GMS_PACKAGE}/databases/phenotype.db",
        "GSF Token" to "/data/data/${VirtualPaths.GSF_PACKAGE}/files/security_token",
        "Clone Data" to "/data/data/$sampleClonePackage/shared_prefs/prefs.xml",
        "Clone SDCard" to "/sdcard/Android/data/$sampleClonePackage/files/cache.dat",
        "Anti-Loop" to "/data/data/com.jvirtu.virtual/virtual/data/user/0",
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("path_tester_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, colors.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Route,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.native_tester_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(presets) { (label, presetPath) ->
                    AssistChip(
                        onClick = { onRunTest(presetPath) },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("preset_path_${label.lowercase().replace(" ", "_")}"),
                    )
                }
            }

            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("path_test_input"),
                placeholder = { Text(stringResource(R.string.native_tester_hint)) },
                textStyle = MaterialTheme.typography.labelMedium,
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )

            Button(
                onClick = { onRunTest(null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("run_path_test_button"),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_test_path))
            }

            if (result != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("path_test_result_box"),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusPill(
                                text = if (result.wasRedirected) "Redirected" else "Untouched",
                                icon = if (result.wasRedirected) Icons.Rounded.CheckCircle else Icons.Rounded.Shield,
                                tone = if (result.wasRedirected) PillTone.VERIFIED else PillTone.NEUTRAL,
                            )
                            Text(
                                text = if (result.executedByNative) "C++ JNI" else "Kotlin Mirror",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Text(
                            text = result.translatedPath,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        if (result.matchedRule != null) {
                            Text(
                                text = "Aturan: ${result.matchedRule.description}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RedirectRuleRow(rule: RedirectRule) {
    val colors = JVirtuThemeExtras.status
    val badgeColor = when (rule.category) {
        RedirectCategory.INTERNAL_GMS_GSF -> colors.verified
        RedirectCategory.INTERNAL_CLONE_CE -> MaterialTheme.colorScheme.primary
        RedirectCategory.INTERNAL_CLONE_DE -> MaterialTheme.colorScheme.secondary
        RedirectCategory.EXTERNAL_CLONE_SLOT -> colors.warning
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("redirect_rule_${rule.id}"),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, colors.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = rule.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = badgeColor,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = rule.sourcePrefix,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "→ ${rule.targetPrefix}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GmsIsolationCard(
    report: StorageIsolationReport,
    gmsStatus: HostGmsStatus?,
) {
    val status = JVirtuThemeExtras.status
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gms_isolation_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, status.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.engine_gms_card_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                val cleanIsolation = !report.gmsLeakInExternal
                StatusPill(
                    text = if (cleanIsolation) "0 di Eksternal" else "Terdeteksi Bocor",
                    icon = if (cleanIsolation) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                    tone = if (cleanIsolation) PillTone.VERIFIED else PillTone.WARNING,
                )
            }

            Text(
                text = "Root: ${report.internalVirtualRoot}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(
                    text = "GMS: ${gmsStatus?.gmsVersion ?: "N/A"} (${report.gmsInternalCount} slot)",
                    icon = Icons.Rounded.CheckCircle,
                    tone = if (gmsStatus?.gmsInstalled == true) PillTone.VERIFIED else PillTone.WARNING,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = "GSF: ${gmsStatus?.gsfVersion ?: "N/A"} (${report.gsfInternalCount} slot)",
                    icon = Icons.Rounded.CheckCircle,
                    tone = if (gmsStatus?.gsfInstalled == true) PillTone.VERIFIED else PillTone.WARNING,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ExternalIsolationCard(report: StorageIsolationReport) {
    val status = JVirtuThemeExtras.status
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("external_isolation_card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, status.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SdStorage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        text = stringResource(R.string.engine_ext_card_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(
                    text = "${report.totalClones} klon • ${report.totalSpaces} ruang",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Text(
                text = "External: ${report.externalVirtualRoot}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "Internal: ${formatByteSize(report.totalInternalBytes)} • External: ${formatByteSize(report.totalExternalBytes)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun TreeNodeRow(node: VirtualTreeNode) {
    val status = JVirtuThemeExtras.status
    val accent = when (node.category) {
        TreeCategory.GMS_GSF -> status.verified
        TreeCategory.SYSTEM_CONFIG -> MaterialTheme.colorScheme.secondary
        TreeCategory.EXTERNAL_SLOT -> status.warning
        TreeCategory.USER_DATA -> MaterialTheme.colorScheme.primary
        TreeCategory.INTERNAL_ROOT -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (node.depth * 14).dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, status.hairlineBorder.copy(alpha = 0.65f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (node.isDirectory) Icons.Rounded.Folder else Icons.Outlined.Description,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = node.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (node.isDirectory) "${node.childCount} item" else formatByteSize(node.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
