package com.example.core.runtime

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.model.ProcessLifecycleState
import com.example.ui.components.PillTone
import com.example.ui.components.StatusPill
import com.example.ui.theme.JVirtuTheme
import com.example.ui.theme.JVirtuThemeExtras
import java.io.File

object StubProcessRegistry {
    private val activities: List<Class<out BaseVirtualStubActivity>> = listOf(
        StubActivityP0::class.java,
        StubActivityP1::class.java,
        StubActivityP2::class.java,
        StubActivityP3::class.java,
        StubActivityP4::class.java,
        StubActivityP5::class.java,
        StubActivityP6::class.java,
        StubActivityP7::class.java,
        StubActivityP8::class.java,
        StubActivityP9::class.java,
        StubActivityP10::class.java,
        StubActivityP11::class.java,
        StubActivityP12::class.java,
        StubActivityP13::class.java,
        StubActivityP14::class.java,
        StubActivityP15::class.java,
        StubActivityP16::class.java,
        StubActivityP17::class.java,
        StubActivityP18::class.java,
        StubActivityP19::class.java,
    )

    private val services: List<Class<out BaseVirtualStubService>> = listOf(
        StubServiceP0::class.java,
        StubServiceP1::class.java,
        StubServiceP2::class.java,
        StubServiceP3::class.java,
        StubServiceP4::class.java,
        StubServiceP5::class.java,
        StubServiceP6::class.java,
        StubServiceP7::class.java,
        StubServiceP8::class.java,
        StubServiceP9::class.java,
        StubServiceP10::class.java,
        StubServiceP11::class.java,
        StubServiceP12::class.java,
        StubServiceP13::class.java,
        StubServiceP14::class.java,
        StubServiceP15::class.java,
        StubServiceP16::class.java,
        StubServiceP17::class.java,
        StubServiceP18::class.java,
        StubServiceP19::class.java,
    )

    fun activityClass(stubIndex: Int): Class<out BaseVirtualStubActivity> =
        activities[stubIndex.coerceIn(0, activities.lastIndex)]

    fun serviceClass(stubIndex: Int): Class<out BaseVirtualStubService> =
        services[stubIndex.coerceIn(0, services.lastIndex)]
}

abstract class BaseVirtualStubService(private val stubIndex: Int) : Service() {

    private var activeRequest: VirtualLaunchRequest? = null
    private var receiverRegistered = false

