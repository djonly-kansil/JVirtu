package com.example.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.ApkInspectionResult
import com.example.importer.InstalledAppCandidate
import com.example.ui.components.ConsoleCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.formatBytes
import com.example.ui.theme.StatusPartial
import com.example.ui.theme.StatusUnsupported

@Composable
fun ImportApkScreen(
  stagedInspection: ApkInspectionResult?,
  installedApps: List<InstalledAppCandidate>,
  isBusy: Boolean,
  onPickApkViaSaf: () -> Unit,
  onExportFixtureClick: () -> Unit,
  onScanInstalledApps: () -> Unit,
  onStageInstalledCandidate: (InstalledAppCandidate) -> Unit,
  onQuickCloneInstalled: (InstalledAppCandidate) -> Unit,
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
        title = "APK Importer & Inspector (SAF)",
        subtitle = "Import standalone/split APKs via SAF or inspect installed app bundles before cloning. Never invokes OS PackageInstaller.",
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
            Text("Installed Apps (Base + Splits)", style = MaterialTheme.typography.titleMedium)
            Text(
              text = "Uses QUERY_ALL_PACKAGES & <queries> visibility. Clone directly or inspect splits; OEM-protected splits fall back to SAF.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          OutlinedButton(
            onClick = onScanInstalledApps,
            modifier = Modifier.testTag("scan_installed_apps_button"),
          ) {
            Text("Rescan")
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
              "${candidate.packageName} • v${candidate.versionName}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (candidate.splitApkPaths.isNotEmpty()) {
              Text(
                "Base + ${candidate.splitApkPaths.size} split APK(s) • ${formatBytes(candidate.totalApkBytes)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
              )
            }
          }
          if (candidate.canCloneDirectly) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              OutlinedButton(
                onClick = { onStageInstalledCandidate(candidate) },
                modifier = Modifier.testTag("stage_installed_${candidate.packageName}"),
              ) {
                Text("Inspect")
              }
              FilledTonalButton(
                onClick = { onQuickCloneInstalled(candidate) },
                modifier = Modifier.testTag("import_clone_${candidate.packageName}"),
              ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clone")
              }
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
