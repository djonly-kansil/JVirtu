package com.example.container

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.R
import com.example.data.ClonedAppEntity
import com.example.data.DiagnosticOutcome
import com.example.data.JVirtuDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Isolated slot Service running inside :vproc0..:vproc3.
 * Handles Binder Messenger IPC from the main launcher process, promotes to
 * mediaPlayback ForegroundService for Android 17 audio hardening compliance,
 * and runs real guest runtime probing + isolation tests inside the child process.
 */
abstract class BaseVirtualStubService : Service() {

    abstract val procSlot: Int

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo
            when (msg.what) {
                MSG_PING -> {
                    val data = Bundle().apply {
                        putInt(KEY_PID, Process.myPid())
                        putInt(KEY_UID, Process.myUid())
                        putString(KEY_PROC_NAME, VirtualSandboxRuntime.currentProcessName())
                        putInt(KEY_PROC_SLOT, procSlot)
                    }
                    sendReply(replyTo, MSG_PING_REPLY, data)
                }

                MSG_RUN_SUITE -> {
                    val cloneId = msg.data.getLong(KEY_CLONE_ID, -1L)
                    val mainPid = msg.data.getInt(KEY_MAIN_PID, -1)
                    val runAudio = msg.data.getBoolean(KEY_RUN_AUDIO, true)
                    serviceScope.launch {
                        executeSuiteForClone(cloneId, mainPid, runAudio, replyTo)
                    }
                }

                MSG_SIMULATE_PROCESS_CRASH -> {
                    // Controlled process termination to verify :main isolation & recovery
                    Process.killProcess(Process.myPid())
                }

                else -> super.handleMessage(msg)
            }
        }
    }

    private val messenger = Messenger(incomingHandler)

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun executeSuiteForClone(
        cloneId: Long,
        mainPid: Int,
        runAudio: Boolean,
        replyTo: Messenger?
    ) {
        val db = JVirtuDatabase.getInstance(applicationContext)
        val clone = db.cloneDao().getCloneById(cloneId)
        if (clone == null) {
            sendReply(replyTo, MSG_SUITE_ERROR, Bundle().apply {
                putString(KEY_ERROR_MSG, "Clone ID $cloneId tidak ditemukan di database.")
            })
            return
        }

        if (runAudio) {
            promoteToMediaForeground(clone)
        }

        val (guestContext, probe) = VirtualSandboxRuntime.probeAndLoadGuest(applicationContext, clone)
        val results = mutableListOf<SandboxTestItem>()

        // 1. ClassLoader, Resources, Safer DCL & Activity.attach boundary probe
        results.add(
            SandboxTestItem(
                testKey = "runtime_load",
                title = "Pemuatan APK & Resources (PathClassLoader + Safer DCL)",
                outcome = if (probe.classLoaderReady && probe.resourcesReady && probe.dclReadOnlyVerified) {
                    DiagnosticOutcome.PASSED
                } else {
                    DiagnosticOutcome.FAILED
                },
                detail = "ClassLoader=${probe.classLoaderReady}, Resources=${probe.resourcesReady}, " +
                    "ReadOnlyDCL=${probe.dclReadOnlyVerified}, NativeLibs=${probe.nativeLibsCount} (.so di ${probe.nativeLibDirPath}). " +
                    probe.activityAttachBlocker
            )
        )

        // 2. Data, SharedPreferences, SQLite & ContentProvider isolation
        if (guestContext != null) {
            results.add(VirtualSandboxRuntime.runIsolatedDataTest(guestContext, clone))
        } else {
            results.add(
                SandboxTestItem(
                    testKey = "isolated_data",
                    title = "Uji Isolasi Data, Prefs, SQLite & Provider",
                    outcome = DiagnosticOutcome.FAILED,
                    detail = probe.errorSummary ?: "GuestContext gagal dibuat."
                )
            )
        }

        // 3. Real Audio playback & AudioFocus inside :vprocN
        if (runAudio) {
            results.add(VirtualSandboxRuntime.runRealAudioTest(applicationContext, procSlot))
        } else {
            results.add(
                SandboxTestItem(
                    testKey = "audio_runtime",
                    title = "Uji Audio Nyata & AudioFocus (:vproc$procSlot)",
                    outcome = DiagnosticOutcome.NOT_TESTED,
                    detail = "Dilewati oleh opsi pengujian."
                )
            )
        }

        // 4. Permission & Network boundary check
        results.add(VirtualSandboxRuntime.runPermissionAndNetworkTest(applicationContext, clone))

        // 5. Multi-process isolation & stability
        results.add(VirtualSandboxRuntime.runProcessStabilityTest(mainPid, clone, probe))

        // 6. GMS & Unmodified Third-Party Activity Hook honesty item
        results.add(
            SandboxTestItem(
                testKey = "gms_and_activity_hook",
                title = "Isolasi Activity Pihak Ketiga & Google Play Services",
                outcome = DiagnosticOutcome.FAILED,
                detail = if (clone.hasGmsDependency) {
                    "Diblokir OS: APK mendeklarasikan ketergantungan GMS dan sistem non-root tanpa hidden API bypass menolak hook Binder AMS/PMS serta verifikasi sertifikat GMS."
                } else {
                    "Diblokir OS (API 31–37 non-root): Activity pihak ketiga yang tidak terdaftar di host AndroidManifest tidak dapat memanggil Activity.attach() tanpa hidden API bypass."
                }
            )
        )

        if (runAudio) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }

        val keys = results.map { it.testKey }.toTypedArray()
        val titles = results.map { it.title }.toTypedArray()
        val outcomes = results.map { it.outcome.name }.toTypedArray()
        val details = results.map { it.detail }.toTypedArray()

        val bundle = Bundle().apply {
            putLong(KEY_CLONE_ID, cloneId)
            putInt(KEY_PID, probe.pid)
            putString(KEY_PROC_NAME, probe.processName)
            putInt(KEY_PSS_KB, probe.pssTotalKb)
            putStringArray(KEY_TEST_KEYS, keys)
            putStringArray(KEY_TEST_TITLES, titles)
            putStringArray(KEY_TEST_OUTCOMES, outcomes)
            putStringArray(KEY_TEST_DETAILS, details)
        }
        sendReply(replyTo, MSG_SUITE_RESULT, bundle)
    }

    private fun promoteToMediaForeground(clone: ClonedAppEntity) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "jvirtu_vproc_$procSlot"
        val channel = NotificationChannel(
            channelId,
            "JVirtu Container :vproc$procSlot",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("JVirtu :vproc$procSlot (${clone.displayName})")
            .setContentText("Menjalankan isolasi proses & audio slot v${clone.virtualSlot}")
            .setOngoing(true)
            .build()

        runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, 4100 + procSlot, notification, fgsType)
        }
    }

    private fun sendReply(replyTo: Messenger?, what: Int, data: Bundle) {
        if (replyTo == null) return
        runCatching {
            val reply = Message.obtain(null, what).apply { this.data = data }
            replyTo.send(reply)
        }
    }

    companion object {
        const val MSG_PING = 1
        const val MSG_PING_REPLY = 2
        const val MSG_RUN_SUITE = 3
        const val MSG_SUITE_RESULT = 4
        const val MSG_SUITE_ERROR = 5
        const val MSG_SIMULATE_PROCESS_CRASH = 6

        const val KEY_CLONE_ID = "clone_id"
        const val KEY_MAIN_PID = "main_pid"
        const val KEY_RUN_AUDIO = "run_audio"
        const val KEY_PID = "pid"
        const val KEY_UID = "uid"
        const val KEY_PROC_NAME = "proc_name"
        const val KEY_PROC_SLOT = "proc_slot"
        const val KEY_PSS_KB = "pss_kb"
        const val KEY_ERROR_MSG = "error_msg"
        const val KEY_TEST_KEYS = "test_keys"
        const val KEY_TEST_TITLES = "test_titles"
        const val KEY_TEST_OUTCOMES = "test_outcomes"
        const val KEY_TEST_DETAILS = "test_details"
    }
}

class VirtualStubService0 : BaseVirtualStubService() { override val procSlot: Int = 0 }
class VirtualStubService1 : BaseVirtualStubService() { override val procSlot: Int = 1 }
class VirtualStubService2 : BaseVirtualStubService() { override val procSlot: Int = 2 }
class VirtualStubService3 : BaseVirtualStubService() { override val procSlot: Int = 3 }
