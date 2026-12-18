package com.example

import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogEntry
import com.example.runtime.AdapterProbeResult
import com.example.runtime.CompatibilityStatus
import com.example.runtime.CrashBoundary
import com.example.runtime.GuestClassLoaderFactory
import com.example.runtime.RuntimeSessionState
import com.example.runtime.SessionSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Stage2RuntimeUnitTest {

  @Test
  fun buildDexPath_joinsBaseAndDistinctSplits() {
    val result =
      GuestClassLoaderFactory.buildDexPath(
        baseApkPath = "/data/base.apk",
        splitApkPaths = listOf("/data/split_arm64.apk", "/data/base.apk", "", "/data/split_en.apk"),
      )
    assertEquals(
      listOf("/data/base.apk", "/data/split_arm64.apk", "/data/split_en.apk")
        .joinToString(File.pathSeparator),
      result,
    )
  }

  @Test
  fun crashBoundary_extractsRootCauseAndStackSummary() {
    val root = IllegalStateException("missing resource 0x7f010001")
    val wrapper = RuntimeException("Activity launch failed", root)

    val record =
      CrashBoundary.buildCrashRecord(
        sessionId = "sess_1234",
        component = "com.jvirtu.fixture.poc.FixtureMainActivity",
        throwable = wrapper,
      )

    assertEquals("sess_1234", record.sessionId)
    assertEquals(IllegalStateException::class.java.name, record.exceptionClass)
    assertEquals("missing resource 0x7f010001", record.message)
    assertTrue(record.stackTraceSummary.contains("IllegalStateException"))
  }

  @Test
  fun runtimeLogEntry_formatsRequiredStructuredFields() {
    val entry =
      RuntimeLogEntry(
        timestamp = "2026-12-17 16:00:00.000",
        level = LogLevel.WARN,
        packageId = "pkg_1",
        instanceId = "inst_a",
        sessionId = "sess_a",
        component = "VirtualActivityAdapter",
        event = "PROBE",
        detail = "mBase=EXPERIMENTAL",
      )
    val line = entry.formatLine()
    assertTrue(line.contains("[WARN]"))
    assertTrue(line.contains("pkg=pkg_1"))
    assertTrue(line.contains("inst=inst_a"))
    assertTrue(line.contains("sess=sess_a"))
    assertTrue(line.contains("comp=VirtualActivityAdapter"))
    assertTrue(line.contains("event=PROBE"))
    assertTrue(line.contains("mBase=EXPERIMENTAL"))
  }

  @Test
  fun sessionSnapshot_holdsProbesAndState() {
    val snap =
      SessionSnapshot(
        sessionId = "sess_9",
        instanceId = "inst_9",
        packageId = "pkg_9",
        state = RuntimeSessionState.ACTIVE,
        startedAtMillis = 1000L,
        resourceStrategy = "PUBLIC_SDK_GET_RESOURCES_FOR_APP",
        activeActivityCount = 2,
        adapterProbes =
          listOf(
            AdapterProbeResult("DexClassLoader", CompatibilityStatus.WORKING, "ok"),
            AdapterProbeResult("ContextWrapper.mBase", CompatibilityStatus.EXPERIMENTAL, "ok"),
          ),
        lastCrash = null,
      )
    assertEquals(RuntimeSessionState.ACTIVE, snap.state)
    assertEquals(2, snap.activeActivityCount)
    assertEquals("EXPERIMENTAL", snap.adapterProbes[1].status.label)
  }
}
