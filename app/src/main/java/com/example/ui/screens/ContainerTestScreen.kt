package com.example.ui.screens

import android.Manifest
import android.os.Build
import android.os.Process
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ClonedAppEntity
import com.example.data.DiagnosticOutcome
import com.example.data.DiagnosticReportEntity
import com.example.ui.JVirtuUiState
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.IsolationEmerald
import com.example.ui.theme.WarningAmber

@Composable
fun ContainerTestScreen(
    uiState: JVirtuUiState,
    onInstallJVirtuClone: () -> Unit,
    onRunFullSuite: (ClonedAppEntity) -> Unit,
    onLaunchStubActivity: (ClonedAppEntity) -> Unit,
    onRunCrashContainment: (Int) -> Unit,
    onRefreshProcesses: () -> Unit,
    onClearReports: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selfClones = uiState.clones.filter { it.packageKey == context.packageName }
    val primaryTarget = selfClones.firstOrNull() ?: uiState.clones.firstOrNull()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        primaryTarget?.let(onRunFullSuite)
    }

    val passedReports = uiState.diagnosticReports.filter { it.outcome == DiagnosticOutcome.PASSED.name }
    val failedReports = uiState.diagnosticReports.filter { it.outcome == DiagnosticOutcome.FAILED.name }
    val notTestedItems = buildList {
        addAll(uiState.diagnosticReports.filter { it.outcome == DiagnosticOutcome.NOT_TESTED.name })
        // Honest static items for tests outside non-ADB / headless environment
        if (uiState.diagnosticReports.none { it.testKey == "physical_play_store" }) {
            add(
                DiagnosticReportEntity(
                    cloneId = 0L,
                    virtualSlot = -1,
                    processName = "Lingkungan Perangkat Fisik / Play Store",
                    testKey = "physical_play_store",
                    title = "Uji APK Komersial GMS & Audio Speaker Fisik",
                    outcome = DiagnosticOutcome.NOT_TESTED.name,
                    detail = "Belum diuji di perangkat fisik dengan Play Integrity aktif atau speaker fisik karena lingkungan build agen tidak memiliki akses ADB/emulator interaktif."
                )
            )
        }
    }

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
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Science, null, tint = ElectricCyan)
                                Text(
                                    text = "Suite Uji Nyata JVirtu-in-JVirtu",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            IconButton(
                                onClick = onRefreshProcesses,
                                modifier = Modifier.testTag("refresh_procs_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Segarkan Proses")
                            }
                        }

                        Text(
                            text = "Proses utama :main PID=${Process.myPid()} • Slot anak berjalan di proses terpisah :vproc0..:vproc3.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            uiState.runningProcesses.forEach { proc ->
                                val active = proc.isConnected
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) IsolationEmerald.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(
                                        1.dp,
                                        if (active) IsolationEmerald else MaterialTheme.colorScheme.outline
                                    )
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = ":vproc${proc.procSlot}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (active) IsolationEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = if (active) "PID ${proc.pid}" else "Idle",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = onInstallJVirtuClone,
                                modifier = Modifier.weight(1f).testTag("install_self_jvirtu_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                            ) {
                                Text("Pasang JVirtu Virtual", maxLines = 1)
                            }
                            if (primaryTarget != null) {
                                Button(
                                    onClick = {
                                        val perms = buildList {
                                            add(Manifest.permission.RECORD_AUDIO)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }.toTypedArray()
                                        permissionLauncher.launch(perms)
                                    },
                                    enabled = !uiState.isRunningDiagnostics,
                                    modifier = Modifier.weight(1f).testTag("run_full_suite_button"),
                                    colors = ButtonDefaults.buttonColors(containerColor = IsolationEmerald)
                                ) {
                                    if (uiState.isRunningDiagnostics) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp))
                                        Text(" Uji :vproc${primaryTarget.assignedProcSlot}", maxLines = 1)
                                    }
                                }
                            }
                        }

                        if (primaryTarget != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onLaunchStubActivity(primaryTarget) },
                                    modifier = Modifier.weight(1f).testTag("open_stub_ui_button")
                                ) {
                                    Text("Buka UI :vproc${primaryTarget.assignedProcSlot}", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onRunCrashContainment(primaryTarget.assignedProcSlot) },
                                    enabled = !uiState.isRunningDiagnostics,
                                    modifier = Modifier.weight(1f).testTag("test_crash_containment_button"),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertCrimson),
                                    border = BorderStroke(1.dp, AlertCrimson.copy(alpha = 0.6f))
                                ) {
                                    Icon(Icons.Rounded.BugReport, null, Modifier.size(16.dp))
                                    Text(" Uji Crash Anak", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            if (uiState.diagnosticReports.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Laporan Uji Terpisah (${passedReports.size} Berhasil • ${failedReports.size} Gagal • ${notTestedItems.size} Belum Diuji)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onClearReports) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Bersihkan Riwayat Uji")
                        }
                    }
                }
            }

            if (passedReports.isNotEmpty()) {
                item {
                    SectionHeading("BERHASIL (Terverifikasi Nyata)", IsolationEmerald)
                }
                items(passedReports, key = { "p_${it.id}" }) { report ->
                    DiagnosticReportCard(report)
                }
            }

            if (failedReports.isNotEmpty()) {
                item {
                    SectionHeading("GAGAL / DIBLOKIR SANDBOX OS", AlertCrimson)
                }
                items(failedReports, key = { "f_${it.id}" }) { report ->
                    DiagnosticReportCard(report)
                }
            }

            item {
                SectionHeading("BELUM DIUJI / DI LUAR JANGKAUAN HEADLESS", WarningAmber)
            }
            items(notTestedItems, key = { "n_${it.testKey}_${it.id}" }) { report ->
                DiagnosticReportCard(report)
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun SectionHeading(title: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun DiagnosticReportCard(report: DiagnosticReportEntity) {
    val (color, icon) = when (report.outcome) {
        DiagnosticOutcome.PASSED.name -> IsolationEmerald to Icons.Rounded.CheckCircle
        DiagnosticOutcome.FAILED.name -> AlertCrimson to Icons.Rounded.ErrorOutline
        else -> WarningAmber to Icons.Rounded.Schedule
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = report.outcome,
                tint = color,
                modifier = Modifier.size(20.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = report.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${report.processName} • Slot v${report.virtualSlot}",
                    style = MaterialTheme.typography.labelSmall,
                    color = color
                )
                Text(
                    text = report.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
