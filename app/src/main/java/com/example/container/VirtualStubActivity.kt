package com.example.container

import android.Manifest
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.ClonedAppEntity
import com.example.data.DiagnosticOutcome
import com.example.data.JVirtuDatabase
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.IsolationEmerald
import com.example.ui.theme.JVirtuTheme
import com.example.ui.theme.VaultObsidian
import com.example.ui.theme.WarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Isolated Activity container running in child process :vproc0..:vproc3.
 * Executes real public-API ClassLoader/Resource probing, isolated storage/prefs/SQLite,
 * AudioTrack playback, runtime permissions, and process crash containment inside :vprocN.
 */
abstract class BaseVirtualStubActivity : ComponentActivity() {

    abstract val procSlot: Int

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cloneId = intent?.getLongExtra(BaseVirtualStubService.KEY_CLONE_ID, -1L) ?: -1L
        val mainPid = intent?.getIntExtra(BaseVirtualStubService.KEY_MAIN_PID, -1) ?: -1

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(VaultObsidian.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(VaultObsidian.toArgb())
        )

        setContent {
            JVirtuTheme {
                VirtualStubContainerScreen(
                    procSlot = procSlot,
                    cloneId = cloneId,
                    mainPid = mainPid,
                    onClose = { finish() }
                )
            }
        }
    }
}

class VirtualStubActivity0 : BaseVirtualStubActivity() { override val procSlot: Int = 0 }
class VirtualStubActivity1 : BaseVirtualStubActivity() { override val procSlot: Int = 1 }
class VirtualStubActivity2 : BaseVirtualStubActivity() { override val procSlot: Int = 2 }
class VirtualStubActivity3 : BaseVirtualStubActivity() { override val procSlot: Int = 3 }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VirtualStubContainerScreen(
    procSlot: Int,
    cloneId: Long,
    mainPid: Int,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var clone by remember { mutableStateOf<ClonedAppEntity?>(null) }
    var guestCtx by remember { mutableStateOf<VirtualGuestContextWrapper?>(null) }
    var probeResult by remember { mutableStateOf<GuestRuntimeProbeResult?>(null) }
    val testLogs = remember { mutableStateListOf<SandboxTestItem>() }
    var slotCounter by remember { mutableStateOf(0) }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val c = clone ?: return@rememberLauncherForActivityResult
        scope.launch {
            val item = withContext(Dispatchers.IO) {
                VirtualSandboxRuntime.runPermissionAndNetworkTest(context, c)
            }
            testLogs.add(
                0,
                item.copy(
                    detail = "Hasil permintaan izin RECORD_AUDIO=$granted. ${item.detail}"
                )
            )
        }
    }

    LaunchedEffect(cloneId) {
        withContext(Dispatchers.IO) {
            val db = JVirtuDatabase.getInstance(context.applicationContext)
            val entity = db.cloneDao().getCloneById(cloneId)
            clone = entity
            if (entity != null) {
                val (gCtx, probe) = VirtualSandboxRuntime.probeAndLoadGuest(context.applicationContext, entity)
                guestCtx = gCtx
                probeResult = probe
                if (gCtx != null) {
                    val prefs = gCtx.getSharedPreferences("jvirtu_slot_state", android.content.Context.MODE_PRIVATE)
                    slotCounter = prefs.getInt("launch_counter", 0) + 1
                    prefs.edit().putInt("launch_counter", slotCounter).commit()
                }
            }
        }
        isLoading = false
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = clone?.displayName ?: "Container :vproc$procSlot",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = ":vproc$procSlot • PID ${Process.myPid()} (Host PID $mainPid)",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("stub_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Kembali ke Launcher"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        if (isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = ElectricCyan)
                Spacer(modifier = Modifier.height(12.dp))
                Text("Memuat sandbox terisolasi di :vproc$procSlot…")
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                item {
                    val activeClone = clone
                    val activeProbe = probeResult
                    Surface(
                        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (activeClone != null && activeClone.packageKey == context.packageName) {
                                    "Mode JVirtu-in-JVirtu (Slot v${activeClone.virtualSlot}) • Peluncuran #$slotCounter"
                                } else {
                                    "Status Sandbox Kontainer (Slot v${activeClone?.virtualSlot ?: procSlot})"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = IsolationEmerald
                            )
                            if (activeProbe != null) {
                                Text(
                                    text = "Proses: ${activeProbe.processName} | PID=${activeProbe.pid} | UID=${activeProbe.uid} | PSS=${activeProbe.pssTotalKb} KB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "ClassLoader=${activeProbe.classLoaderReady} | Resources=${activeProbe.resourcesReady} | SaferDCL ReadOnly=${activeProbe.dclReadOnlyVerified} | .so=${activeProbe.nativeLibsCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                                Text(
                                    text = activeProbe.activityAttachBlocker,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = WarningAmber
                                )
                            }
                        }
                    }
                }

                item {
                    Surface(
                        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Aksi Uji Nyata di dalam Proses :vproc$procSlot",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val c = clone ?: return@Button
                                        val g = guestCtx ?: return@Button
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                VirtualSandboxRuntime.runIsolatedDataTest(g, c)
                                            }
                                            testLogs.add(0, res)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("stub_run_data_test"),
                                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                                ) {
                                    Icon(Icons.Rounded.FolderShared, null, Modifier.size(16.dp))
                                    Text(" Data Slot", maxLines = 1)
                                }
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val res = withContext(Dispatchers.IO) {
                                                VirtualSandboxRuntime.runRealAudioTest(context, procSlot)
                                            }
                                            testLogs.add(0, res)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("stub_run_audio_test"),
                                    colors = ButtonDefaults.buttonColors(containerColor = IsolationEmerald)
                                ) {
                                    Icon(Icons.Rounded.AudioFile, null, Modifier.size(16.dp))
                                    Text(" Audio Nyata", maxLines = 1)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    },
                                    modifier = Modifier.weight(1f).testTag("stub_run_perm_test")
                                ) {
                                    Icon(Icons.Rounded.Security, null, Modifier.size(16.dp))
                                    Text(" Uji Izin", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        Process.killProcess(Process.myPid())
                                    },
                                    modifier = Modifier.weight(1f).testTag("stub_kill_proc"),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AlertCrimson),
                                    border = BorderStroke(1.dp, AlertCrimson.copy(alpha = 0.6f))
                                ) {
                                    Icon(Icons.Rounded.BugReport, null, Modifier.size(16.dp))
                                    Text(" Kill :vproc$procSlot", maxLines = 1)
                                }
                            }
                        }
                    }
                }

                items(testLogs) { item ->
                    val badgeColor = when (item.outcome) {
                        DiagnosticOutcome.PASSED -> IsolationEmerald
                        DiagnosticOutcome.FAILED -> AlertCrimson
                        DiagnosticOutcome.NOT_TESTED -> WarningAmber
                    }
                    Surface(
                        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = if (item.outcome == DiagnosticOutcome.PASSED) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.ErrorOutline
                                },
                                contentDescription = item.outcome.name,
                                tint = badgeColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "${item.title} [${item.outcome.name}]",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = badgeColor
                                )
                                Text(
                                    text = item.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
