package com.example.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.CatalogFilter
import com.example.core.model.ClonedAppRecord
import com.example.core.model.InstalledHostApp
import com.example.core.model.VirtualSpace
import com.example.ui.JVirtuUiState
import com.example.ui.components.AbiChip
import com.example.ui.components.AppIconBadge
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.JVirtuThemeExtras

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(
    state: JVirtuUiState,
    loadIcon: (String) -> Drawable?,
    onSearchChange: (String) -> Unit,
    onSelectFilter: (CatalogFilter) -> Unit,
    onRescan: () -> Unit,
    onCloneToSlot: (InstalledHostApp, Int) -> Unit,
    onCreateSpaceAndClone: (InstalledHostApp) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingAppForSlot by remember { mutableStateOf<InstalledHostApp?>(null) }
    val filteredApps = state.filteredHostApps

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.catalog_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.catalog_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onRescan,
                    enabled = !state.isScanningCatalog,
                    modifier = Modifier.testTag("rescan_catalog_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.action_rescan),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = state.catalogSearch,
                onValueChange = onSearchChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("catalog_search_input"),
                placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                leadingIcon = {
                    Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (state.catalogSearch.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchChange("") },
                            modifier = Modifier.testTag("clear_search_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_clear_search),
                            )
                        }
                    }
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = state.catalogFilter == CatalogFilter.USER_APPS,
                        onClick = { onSelectFilter(CatalogFilter.USER_APPS) },
                        label = { Text(stringResource(R.string.filter_user)) },
                        modifier = Modifier.testTag("filter_user_apps"),
                    )
                }
                item {
                    FilterChip(
                        selected = state.catalogFilter == CatalogFilter.GOOGLE_CORE,
                        onClick = { onSelectFilter(CatalogFilter.GOOGLE_CORE) },
                        label = { Text(stringResource(R.string.filter_google)) },
                        modifier = Modifier.testTag("filter_google_core"),
                    )
                }
                item {
                    FilterChip(
                        selected = state.catalogFilter == CatalogFilter.ALL,
                        onClick = { onSelectFilter(CatalogFilter.ALL) },
                        label = { Text(stringResource(R.string.filter_all)) },
                        modifier = Modifier.testTag("filter_all_apps"),
                    )
                }
            }
        }

        if (state.isScanningCatalog || state.isMutating) {
            item {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                )
            }
        }

        if (filteredApps.isEmpty()) {
            item {
                EmptyCatalogCard()
            }
        } else {
            items(
                items = filteredApps,
                key = { it.packageName },
            ) { app ->
                val clonedSlots = state.clones
                    .filter { it.packageName == app.packageName }
                    .map { it.userId }
                HostAppCard(
                    app = app,
                    clonedInSlots = clonedSlots,
                    loadIcon = loadIcon,
                    onClickClone = { pendingAppForSlot = app },
                )
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    pendingAppForSlot?.let { app ->
        ModalBottomSheet(
            onDismissRequest = { pendingAppForSlot = null },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            SlotPickerSheet(
                app = app,
                spaces = state.spaces,
                existingClones = state.clones,
                loadIcon = loadIcon,
                onSelectSlot = { userId ->
                    onCloneToSlot(app, userId)
                    pendingAppForSlot = null
                },
                onCreateNewAndClone = {
                    onCreateSpaceAndClone(app)
                    pendingAppForSlot = null
                },
            )
        }
    }
}

@Composable
private fun HostAppCard(
    app: InstalledHostApp,
    clonedInSlots: List<Int>,
    loadIcon: (String) -> Drawable?,
    onClickClone: () -> Unit,
) {
    val status = JVirtuThemeExtras.status
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("host_app_card_${app.packageName}"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, status.hairlineBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIconBadge(packageName = app.packageName, loadIcon = loadIcon, size = 44.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${app.packageName} • v${app.versionName}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (app.isGmsOrGsf) {
                    StatusPill(
                        text = "Auto-Sync",
                        icon = Icons.Rounded.Security,
                        tone = PillTone.VERIFIED,
                    )
                } else {
                    FilledTonalButton(
                        onClick = onClickClone,
                        modifier = Modifier.testTag("clone_button_${app.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_clone))
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                app.supportedAbis.forEach { abi -> AbiChip(abi = abi) }
                if (clonedInSlots.isNotEmpty()) {
                    StatusPill(
                        text = "Slot ${clonedInSlots.joinToString(",")}",
                        icon = Icons.Rounded.CheckCircle,
                        tone = PillTone.PRIMARY,
                    )
                }
            }
        }
    }
}

@Composable
private fun SlotPickerSheet(
    app: InstalledHostApp,
    spaces: List<VirtualSpace>,
    existingClones: List<ClonedAppRecord>,
    loadIcon: (String) -> Drawable?,
    onSelectSlot: (Int) -> Unit,
    onCreateNewAndClone: () -> Unit,
) {
    val status = JVirtuThemeExtras.status
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIconBadge(packageName = app.packageName, loadIcon = loadIcon, size = 44.dp)
            Column {
                Text(stringResource(R.string.pick_slot_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = app.appName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Text(
            text = stringResource(R.string.pick_slot_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        spaces.forEach { space ->
            val alreadyInSlot = existingClones.any {
                it.userId == space.userId && it.packageName == app.packageName
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pick_slot_row_${space.userId}")
                    .clickable(enabled = !alreadyInSlot) { onSelectSlot(space.userId) },
                shape = MaterialTheme.shapes.medium,
                color = if (alreadyInSlot) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                border = BorderStroke(1.dp, status.hairlineBorder),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text(space.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "user/${space.userId} • ${space.clonedCount} aplikasi",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (alreadyInSlot) {
                        Text(
                            text = stringResource(R.string.already_cloned_in_slot),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.action_clone),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = onCreateNewAndClone,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("create_slot_and_clone_button"),
        ) {
            Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Buat Ruang Virtual Baru & Klon di Sana")
        }
    }
}

@Composable
private fun EmptyCatalogCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Text(stringResource(R.string.empty_catalog_title), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(R.string.empty_catalog_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
