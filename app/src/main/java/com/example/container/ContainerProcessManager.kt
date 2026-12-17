package com.example.container

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import com.example.data.ClonedAppEntity
import com.example.data.DiagnosticOutcome
import com.example.data.DiagnosticReportEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

data class ProcessStatusSnapshot(
    val procSlot: Int,
    val processName: String,
    val pid: Int,
    val mainPid: Int,
    val isConnected: Boolean,
    val lastPssKb: Int = 0
)

/**
 * Coordinates Binder Messenger communication between the main UI process (:main)
 * and isolated child container processes (:vproc0..:vproc3).
 */
object ContainerProcessManager {

    fun stubActivityClassFor(procSlot: Int): Class<*> = when (procSlot.mod(4)) {
        0 -> VirtualStubActivity0::class.java
        1 -> VirtualStubActivity1::class.java
        2 -> VirtualStubActivity2::class.java
        else -> VirtualStubActivity3::class.java
    }

    fun stubServiceClassFor(procSlot: Int): Class<*> = when (procSlot.mod(4)) {
        0 -> VirtualStubService0::class.java
        1 -> VirtualStubService1::class.java
        2 -> VirtualStubService2::class.java
        else -> VirtualStubService3::class.java
    }

    fun launchCloneInIsolatedActivity(context: Context, clone: ClonedAppEntity) {
        val intent = Intent(context, stubActivityClassFor(clone.assignedProcSlot)).apply {
            putExtra(BaseVirtualStubService.KEY_CLONE_ID, clone.id)
            putExtra(BaseVirtualStubService.KEY_MAIN_PID, Process.myPid())
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun queryRunningSlotProcesses(context: Context): List<ProcessStatusSnapshot> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mainPid = Process.myPid()
        val running = am.runningAppProcesses.orEmpty()
        return (0..3).map { slot ->
            val expectedSuffix = ":vproc$slot"
            val matched = running.firstOrNull { it.processName.endsWith(expectedSuffix) }
            ProcessStatusSnapshot(
                procSlot = slot,
                processName = matched?.processName ?: "${context.packageName}$expectedSuffix",
                pid = matched?.pid ?: -1,
                mainPid = mainPid,
                isConnected = matched != null
            )
        }
    }

    suspend fun runIsolatedProcessSuite(
        context: Context,
        clone: ClonedAppEntity,
        runAudio: Boolean
    ): List<DiagnosticReportEntity> {
        val appContext = context.applicationContext
        val serviceClass = stubServiceClassFor(clone.assignedProcSlot)
        val mainPid = Process.myPid()
        val resultDeferred = CompletableDeferred<List<DiagnosticReportEntity>>()

        val replyHandler = object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                when (msg.what) {
                    BaseVirtualStubService.MSG_SUITE_RESULT -> {
                        val b = msg.data
                        val pid = b.getInt(BaseVirtualStubService.KEY_PID, -1)
                        val procName = b.getString(BaseVirtualStubService.KEY_PROC_NAME).orEmpty()
                        val keys = b.getStringArray(BaseVirtualStubService.KEY_TEST_KEYS).orEmpty()
                        val titles = b.getStringArray(BaseVirtualStubService.KEY_TEST_TITLES).orEmpty()
                        val outcomes = b.getStringArray(BaseVirtualStubService.KEY_TEST_OUTCOMES).orEmpty()
                        val details = b.getStringArray(BaseVirtualStubService.KEY_TEST_DETAILS).orEmpty()

                        val reports = keys.indices.map { i ->
                            DiagnosticReportEntity(
                                cloneId = clone.id,
                                virtualSlot = clone.virtualSlot,
                                processName = "$procName (PID $pid)",
                                testKey = keys[i],
                                title = titles.getOrElse(i) { keys[i] },
                                outcome = outcomes.getOrElse(i) { DiagnosticOutcome.FAILED.name },
                                detail = details.getOrElse(i) { "" }
                            )
                        }
                        resultDeferred.complete(reports)
                    }

                    BaseVirtualStubService.MSG_SUITE_ERROR -> {
                        val err = msg.data.getString(BaseVirtualStubService.KEY_ERROR_MSG) ?: "Unknown error"
                        resultDeferred.complete(
                            listOf(
                                DiagnosticReportEntity(
                                    cloneId = clone.id,
                                    virtualSlot = clone.virtualSlot,
                                    processName = ":vproc${clone.assignedProcSlot}",
                                    testKey = "ipc_error",
                                    title = "Komunikasi Proses Kontainer",
                                    outcome = DiagnosticOutcome.FAILED.name,
                                    detail = err
                                )
                            )
                        )
                    }
                }
            }
        }
        val replyMessenger = Messenger(replyHandler)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val remote = Messenger(service)
                val msg = Message.obtain(null, BaseVirtualStubService.MSG_RUN_SUITE).apply {
                    this.replyTo = replyMessenger
                    data = Bundle().apply {
                        putLong(BaseVirtualStubService.KEY_CLONE_ID, clone.id)
                        putInt(BaseVirtualStubService.KEY_MAIN_PID, mainPid)
                        putBoolean(BaseVirtualStubService.KEY_RUN_AUDIO, runAudio)
                    }
                }
                runCatching { remote.send(msg) }.onFailure { err ->
                    if (!resultDeferred.isCompleted) {
                        resultDeferred.complete(
                            listOf(
                                DiagnosticReportEntity(
                                    cloneId = clone.id,
                                    virtualSlot = clone.virtualSlot,
                                    processName = ":vproc${clone.assignedProcSlot}",
                                    testKey = "ipc_send_failed",
                                    title = "Kirim Perintah Binder",
                                    outcome = DiagnosticOutcome.FAILED.name,
                                    detail = "${err.javaClass.simpleName}: ${err.message}"
                                )
                            )
                        )
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!resultDeferred.isCompleted) {
                    resultDeferred.complete(
                        listOf(
                            DiagnosticReportEntity(
                                cloneId = clone.id,
                                virtualSlot = clone.virtualSlot,
                                processName = ":vproc${clone.assignedProcSlot}",
                                testKey = "process_disconnected",
                                title = "Stabilitas Proses Anak",
                                outcome = DiagnosticOutcome.FAILED.name,
                                detail = "Proses :vproc${clone.assignedProcSlot} terputus saat eksekusi."
                            )
                        )
                    )
                }
            }
        }

        val bound = runCatching {
            appContext.bindService(Intent(appContext, serviceClass), connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)

        if (!bound) {
            return listOf(
                DiagnosticReportEntity(
                    cloneId = clone.id,
                    virtualSlot = clone.virtualSlot,
                    processName = ":vproc${clone.assignedProcSlot}",
                    testKey = "bind_failed",
                    title = "Binding Proses Terisolasi",
                    outcome = DiagnosticOutcome.FAILED.name,
                    detail = "Gagal melakukan bindService ke ${serviceClass.simpleName}."
                )
            )
        }

        val reports = withTimeoutOrNull(12_000L) { resultDeferred.await() }
            ?: listOf(
                DiagnosticReportEntity(
                    cloneId = clone.id,
                    virtualSlot = clone.virtualSlot,
                    processName = ":vproc${clone.assignedProcSlot}",
                    testKey = "ipc_timeout",
                    title = "Timeout Proses Terisolasi",
                    outcome = DiagnosticOutcome.FAILED.name,
                    detail = "Proses :vproc${clone.assignedProcSlot} tidak merespons dalam 12 detik."
                )
            )

        runCatching { appContext.unbindService(connection) }
        return reports
    }

    suspend fun triggerControlledChildCrashAndVerifyHostAlive(
        context: Context,
        procSlot: Int
    ): DiagnosticReportEntity {
        val appContext = context.applicationContext
        val serviceClass = stubServiceClassFor(procSlot)
        val disconnectSignal = CompletableDeferred<String>()

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val remote = Messenger(service)
                val msg = Message.obtain(null, BaseVirtualStubService.MSG_SIMULATE_PROCESS_CRASH)
                runCatching { remote.send(msg) }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                disconnectSignal.complete("Proses :vproc$procSlot berhenti terisolasi, proses utama :main (PID ${Process.myPid()}) tetap aktif.")
            }
        }

        val bound = runCatching {
            appContext.bindService(Intent(appContext, serviceClass), connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)

        if (!bound) {
            return DiagnosticReportEntity(
                cloneId = 0L,
                virtualSlot = procSlot,
                processName = ":vproc$procSlot",
                testKey = "crash_containment",
                title = "Uji Isolasi Crash Proses (:vproc$procSlot)",
                outcome = DiagnosticOutcome.FAILED.name,
                detail = "Gagal mengikat service untuk uji terminasi proses."
            )
        }

        val msg = withTimeoutOrNull(5_000L) { disconnectSignal.await() }
        runCatching { appContext.unbindService(connection) }

        return DiagnosticReportEntity(
            cloneId = 0L,
            virtualSlot = procSlot,
            processName = ":vproc$procSlot",
            testKey = "crash_containment",
            title = "Uji Isolasi Crash Proses (:vproc$procSlot)",
            outcome = if (msg != null) DiagnosticOutcome.PASSED.name else DiagnosticOutcome.FAILED.name,
            detail = msg ?: "Tidak menerima sinyal onServiceDisconnected dalam 5 detik."
        )
    }
}
