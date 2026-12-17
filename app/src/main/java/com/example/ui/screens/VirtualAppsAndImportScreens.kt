package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.model.ApkInspectionResult
import com.example.core.model.DeviceDiagnosticsInfo
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.importer.InstalledAppCandidate
import com.example.ui.components.ConsoleCard
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StatusHostMediated
import com.example.ui.theme.StatusPartial
import com.example.ui.theme.StatusUnsupported
import com.example.ui.theme.StatusWorking
import java.io.File

@Composable
fun VirtualAppsScreen(
  packages: List<VirtualPackageEntity>,
  instances: List<VirtualInstanceEntity>,
  device: DeviceDiagnosticsInfo,
  activeSessionCount: Int,
  onPickApkClick: () -> Unit,
  onExportFixtureClick: () -> Unit,
  onOpenPackageDetail: (String) -> Unit,
  onQuickLaunchInstance: (VirtualInstanceEntity, VirtualPackageEntity) -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "JVirtu Virtual Console",
        subtitle = "${device.manufacturer} ${device.model} • Android ${device.release} (API ${device.sdkInt}) • ${device.primaryProcessAbi}",
      )
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        MetricTile(
          label = "Guests",
          value = packages.size.toString(),
          modifier = Modifier.weight(1f),
        )
        MetricTile(
          label = "Instances",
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
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onPickApkClick,
          modifier = Modifier
            .weight(1f)
            .testTag("home_import_apk_button"),
        ) {
          Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Import APK")
        }
        OutlinedButton(
          onClick = onExportFixtureClick,
          modifier = Modifier
            .weight(1f)
            .testTag("home_export_fixture_button"),
        ) {
          Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Export Fixture")
        }
      }
    }

    if (packages.isEmpty()) {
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
            Text("No Virtual Packages Imported", style = MaterialTheme.typography.titleMedium)
          }
          Text(
            text = "Import a standalone single or split APK via SAF, or export the bundled Guest Fixture APK first and import it back to validate Android 13 execution on your device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    } else {
      items(packages, key = { it.virtualPackageId }) { pkg ->
        val pkgInstances = instances.filter { it.virtualPackageId == pkg.virtualPackageId }
        val firstInst = pkgInstances.firstOrNull()
        val runningCount = pkgInstances.count { it.runtimeState == "RUNNING" }
        VirtualPackageCard(
          pkg = pkg,
          instanceCount = pkgInstances.size,
          runningCount = runningCount,
          onInspect = { onOpenPackageDetail(pkg.virtualPackageId) },
          onQuickLaunch = {
            if (firstInst != null) onQuickLaunchInstance(firstInst, pkg)
            else onOpenPackageDetail(pkg.virtualPackageId)
          },
        )
      }
    }
  }
}

@Composable
private fun VirtualPackageCard(
  pkg: VirtualPackageEntity,
  instanceCount: Int,
  runningCount: Int,
  onInspect: () -> Unit,
  onQuickLaunch: () -> Unit,
) {
  val iconBmp = remember(pkg.iconPath) {
    pkg.iconPath?.let { path ->
      val f = File(path)
      if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }
  }
  ConsoleCard(
    modifier = Modifier
      .clickable(onClick = onInspect)
      .testTag("guest_card_${pkg.packageName}"),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (iconBmp != null) {
        Image(
          bitmap = iconBmp,
          contentDescription = pkg.label,
          modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp)),
        )
      } else {
        Box(
          modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(Icons.Default.Apps, contentDescription = pkg.label)
        }
      }

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = pkg.label,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = pkg.packageName,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "v${pkg.versionName} (${pkg.versionCode}) • ${pkg.compatibilitySummary}",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusPill(
          label = "$instanceCount inst",
          tint = StatusHostMediated,
        )
        if (runningCount > 0) {
          StatusPill(label = "$runningCount running", tint = StatusWorking)
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
          onClick = onInspect,
          modifier = Modifier.testTag("inspect_pkg_${pkg.packageName}"),
        ) {
          Text("Manage")
        }
        FilledTonalButton(
          onClick = onQuickLaunch,
          modifier = Modifier.testTag("launch_pkg_${pkg.packageName}"),
        ) {
          Icon(
            Icons.AutoMirrored.Filled.Launch,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text("Launch")
        }
      }
    }
  }
}

