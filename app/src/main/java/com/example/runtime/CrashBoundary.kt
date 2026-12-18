package com.example.runtime

import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.InstanceStatus
import com.example.registry.VirtualRegistryRepository
import com.example.storage.VirtualStorageManager
import org.json.JSONObject
import java.io.File

/**
 * Non-swallowing crash observer & persistent CrashRecord store for Guest runtime sessions.
 * Records Guest crashes to instance config/last_crash.json and logs before delegating to OS handler.
 */
object CrashBoundary {
  private const val CRASH_FILE_NAME = "last_crash.json"
  @Volatile private var installed = false
  private var previousHandler: Thread.UncaughtExceptionHandler? = null

  fun installUncaughtObserver(
    storageManager: VirtualStorageManager,
    registryRepository: VirtualRegistryRepository,
    activeSessionProvider: () -> List<GuestRuntimeSession>,
  ) {
    if (installed) return
    synchronized(this) {
      if (installed) return
      previousHandler = Thread.getDefaultUncaughtExceptionHandler()
      Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        runCatching {
          val matchingSession = findSessionForThrowable(throwable, activeSessionProvider())
          if (matchingSession != null) {
            val record =
              buildCrashRecord(
                sessionId = matchingSession.sessionId,
                component = "${thread.name}:${matchingSession.packageRecord.packageName}",
                throwable = throwable,
              )
            saveCrashRecord(storageManager, matchingSession.instanceId, record)
            matchingSession.state = RuntimeSessionState.CRASHED
            matchingSession.lastCrash = record
            registryRepository.updateInstanceState(
              instanceId = matchingSession.instanceId,
              status = InstanceStatus.CRASHED,
              lastError = "${record.exceptionClass}: ${record.message}",
            )
            RuntimeLogStore.log(
              level = LogLevel.ERROR,
              packageId = matchingSession.packageRecord.virtualPackageId,
              instanceId = matchingSession.instanceId,
              sessionId = matchingSession.sessionId,
              component = record.component,
              event = "UNCAUGHT_GUEST_CRASH",
              detail = "${record.exceptionClass}: ${record.message}",
              throwable = throwable,
            )
          }
        }
        // Always delegate to previous/OS handler; never swallow process-fatal throwables silently.
        previousHandler?.uncaughtException(thread, throwable)
      }
      installed = true
    }
  }

  fun buildCrashRecord(sessionId: String, component: String, throwable: Throwable): CrashRecord {
    val root = generateSequence(throwable) { it.cause }.last()
    val trace = throwable.stackTraceToString().take(3000)
    return CrashRecord(
      timestampMillis = System.currentTimeMillis(),
      sessionId = sessionId,
      exceptionClass = root.javaClass.name,
      message = root.message ?: "(no message)",
      stackTraceSummary = "${root.javaClass.name}: ${root.message ?: "(no message)"}\n$trace",
      component = component,
    )
  }

  fun saveCrashRecord(
    storageManager: VirtualStorageManager,
    instanceId: String,
    record: CrashRecord,
  ) {
    val configDir = storageManager.instancePaths(instanceId).configDir
    val file = File(configDir, CRASH_FILE_NAME)
    val json =
      JSONObject().apply {
        put("timestampMillis", record.timestampMillis)
        put("sessionId", record.sessionId)
        put("exceptionClass", record.exceptionClass)
        put("message", record.message)
        put("stackTraceSummary", record.stackTraceSummary)
        put("component", record.component)
      }
    storageManager.writeAtomicText(file, json.toString(2))
  }

  fun readCrashRecord(storageManager: VirtualStorageManager, instanceId: String): CrashRecord? {
    val file = File(storageManager.instancePaths(instanceId).configDir, CRASH_FILE_NAME)
    if (!file.exists()) return null
    return runCatching {
      val json = JSONObject(file.readText(Charsets.UTF_8))
      CrashRecord(
        timestampMillis = json.getLong("timestampMillis"),
        sessionId = json.getString("sessionId"),
        exceptionClass = json.getString("exceptionClass"),
        message = json.getString("message"),
        stackTraceSummary = json.getString("stackTraceSummary"),
        component = json.getString("component"),
      )
    }.getOrNull()
  }

  fun clearCrashRecord(storageManager: VirtualStorageManager, instanceId: String) {
    val file = File(storageManager.instancePaths(instanceId).configDir, CRASH_FILE_NAME)
    if (file.exists()) file.delete()
  }

  private fun findSessionForThrowable(
    throwable: Throwable,
    sessions: List<GuestRuntimeSession>,
  ): GuestRuntimeSession? {
    if (sessions.isEmpty()) return null
    val traceClasses =
      generateSequence(throwable) { it.cause }
        .flatMap { it.stackTrace.asSequence() }
        .map { it.className }
        .toList()
    return sessions.firstOrNull { session ->
      val pkgPrefix = session.packageRecord.packageName
      traceClasses.any { cls -> cls.startsWith(pkgPrefix) }
    } ?: sessions.lastOrNull { it.state == RuntimeSessionState.ACTIVE }
  }
}
