package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.VirtualInstanceEntity
import com.example.data.db.VirtualPackageEntity
import com.example.importer.InstalledAppCandidate
import com.example.ui.theme.SkyPrimary
import com.example.ui.theme.StatusExperimental
import com.example.ui.theme.StatusHostMediated
import com.example.ui.theme.StatusPartial
import com.example.ui.theme.StatusUnsupported
import com.example.ui.theme.StatusWorking

sealed class CloneTarget {
  data class InstalledApp(val candidate: InstalledAppCandidate) : CloneTarget()
  data class VirtualPackage(val pkg: VirtualPackageEntity) : CloneTarget()

  val displayLabel: String
    get() = when (this) {
      is InstalledApp -> candidate.label
      is VirtualPackage -> pkg.label
    }

  val packageName: String
    get() = when (this) {
      is InstalledApp -> candidate.packageName
      is VirtualPackage -> pkg.packageName
    }
}

data class CloneSwatchOption(
  val hex: String?,
  val label: String,
  val color: Color?,
)

val CLONE_SWATCH_OPTIONS = listOf(
  CloneSwatchOption(null, "Default", null),
  CloneSwatchOption("#38BDF8", "Sky", SkyPrimary),
  CloneSwatchOption("#34D399", "Emerald", StatusWorking),
  CloneSwatchOption("#FBBF24", "Amber", StatusPartial),
  CloneSwatchOption("#C084FC", "Violet", StatusExperimental),
  CloneSwatchOption("#F87171", "Coral", StatusUnsupported),
  CloneSwatchOption("#60A5FA", "Cobalt", StatusHostMediated),
)

fun resolveCloneAccentColor(hex: String?, fallback: Color): Color {
  if (hex.isNullOrBlank()) return fallback
  return CLONE_SWATCH_OPTIONS.firstOrNull { it.hex.equals(hex, ignoreCase = true) }?.color
    ?: fallback
}

@Composable
fun CloneConfigDialog(
  target: CloneTarget,
  existingInstances: List<VirtualInstanceEntity>,
  onConfirmClone: (
    count: Int,
    labelPrefix: String,
    accentHex: String?,
    preferredSlot: RuntimeProcessSlot?,
    copyFromInstanceId: String?,
  ) -> Unit,
  onDismiss: () -> Unit,
) {
  var cloneCount by remember(target) { mutableIntStateOf(1) }
  var labelPrefix by remember(target) { mutableStateOf(target.displayLabel) }
  var selectedAccentHex by remember(target) { mutableStateOf<String?>(null) }
  var selectedSlot by remember(target) { mutableStateOf<RuntimeProcessSlot?>(null) }
  var copyFromInstanceId by remember(target) { mutableStateOf<String?>(null) }

  val existingCount = existingInstances.size
  val previewNames = remember(cloneCount, labelPrefix, existingCount) {
    val clean = labelPrefix.trim().ifEmpty { target.displayLabel }
    if (cloneCount == 1 && existingInstances.none { it.displayName == clean } && clean != target.displayLabel) {
      clean
    } else {
      val shown = minOf(cloneCount, 3)
      val list = (0 until shown).map { idx -> "$clean #${existingCount + idx + 1}" }
      if (cloneCount > 3) list.joinToString(", ") + ", ..." else list.joinToString(", ")
    }
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Clone ${target.displayLabel}", style = MaterialTheme.typography.titleLarge)
        Text(
          target.packageName,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    text = {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text("Number of Clones", style = MaterialTheme.typography.titleSmall)
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = { if (cloneCount > 1) cloneCount-- },
                enabled = cloneCount > 1,
                modifier = Modifier.testTag("clone_count_minus"),
              ) {
                Icon(Icons.Default.Remove, contentDescription = "Decrease clone count")
              }
              Text(
                text = cloneCount.toString(),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 10.dp),
              )
              IconButton(
                onClick = { if (cloneCount < 10) cloneCount++ },
                enabled = cloneCount < 10,
                modifier = Modifier.testTag("clone_count_plus"),
              ) {
                Icon(Icons.Default.Add, contentDescription = "Increase clone count")
              }
            }
          }
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            listOf(1, 2, 3, 5).forEach { preset ->
              FilterChip(
                selected = cloneCount == preset,
                onClick = { cloneCount = preset },
                label = { Text("${preset}x") },
                modifier = Modifier.testTag("clone_preset_$preset"),
              )
            }
          }
        }

        OutlinedTextField(
          value = labelPrefix,
          onValueChange = { labelPrefix = it },
          label = { Text("Custom Label / Prefix") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("clone_label_input"),
        )

        Text(
          text = "Preview: $previewNames",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary,
        )

        Text("Badge Accent Color", style = MaterialTheme.typography.titleSmall)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CLONE_SWATCH_OPTIONS.forEach { swatch ->
            val selected = selectedAccentHex == swatch.hex
            val displayColor = swatch.color ?: MaterialTheme.colorScheme.primary
            Box(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(36.dp)
                .clip(CircleShape)
                .background(displayColor.copy(alpha = if (swatch.color == null) 0.28f else 0.9f))
                .border(
                  width = if (selected) 2.5.dp else 1.dp,
                  color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                  shape = CircleShape,
                )
                .clickable { selectedAccentHex = swatch.hex }
                .testTag("clone_swatch_${swatch.label}"),
              contentAlignment = Alignment.Center,
            ) {
              if (selected) {
                Icon(
                  Icons.Default.Check,
                  contentDescription = "${swatch.label} selected",
                  tint = MaterialTheme.colorScheme.onPrimary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        Text("Process Slot Isolation", style = MaterialTheme.typography.titleSmall)
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          FilterChip(
            selected = selectedSlot == null,
            onClick = { selectedSlot = null },
            label = { Text("Auto-Balance") },
            modifier = Modifier.testTag("clone_slot_auto"),
          )
          RuntimeProcessSlot.entries.forEach { slot ->
            FilterChip(
              selected = selectedSlot == slot,
              onClick = { selectedSlot = slot },
              label = { Text(slot.processSuffix) },
              modifier = Modifier.testTag("clone_slot_${slot.slotId}"),
            )
          }
        }

        if (existingInstances.isNotEmpty()) {
          Text("Initial Data", style = MaterialTheme.typography.titleSmall)
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            FilterChip(
              selected = copyFromInstanceId == null,
              onClick = { copyFromInstanceId = null },
              label = { Text("Clean Fresh Data") },
            )
            existingInstances.take(3).forEach { inst ->
              FilterChip(
                selected = copyFromInstanceId == inst.instanceId,
                onClick = { copyFromInstanceId = inst.instanceId },
                label = { Text("Copy ${inst.displayName}") },
              )
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onConfirmClone(
            cloneCount,
            labelPrefix,
            selectedAccentHex,
            selectedSlot,
            copyFromInstanceId,
          )
        },
        modifier = Modifier.testTag("confirm_clone_button"),
      ) {
        Text(if (cloneCount == 1) "Create Clone" else "Create $cloneCount Clones")
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("cancel_clone_button"),
      ) {
        Text("Cancel")
      }
    },
  )
}
