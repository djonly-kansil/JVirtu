package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.example.core.model.DeviceDiagnosticsInfo
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.importer.InstalledAppCandidate
import com.example.ui.components.ConsoleCard
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.components.resolveCloneAccentColor
import com.example.ui.theme.StatusBlocked
import com.example.ui.theme.StatusHostMediated
import com.example.ui.theme.StatusPartial
import com.example.ui.theme.StatusWorking
import java.io.File

@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
fun VirtualAppsScreen(
  packages: List<VirtualPackageEntity>,
  instances: List<VirtualInstanceEntity>,
  installedApps: List<InstalledAppCandidate>,
  device: DeviceDiagnosticsInfo,
  activeSessionCount: Int,
  pendingRuntimePermCount: Int,
  onPickApkClick: () -> Unit,
  onExportFixtureClick: () -> Unit,
  onRescanInstalled: () -> Unit,
  onOpenPermissionsClick: () -> Unit,
  onOpenPackageDetail: (String) -> Unit,
  onBatchClonePackage: (VirtualPackageEntity) -> Unit,
  onCloneInstalledApp: (InstalledAppCandidate) -> Unit,
  onQuickLaunchInstance: (VirtualInstanceEntity, VirtualPackageEntity?) -> Unit,
  onOpenInstanceManager: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var searchQuery by remember { mutableStateOf("") }
  var includeSystemApps by remember { mutableStateOf(false) }
  var showInstalledSection by remember { mutableStateOf(true) }

  val packagesById = remember(packages) { packages.associateBy { it.virtualPackageId } }
  val cloneCountsByPkgName = remember(packages, instances) {
    val pkgIdToName = packages.associate { it.virtualPackageId to it.packageName }
    instances.groupingBy { pkgIdToName[it.virtualPackageId].orEmpty() }.eachCount()
  }

  val filteredInstances = remember(instances, packagesById, searchQuery) {
    val q = searchQuery.trim().lowercase()
    if (q.isEmpty()) instances
    else instances.filter { inst ->
      val pkg = packagesById[inst.virtualPackageId]
      inst.displayName.lowercase().contains(q) ||
        pkg?.label?.lowercase()?.contains(q) == true ||
        pkg?.packageName?.lowercase()?.contains(q) == true
    }
  }

  val filteredInstalled = remember(installedApps, searchQuery, includeSystemApps) {
    val q = searchQuery.trim().lowercase()
    installedApps.filter { app ->
      val matchesType = includeSystemApps || !app.isSystemApp
      val matchesQuery = q.isEmpty() ||
        app.label.lowercase().contains(q) ||
        app.packageName.lowercase().contains(q)
      matchesType && matchesQuery
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val gridColumns = if (maxWidth >= 720.dp) 3 else 2
    val cloneRows = remember(filteredInstances, gridColumns) {
      filteredInstances.chunked(gridColumns)
    }

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        SectionHeader(
          title = "JVirtu Clone Hub",
          subtitle = "${device.manufacturer} ${device.model} • Android ${device.release} (API ${device.sdkInt}) • ${device.primaryProcessAbi}",
        )
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          MetricTile(
            label = "Cloned Apps",
            value = packages.size.toString(),
            modifier = Modifier.weight(1f),
          )
          MetricTile(
            label = "Clones",
            value = instances.size.toString(),
            accent = StatusHostMediated,
            modifier = Modifier.weight(1f),
          )
          MetricTile(
            label = "Active",
            value = activeSessionCount.toString(),
            accent = if (activeSessionCount > 0) StatusWorking else StatusPartial,
            modifier = Modifier.weight(1f),
          )
          MetricTile(
            label = "Device",
            value = installedApps.size.toString(),
            accent = StatusWorking,
            modifier = Modifier.weight(1f),
          )
        }
      }

      if (pendingRuntimePermCount > 0) {
        item {
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = StatusPartial.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, StatusPartial.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(Icons.Default.Security, contentDescription = null, tint = StatusPartial)
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  "$pendingRuntimePermCount Host Permission(s) Pending",
                  style = MaterialTheme.typography.titleSmall,
                )
                Text(
                  "Grant camera, mic, location, media, and contacts to Host so cloned apps can use them.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              FilledTonalButton(
                onClick = onOpenPermissionsClick,
                modifier = Modifier.testTag("hub_grant_permissions_button"),
              ) {
                Text("Permissions")
              }
            }
          }
        }
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = onPickApkClick,
            modifier = Modifier
              .weight(1f)
              .testTag("home_import_apk_button"),
          ) {
            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Import APK", maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          OutlinedButton(
            onClick = onExportFixtureClick,
            modifier = Modifier
              .weight(1f)
              .testTag("home_export_fixture_button"),
          ) {
            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Fixture", maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          IconButton(
            onClick = onRescanInstalled,
            modifier = Modifier.testTag("hub_rescan_apps_button"),
          ) {
            Icon(Icons.Default.Refresh, contentDescription = "Rescan installed apps")
          }
        }
      }

      item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search clones or installed apps...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
              if (searchQuery.isNotEmpty()) {
                IconButton(onClick = { searchQuery = "" }) {
                  Icon(Icons.Default.Close, contentDescription = "Clear search")
                }
              }
            },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("hub_search_input"),
          )
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FilterChip(
              selected = showInstalledSection,
              onClick = { showInstalledSection = !showInstalledSection },
              label = { Text("Installed Picker (${filteredInstalled.size})") },
              modifier = Modifier.testTag("filter_show_installed"),
            )
            FilterChip(
              selected = includeSystemApps,
              onClick = { includeSystemApps = !includeSystemApps },
              label = { Text("Include System Apps") },
              modifier = Modifier.testTag("filter_include_system"),
            )
          }
        }
      }

      item {
        SectionHeader(
          title = "My Virtual Clones (${filteredInstances.size})",
          subtitle = "Tap Launch to run in isolated virtual storage, or + to create additional clones of the same app.",
        )
      }

      if (filteredInstances.isEmpty()) {
        item {
          ConsoleCard {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Icon(
                Icons.Default.Apps,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
              )
              Text(
                if (instances.isEmpty()) "No Virtual Clones Yet" else "No Clones Match Search",
                style = MaterialTheme.typography.titleMedium,
              )
            }
            Text(
              text = "Pick any installed app below and tap Clone to create 1 to 10 isolated virtual clones in one step, or import an APK via SAF.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      } else {
        items(
          items = cloneRows,
          key = { row -> row.joinToString("_") { it.instanceId } },
        ) { rowClones ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            rowClones.forEach { inst ->
              val pkg = packagesById[inst.virtualPackageId]
              CloneGridCard(
                inst = inst,
                pkg = pkg,
                onLaunch = { onQuickLaunchInstance(inst, pkg) },
                onBatchClone = { pkg?.let(onBatchClonePackage) },
                onManage = { onOpenInstanceManager(inst.instanceId) },
                modifier = Modifier.weight(1f),
              )
            }
            repeat(gridColumns - rowClones.size) {
              Spacer(modifier = Modifier.weight(1f))
            }
          }
        }
      }

      if (packages.isNotEmpty()) {
        item {
          SectionHeader(
            title = "Registered Base Packages (${packages.size})",
            subtitle = "Shared verified APK packages. Multiple clones reuse the same APK bytes with separate private data.",
          )
        }
        items(packages, key = { "pkg_${it.virtualPackageId}" }) { pkg ->
          val count = instances.count { it.virtualPackageId == pkg.virtualPackageId }
          BasePackageSummaryRow(
            pkg = pkg,
            cloneCount = count,
            onInspect = { onOpenPackageDetail(pkg.virtualPackageId) },
            onAddClones = { onBatchClonePackage(pkg) },
          )
        }
      }

      if (showInstalledSection) {
        item {
          SectionHeader(
            title = "Installed Apps to Clone (${filteredInstalled.size})",
            subtitle = "Directly clone installed device apps (supports base + readable split APKs). Use SAF for OEM-protected apps.",
          )
        }
        if (filteredInstalled.isEmpty()) {
          item {
            ConsoleCard {
              Text(
                "No installed apps match the current filter. Tap Rescan or toggle Include System Apps.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        } else {
          items(filteredInstalled, key = { "installed_${it.packageName}" }) { candidate ->
            InstalledAppCloneRow(
              candidate = candidate,
              existingCloneCount = cloneCountsByPkgName[candidate.packageName] ?: 0,
              onCloneClick = { onCloneInstalledApp(candidate) },
              onUseSafClick = onPickApkClick,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CloneGridCard(
  inst: VirtualInstanceEntity,
  pkg: VirtualPackageEntity?,
  onLaunch: () -> Unit,
  onBatchClone: () -> Unit,
  onManage: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val accentColor = resolveCloneAccentColor(
    inst.customIconColorHex,
    MaterialTheme.colorScheme.primary,
  )
  val iconBmp = remember(pkg?.iconPath) {
    pkg?.iconPath?.let { path ->
      val f = File(path)
      if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }
  }
  val stateColor = when (inst.runtimeState) {
    "RUNNING" -> StatusWorking
    "CRASHED" -> StatusBlocked
    else -> StatusHostMediated
  }

  Surface(
    modifier = modifier.testTag("clone_card_${inst.instanceId}"),
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 2.dp,
    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
      ) {
        Box(contentAlignment = Alignment.BottomEnd) {
          if (iconBmp != null) {
            Image(
              bitmap = iconBmp,
              contentDescription = inst.displayName,
              modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.5.dp, accentColor, RoundedCornerShape(10.dp)),
            )
          } else {
            Box(
              modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accentColor.copy(alpha = 0.18f))
                .border(1.5.dp, accentColor, RoundedCornerShape(10.dp)),
              contentAlignment = Alignment.Center,
            ) {
              Icon(Icons.Default.Apps, contentDescription = inst.displayName, tint = accentColor)
            }
          }
          Box(
            modifier = Modifier
              .size(12.dp)
              .clip(CircleShape)
              .background(accentColor)
              .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
          )
        }
        StatusPill(label = inst.runtimeState, tint = stateColor)
      }

      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = inst.displayName,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = pkg?.packageName ?: inst.virtualPackageId,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "${inst.preferredProcessSlot} • ${formatBytes(inst.storageBytes)}",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        FilledTonalButton(
          onClick = onLaunch,
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          modifier = Modifier
            .weight(1f)
            .testTag("launch_clone_${inst.instanceId}"),
        ) {
          Icon(
            Icons.AutoMirrored.Filled.Launch,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text("Launch", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (pkg != null) {
          IconButton(
            onClick = onBatchClone,
            modifier = Modifier.testTag("add_clone_from_${inst.instanceId}"),
          ) {
            Icon(Icons.Default.Add, contentDescription = "Add more clones of ${pkg.label}")
          }
        }
        IconButton(
          onClick = onManage,
          modifier = Modifier.testTag("manage_clone_${inst.instanceId}"),
        ) {
          Icon(Icons.Default.Tune, contentDescription = "Manage ${inst.displayName}")
        }
      }
    }
  }
}

@Composable
private fun BasePackageSummaryRow(
  pkg: VirtualPackageEntity,
  cloneCount: Int,
  onInspect: () -> Unit,
  onAddClones: () -> Unit,
) {
  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onInspect)
      .testTag("guest_card_${pkg.packageName}"),
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          pkg.label,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          "${pkg.packageName} • v${pkg.versionName} • $cloneCount clone(s)",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      OutlinedButton(
        onClick = onInspect,
        modifier = Modifier.testTag("inspect_pkg_${pkg.packageName}"),
      ) {
        Text("Details")
      }
      FilledTonalButton(
        onClick = onAddClones,
        modifier = Modifier.testTag("batch_clone_pkg_${pkg.packageName}"),
      ) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text("Clone")
      }
    }
  }
}

@Composable
private fun InstalledAppCloneRow(
  candidate: InstalledAppCandidate,
  existingCloneCount: Int,
  onCloneClick: () -> Unit,
  onUseSafClick: () -> Unit,
) {
  val context = LocalContext.current
  val appIcon: ImageBitmap? = remember(candidate.packageName) {
    runCatching {
      context.packageManager.getApplicationIcon(candidate.packageName)
        .toBitmap(width = 88, height = 88)
        .asImageBitmap()
    }.getOrNull()
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("installed_row_${candidate.packageName}"),
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (appIcon != null) {
        Image(
          bitmap = appIcon,
          contentDescription = candidate.label,
          modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(10.dp)),
        )
      } else {
        Box(
          modifier = Modifier
            .size(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
          contentAlignment = Alignment.Center,
        ) {
          Icon(Icons.Default.Apps, contentDescription = candidate.label)
        }
      }

      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = candidate.label,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (existingCloneCount > 0) {
            StatusPill(label = "$existingCloneCount cloned", tint = StatusWorking)
          }
        }
        Text(
          text = candidate.packageName,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val splitInfo = if (candidate.splitApkPaths.isNotEmpty()) {
          "Base + ${candidate.splitApkPaths.size} splits"
        } else {
          "Single APK"
        }
        val sizeInfo = if (candidate.totalApkBytes > 0L) formatBytes(candidate.totalApkBytes) else "Protected"
        Text(
          text = "v${candidate.versionName} • $splitInfo • $sizeInfo",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (candidate.canCloneDirectly) {
        Button(
          onClick = onCloneClick,
          modifier = Modifier.testTag("clone_installed_${candidate.packageName}"),
        ) {
          Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Clone")
        }
      } else {
        OutlinedButton(
          onClick = onUseSafClick,
          modifier = Modifier.testTag("saf_fallback_${candidate.packageName}"),
        ) {
          Text("Use SAF")
        }
      }
    }
  }
}
