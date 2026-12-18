package com.example.runtime

import android.app.Activity
import android.app.Instrumentation
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.view.ContextThemeWrapper
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.storage.VirtualStorageManager

/**
 * Isolated framework adapter attaching virtual Guest context, resources, application, and
 * instrumentation to a Guest Activity instantiated via HostAppComponentFactory.
 * Every reflection step is guarded and recorded as an AdapterProbeResult.
 */
object VirtualActivityAdapter {

  fun attachVirtualEnvironment(
    activity: Activity,
    launchRecord: PendingLaunchRecord,
    storageManager: VirtualStorageManager,
  ): List<AdapterProbeResult> {
    val session = launchRecord.session
    val originalBase = activity.baseContext
    val virtualContext = VirtualGuestContext(originalBase, session, storageManager)

    val probes = mutableListOf<AdapterProbeResult>()

    probes +=
      injectFieldProbe(
        componentName = "ContextWrapper.mBase",
        target = activity,
        ownerClass = ContextWrapper::class.java,
        fieldName = "mBase",
        value = virtualContext,
        successStatus = CompatibilityStatus.EXPERIMENTAL,
      )

    probes +=
      injectFieldProbe(
        componentName = "ContextThemeWrapper.mResources",
        target = activity,
        ownerClass = ContextThemeWrapper::class.java,
        fieldName = "mResources",
        value = session.guestResources,
        successStatus = CompatibilityStatus.EXPERIMENTAL,
      )

    probes +=
      injectFieldProbe(
        componentName = "ContextThemeWrapper.mTheme",
        target = activity,
        ownerClass = ContextThemeWrapper::class.java,
        fieldName = "mTheme",
        value = null,
        successStatus = CompatibilityStatus.EXPERIMENTAL,
      )

    session.guestApplication?.let { guestApp ->
      probes +=
        injectFieldProbe(
          componentName = "Activity.mApplication",
          target = activity,
          ownerClass = Activity::class.java,
          fieldName = "mApplication",
          value = guestApp,
          successStatus = CompatibilityStatus.EXPERIMENTAL,
        )
    }

    val originalInstrumentation =
      readField<Instrumentation>(activity, Activity::class.java, "mInstrumentation")
    probes +=
      injectFieldProbe(
        componentName = "Activity.mInstrumentation",
        target = activity,
        ownerClass = Activity::class.java,
        fieldName = "mInstrumentation",
        value = VirtualInstrumentation(originalInstrumentation, session),
        successStatus = CompatibilityStatus.EXPERIMENTAL,
      )

    launchRecord.guestIntent?.let { guestIntent ->
      activity.intent = Intent(guestIntent)
      probes +=
        AdapterProbeResult(
          component = "Activity.setIntent",
          status = CompatibilityStatus.WORKING,
          detail = "Restored Guest Intent extras",
        )
    }

    runCatching {
      val taskLabel = "${session.packageRecord.label} (${session.instanceRecord.displayName})"
      val paletteColors = intArrayOf(0xFF0061A4.toInt(), 0xFF006874.toInt(), 0xFF984061.toInt(), 0xFF4D6705.toInt(), 0xFF8B5000.toInt(), 0xFF5D5392.toInt())
      val accentColor = paletteColors[session.instanceRecord.badgeColorIndex.mod(paletteColors.size)]
      val desc =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          android.app.ActivityManager.TaskDescription.Builder()
            .setLabel(taskLabel)
            .setPrimaryColor(accentColor)
            .build()
        } else {
          @Suppress("DEPRECATION")
          android.app.ActivityManager.TaskDescription(taskLabel, null, accentColor)
        }
      activity.setTaskDescription(desc)
    }

    probes.forEach { session.recordProbe(it) }

    val summary = probes.joinToString(", ") { "${it.component}=${it.status.label}" }
    RuntimeLogStore.log(
      level =
        if (probes.any { it.status == CompatibilityStatus.BLOCKED }) LogLevel.WARN
        else LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = activity.javaClass.name,
      event = "ACTIVITY_VIRTUAL_ENV_ATTACHED",
      detail = summary,
    )
    return probes
  }

  private fun injectFieldProbe(
    componentName: String,
    target: Any,
    ownerClass: Class<*>,
    fieldName: String,
    value: Any?,
    successStatus: CompatibilityStatus,
  ): AdapterProbeResult {
    return runCatching {
      val field = ownerClass.getDeclaredField(fieldName)
      field.isAccessible = true
      field.set(target, value)
      AdapterProbeResult(
        component = componentName,
        status = successStatus,
        detail = "Injected successfully",
      )
    }.getOrElse { err ->
      AdapterProbeResult(
        component = componentName,
        status = CompatibilityStatus.BLOCKED,
        detail = "${err.javaClass.simpleName}: ${err.message}",
      )
    }
  }

  @Suppress("UNCHECKED_CAST")
  private fun <T> readField(target: Any, ownerClass: Class<*>, fieldName: String): T? {
    return runCatching {
      val field = ownerClass.getDeclaredField(fieldName)
      field.isAccessible = true
      field.get(target) as? T
    }.getOrNull()
  }
}
