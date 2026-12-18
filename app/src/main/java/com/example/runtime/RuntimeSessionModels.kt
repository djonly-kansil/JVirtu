package com.example.runtime

enum class RuntimeSessionState {
  INITIALIZING,
  APPLICATION_READY,
  ACTIVE,
  STOPPING,
  STOPPED,
  CRASHED,
}

enum class CompatibilityStatus(val label: String) {
  WORKING("WORKING"),
  PARTIAL("PARTIAL"),
  HOST_MEDIATED("HOST-MEDIATED"),
  EXPERIMENTAL("EXPERIMENTAL"),
  UNSUPPORTED("UNSUPPORTED"),
  NOT_TESTED("NOT TESTED"),
  BLOCKED("BLOCKED"),
}

data class AdapterProbeResult(
  val component: String,
  val status: CompatibilityStatus,
  val detail: String,
)

data class CrashRecord(
  val timestampMillis: Long,
  val sessionId: String,
  val exceptionClass: String,
  val message: String,
  val stackTraceSummary: String,
  val component: String,
)

data class SessionSnapshot(
  val sessionId: String,
  val instanceId: String,
  val packageId: String,
  val state: RuntimeSessionState,
  val startedAtMillis: Long,
  val resourceStrategy: String,
  val selectedNativeAbi: String = "noarch",
  val extractedNativeCount: Int = 0,
  val activeActivityCount: Int,
  val taskStack: List<String> = emptyList(),
  val adapterProbes: List<AdapterProbeResult>,
  val lastCrash: CrashRecord?,
)