@Composable
fun ImportApkScreen(
  stagedInspection: ApkInspectionResult?,
  installedApps: List<InstalledAppCandidate>,
  isBusy: Boolean,
  onPickApkViaSaf: () -> Unit,
  onExportFixtureClick: () -> Unit,
  onScanInstalledApps: () -> Unit,
  onStageInstalledApk: (File) -> Unit,
  onCommitImport: () -> Unit,
  onDiscardStaged: () -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      SectionHeader(
        title = "APK & Split Importer (SAF)",
        subtitle = "Select base APK alone or base + split APKs. APKs are registered virtually, never installed via OS PackageInstaller.",
      )
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onPickApkViaSaf,
          enabled = !isBusy,
          modifier = Modifier
            .weight(1f)
            .testTag("import_pick_saf_button"),
        ) {
          Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Select APK(s)")
        }
        OutlinedButton(
          onClick = onExportFixtureClick,
          enabled = !isBusy,
          modifier = Modifier
            .weight(1f)
            .testTag("import_export_fixture_button"),
        ) {
          Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text("Save Fixture")
        }
      }
    }

    if (isBusy) {
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(22.dp))
          Spacer(Modifier.width(10.dp))
          Text("Inspecting APK metadata, signatures, and ABIs...")
        }
      }
    }

    if (stagedInspection != null) {
      item {
        StagedInspectionCard(
          inspection = stagedInspection,
          onCommit = onCommitImport,
          onDiscard = onDiscardStaged,
        )
      }
    }

    item {
      ConsoleCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Installed Apps (Best-Effort)", style = MaterialTheme.typography.titleMedium)
            Text(
              text = "Uses Android 13 <queries> launcher visibility. If an APK path is unreadable or split-managed, select files via SAF above.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          OutlinedButton(
            onClick = onScanInstalledApps,
            modifier = Modifier.testTag("scan_installed_apps_button"),
          ) {
            Text("Scan")
          }
        }
      }
    }

    items(installedApps, key = { it.packageName }) { candidate ->
      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(candidate.label, style = MaterialTheme.typography.titleMedium)
            Text(
              candidate.packageName,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (candidate.canReadDirectly && candidate.sourceApkPath != null) {
            FilledTonalButton(
              onClick = { onStageInstalledApk(File(candidate.sourceApkPath)) },
              modifier = Modifier.testTag("stage_installed_${candidate.packageName}"),
            ) {
              Text("Inspect")
            }
          } else {
            StatusPill(label = "Use SAF", tint = StatusPartial)
          }
        }
      }
    }
  }
}

@Composable
private fun StagedInspectionCard(
  inspection: ApkInspectionResult,
  onCommit: () -> Unit,
  onDiscard: () -> Unit,
) {
  ConsoleCard {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Text(
        text = "${inspection.appLabel} (${inspection.packageName})",
        style = MaterialTheme.typography.titleMedium,
      )
    }
    Text(
      text = "Version: ${inspection.versionName} (${inspection.versionCode}) • minSdk ${inspection.minSdk} / targetSdk ${inspection.targetSdk}",
      style = MaterialTheme.typography.bodyMedium,
    )
    Text(
      text = "Size: ${formatBytes(inspection.totalSizeBytes)} • Files: ${inspection.splits.size}",
      style = MaterialTheme.typography.bodyMedium,
    )
    Text(
      text = "Signer SHA-256: ${inspection.primarySignerDigest}",
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.primary,
    )
    Text(
      text = "ABIs: ${inspection.detectedAbis.ifEmpty { listOf("noarch / Java-Kotlin only") }.joinToString()} • Native .so: ${inspection.nativeLibraries.size}",
      style = MaterialTheme.typography.bodyMedium,
    )
    Text(
      text = "Components: ${inspection.components.activities.size} Activities, ${inspection.components.services.size} Services, ${inspection.components.receivers.size} Receivers, ${inspection.components.providers.size} Providers",
      style = MaterialTheme.typography.bodyMedium,
    )

    if (inspection.warnings.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      inspection.warnings.forEach { warning ->
        Row(
          verticalAlignment = Alignment.Top,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            Icons.Default.Warning,
            contentDescription = null,
            tint = StatusPartial,
            modifier = Modifier.size(16.dp),
          )
          Text(warning, style = MaterialTheme.typography.bodyMedium, color = StatusPartial)
        }
      }
    }

    Surface(
      shape = RoundedCornerShape(8.dp),
      color = StatusUnsupported.copy(alpha = 0.12f),
    ) {
      Text(
        text = "Trust Notice: Guest code runs under JVirtu Host UID (com.jvirtu.virtual). Only import APKs you trust; clones are logically separated in storage, not OS-sandboxed.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(10.dp),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedButton(
        onClick = onDiscard,
        modifier = Modifier
          .weight(1f)
          .testTag("discard_staged_import"),
      ) {
        Text("Discard")
      }
      Button(
        onClick = onCommit,
        enabled = inspection.missingRequiredSplits.isEmpty(),
        modifier = Modifier
          .weight(1f)
          .testTag("commit_staged_import"),
      ) {
        Text("Register Guest")
      }
    }
  }
}
