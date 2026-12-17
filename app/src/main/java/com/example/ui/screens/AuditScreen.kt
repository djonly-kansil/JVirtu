package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.DiagnosticOutcome
import com.example.engine.ComponentFeasibilityEntry
import com.example.engine.DeviceEnvironmentSnapshot
import com.example.engine.FrameworkAuditEntry
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.IsolationEmerald
import com.example.ui.theme.WarningAmber

@Composable
fun AuditScreen(
    deviceSnapshot: DeviceEnvironmentSnapshot?,
    frameworkAudit: List<FrameworkAuditEntry>,
    componentAudit: List<ComponentFeasibilityEntry>,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Memory, null, tint = ElectricCyan)
                            Text(
                                text = "Audit Lingkungan Perangkat & API 31–37",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        if (deviceSnapshot != null) {
                            Text(
                                text = "Android ${deviceSnapshot.releaseVersion} (API ${deviceSnapshot.apiLevel}) • ABI: ${deviceSnapshot.supportedAbis}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                            AuditFactRow(
                                label = "Android NDK / CMake C++ Hook",
                                value = if (deviceSnapshot.ndkBundled) "Tersedia" else "Tidak Terpasang (Dipatuhi: tanpa JNI hook paksa)",
                                isWarning = !deviceSnapshot.ndkBundled
                            )
                            AuditFactRow(
                                label = "AVF (MANAGE_VIRTUAL_MACHINE)",
                                value = if (deviceSnapshot.avfManageVmPermissionGranted) {
                                    "Diberikan"
                                } else {
                                    "Ditolak untuk aplikasi non-sistem (@SystemApi signature|privileged)"
                                },
                                isWarning = !deviceSnapshot.avfManageVmPermissionGranted
                            )
                            AuditFactRow(
                                label = "Safer DCL (DEX API 34+ / Native .so API 37)",
                                value = "DEX ReadOnly=${deviceSnapshot.saferDexDclActive}, Native .so ReadOnly=${deviceSnapshot.saferNativeDclActive}",
                                isWarning = false
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Evaluasi Framework Virtualisasi (Non-Root)",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            items(frameworkAudit) { item ->
                val isSelected = item.verdict == "DIPILIH"
                val accent = when {
                    isSelected -> IsolationEmerald
                    item.verdict.contains("REFERENSI") -> WarningAmber
                    else -> AlertCrimson
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = accent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = item.verdict,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Text(
                            text = "Lisensi: ${item.license} • ABI: ${item.abiSupport}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "API 31–37: ${item.api31To37Compatibility}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                        Text(
                            text = item.rationale,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            item {
                Text(
                    text = "Audit Kelayakan Komponen Engine",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            items(componentAudit) { comp ->
                val ok = comp.status == DiagnosticOutcome.PASSED
                val color = if (ok) IsolationEmerald else AlertCrimson
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                            contentDescription = comp.status.name,
                            tint = color,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = comp.component,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = comp.mechanism,
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                            Text(
                                text = comp.api31To37Limitation,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditFactRow(
    label: String,
    value: String,
    isWarning: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Rounded.Shield,
            contentDescription = null,
            tint = if (isWarning) WarningAmber else IsolationEmerald,
            modifier = Modifier.size(16.dp)
        )
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