    private val killReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VirtualProcessIpc.ACTION_FORCE_STOP_SLOT) return
            val targetStub = intent.getIntExtra(VirtualProcessIpc.EXTRA_STUB_INDEX, -1)
            if (targetStub == stubIndex) {
                activeRequest?.let { req ->
                    VirtualProcessIpc.broadcastProcessState(
                        context = this@BaseVirtualStubService,
                        request = req,
                        pid = Process.myPid(),
                        state = ProcessLifecycleState.STOPPED,
                        message = "Proses :v$stubIndex dihentikan",
                    )
                }
                VirtualAppRuntime.clearSession()
                stopSelf()
                Process.killProcess(Process.myPid())
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                killReceiver,
                IntentFilter(VirtualProcessIpc.ACTION_FORCE_STOP_SLOT),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = VirtualLaunchRequest.fromIntent(intent)
        if (request != null) {
            activeRequest = request
            val session = VirtualAppRuntime.initializeInStubProcess(this, request)
            VirtualProcessIpc.broadcastProcessState(
                context = this,
                request = request,
                pid = session.pid,
                state = ProcessLifecycleState.RUNNING,
                classLoaderReady = session.classLoaderReady,
                targetMainActivity = session.targetMainActivity,
                nativeHooksCount = session.nativeStatus.hookedSymbolsCount,
                hooksInstalled = session.nativeStatus.hooksInstalled,
                message = session.classProbeStatus,
            )
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(killReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_PREPARE_SLOT = "com.jvirtu.virtual.action.PREPARE_SLOT"
    }
}

abstract class BaseVirtualStubActivity(private val stubIndex: Int) : ComponentActivity() {

    private var currentRequest: VirtualLaunchRequest? = null
    private var receiverRegistered = false

    private val forceStopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VirtualProcessIpc.ACTION_FORCE_STOP_SLOT) return
            val targetStub = intent.getIntExtra(VirtualProcessIpc.EXTRA_STUB_INDEX, -1)
            if (targetStub == stubIndex) {
                finishAndRemoveTask()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                forceStopReceiver,
                IntentFilter(VirtualProcessIpc.ACTION_FORCE_STOP_SLOT),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }

        val request = VirtualLaunchRequest.fromIntent(intent)
        currentRequest = request
        val session = if (request != null) {
            VirtualAppRuntime.initializeInStubProcess(this, request).also { ses ->
                VirtualProcessIpc.broadcastProcessState(
                    context = this,
                    request = request,
                    pid = ses.pid,
                    state = ProcessLifecycleState.RUNNING,
                    classLoaderReady = ses.classLoaderReady,
                    targetMainActivity = ses.targetMainActivity,
                    nativeHooksCount = ses.nativeStatus.hookedSymbolsCount,
                    hooksInstalled = ses.nativeStatus.hooksInstalled,
                    message = ses.classProbeStatus,
                )
            }
        } else {
            null
        }

        if (session != null && VirtualAppRuntime.dispatchTargetActivityIfReady(this, session)) {
            finish()
            return
        }

        setContent {
            JVirtuTheme {
                VirtualHostContainerScreen(
                    session = session,
                    onBackToJVirtu = { finish() },
                    onForceStop = {
                        request?.let { req ->
                            VirtualProcessIpc.broadcastProcessState(
                                context = this,
                                request = req,
                                pid = Process.myPid(),
                                state = ProcessLifecycleState.STOPPED,
                                message = "Force Stop dari kontainer :v$stubIndex",
                            )
                        }
                        runCatching {
                            stopService(Intent(this, StubProcessRegistry.serviceClass(stubIndex)))
                        }
                        VirtualAppRuntime.clearSession()
                        finishAndRemoveTask()
                        Process.killProcess(Process.myPid())
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            runCatching { unregisterReceiver(forceStopReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }
}

@Composable
private fun VirtualHostContainerScreen(
    session: VirtualRuntimeSession?,
    onBackToJVirtu: () -> Unit,
    onForceStop: () -> Unit,
) {
    val colors = JVirtuThemeExtras.status
    var probeFeedback by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(
                    text = session?.request?.surfaceMode?.label ?: "Host Container",
                    icon = Icons.Rounded.Layers,
                    tone = PillTone.PRIMARY,
                )
                if (session != null) {
                    StatusPill(
                        text = "PID ${session.pid} • ${session.request.processSuffix}",
                        icon = Icons.Rounded.PlayCircle,
                        tone = PillTone.VERIFIED,
                    )
                }
            }

            if (session == null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.container_missing_session),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Button(onClick = onBackToJVirtu) {
                            Text(stringResource(R.string.action_back_to_jvirtu))
                        }
                    }
                }
                return@Column
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("virtual_host_container_card"),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, colors.hairlineBorder),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = session.request.appName,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${session.request.packageName} • Virtual ${session.request.userId} (UID ${session.request.virtualUid})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(
                            text = if (session.classLoaderReady) "DexClassLoader Ready" else "Context Sandbox",
                            icon = if (session.classLoaderReady) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                            tone = if (session.classLoaderReady) PillTone.VERIFIED else PillTone.WARNING,
                        )
                        StatusPill(
                            text = if (session.nativeStatus.hooksInstalled) {
                                "PLT Aktif (${session.nativeStatus.hookedSymbolsCount})"
                            } else {
                                "${session.nativeStatus.registeredRuleCount} Rules"
                            },
                            icon = Icons.Rounded.Memory,
                            tone = PillTone.PRIMARY,
                        )
                    }

                    Text(
                        text = session.classProbeStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, colors.hairlineBorder),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
                            text = stringResource(R.string.container_isolation_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }

                    ContainerPathBox(label = "Proses OS", value = session.processName)
                    ContainerPathBox(
                        label = "Target Launcher Activity",
                        value = session.targetMainActivity ?: "(tidak ditemukan di manifest host)",
                    )
                    ContainerPathBox(label = "Internal Virtual CE", value = session.virtualFilesPath)
                    ContainerPathBox(label = "External Slot Isolated", value = session.virtualExternalPath)

                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val probe = File(session.virtualFilesPath, ".jvirtu_probe_${session.request.userId}")
                                probe.writeText("slot=${session.request.userId};pid=${session.pid}")
                                val content = probe.readText()
                                probeFeedback = "Isolasi tulis/baca sukses ($content)"
                            }.onFailure { err ->
                                probeFeedback = "Probe gagal: ${err.message}"
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("container_probe_io_button"),
                    ) {
                        Icon(Icons.Rounded.SdStorage, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_probe_slot_io))
                    }

                    probeFeedback?.let { feedback ->
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.verified,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = onBackToJVirtu,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("container_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_back_to_jvirtu))
            }

            Button(
                onClick = onForceStop,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("container_force_stop_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.action_force_stop))
            }
        }
    }
}

