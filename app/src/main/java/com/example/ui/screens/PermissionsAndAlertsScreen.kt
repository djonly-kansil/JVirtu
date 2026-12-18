package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.compat.EffectivePermissionState
import com.example.compat.PermissionAuditRow
import com.example.registry.VirtualInstanceRecord

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PermissionsAndAlertsScreen(
  instances: List<VirtualInstanceRecord>,
  selectedInstanceId: String?,
  auditRows: List<PermissionAuditRow>,
  hasNotificationPerm: Boolean,
  onSelectInstance: (String) -> Unit,
  onTogglePolicy: (String, String, Boolean) -> Unit,
  onRequestNotificationPerm: () -> Unit,
  onSendTestNotification: (VirtualInstanceRecord) -> Unit,
) {
  val activeInstance = instances.firstOrNull { it.instanceId == selectedInstanceId } ?: instances.firstOrNull()

  LazyColumn(
    modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(horizontal = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item { Spacer(Modifier.height(4.dp)) }

    item {
      Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Permission Center & Host-Mediated Notifications", style = MaterialTheme.typography.titleMedium)
          Text(
            text = stringResource(R.string.permission_broker_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (!hasNotificationPerm) {
              OutlinedButton(
                onClick = onRequestNotificationPerm,
                modifier = Modifier.testTag("request_notification_perm_button"),
              ) {
                Text("Grant Notification Permission")
              }
            }
            if (activeInstance != null) {
              Button(
                onClick = { onSendTestNotification(activeInstance) },
                modifier = Modifier.testTag("send_test_notification_button"),
              ) {
                Text("Test Alert (${activeInstance.displayName})")
              }
            }
          }
        }
      }
    }

    if (instances.isNotEmpty()) {
      item {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text("Policy Target Instance", style = MaterialTheme.typography.labelLarge)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            instances.forEach { inst ->
              FilterChip(
                selected = inst.instanceId == activeInstance?.instanceId,
                onClick = { onSelectInstance(inst.instanceId) },
                label = { Text(inst.displayName) },
              )
            }
          }
        }
      }
    }

    items(auditRows, key = { it.permission }) { row ->
      Card(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(12.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(row.permission.substringAfterLast('.'), fontWeight = FontWeight.SemiBold)
            Text(row.purpose, style = MaterialTheme.typography.bodySmall)
            Text(
              "Effective: ${row.effectiveState.label} | HostDeclared=${row.hostDeclared} | HostGranted=${row.hostGranted}",
              style = MaterialTheme.typography.labelSmall,
              color =
                when (row.effectiveState) {
                  EffectivePermissionState.GRANTED_BY_HOST -> MaterialTheme.colorScheme.primary
                  EffectivePermissionState.GUEST_POLICY_BLOCKED -> MaterialTheme.colorScheme.tertiary
                  else -> MaterialTheme.colorScheme.error
                },
            )
            Text(
              row.technicalNote,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (activeInstance != null && row.hostDeclared && row.effectiveState != EffectivePermissionState.REQUIRES_SYSTEM_PRIVILEGE) {
            Switch(
              checked = row.instancePolicyAllowed,
              onCheckedChange = { allowed -> onTogglePolicy(activeInstance.instanceId, row.permission, allowed) },
            )
          }
        }
      }
    }

    item { Spacer(Modifier.height(24.dp)) }
  }
}