@Composable
private fun ContainerPathBox(label: String, value: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

// 20 Manifest-declared isolated stub processes (:v0 .. :v19) managed dynamically by VirtualProcessManager
class StubActivityP0 : BaseVirtualStubActivity(0)
class StubActivityP1 : BaseVirtualStubActivity(1)
class StubActivityP2 : BaseVirtualStubActivity(2)
class StubActivityP3 : BaseVirtualStubActivity(3)
class StubActivityP4 : BaseVirtualStubActivity(4)
class StubActivityP5 : BaseVirtualStubActivity(5)
class StubActivityP6 : BaseVirtualStubActivity(6)
class StubActivityP7 : BaseVirtualStubActivity(7)
class StubActivityP8 : BaseVirtualStubActivity(8)
class StubActivityP9 : BaseVirtualStubActivity(9)
class StubActivityP10 : BaseVirtualStubActivity(10)
class StubActivityP11 : BaseVirtualStubActivity(11)
class StubActivityP12 : BaseVirtualStubActivity(12)
class StubActivityP13 : BaseVirtualStubActivity(13)
class StubActivityP14 : BaseVirtualStubActivity(14)
class StubActivityP15 : BaseVirtualStubActivity(15)
class StubActivityP16 : BaseVirtualStubActivity(16)
class StubActivityP17 : BaseVirtualStubActivity(17)
class StubActivityP18 : BaseVirtualStubActivity(18)
class StubActivityP19 : BaseVirtualStubActivity(19)

class StubServiceP0 : BaseVirtualStubService(0)
class StubServiceP1 : BaseVirtualStubService(1)
class StubServiceP2 : BaseVirtualStubService(2)
class StubServiceP3 : BaseVirtualStubService(3)
class StubServiceP4 : BaseVirtualStubService(4)
class StubServiceP5 : BaseVirtualStubService(5)
class StubServiceP6 : BaseVirtualStubService(6)
class StubServiceP7 : BaseVirtualStubService(7)
class StubServiceP8 : BaseVirtualStubService(8)
class StubServiceP9 : BaseVirtualStubService(9)
class StubServiceP10 : BaseVirtualStubService(10)
class StubServiceP11 : BaseVirtualStubService(11)
class StubServiceP12 : BaseVirtualStubService(12)
class StubServiceP13 : BaseVirtualStubService(13)
class StubServiceP14 : BaseVirtualStubService(14)
class StubServiceP15 : BaseVirtualStubService(15)
class StubServiceP16 : BaseVirtualStubService(16)
class StubServiceP17 : BaseVirtualStubService(17)
class StubServiceP18 : BaseVirtualStubService(18)
class StubServiceP19 : BaseVirtualStubService(19)
