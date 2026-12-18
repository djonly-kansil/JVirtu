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

  /**
   * Invoked from HostAppComponentFactory immediately after instantiating the Guest Activity,
   * BEFORE Activity.attach() and ActivityThread's initial setTheme() call.
   * Setting ContextThemeWrapper.mResources early guarantees the framework constructs Activity's
   * initial mTheme directly from session.guestResources instead of Host Resources.
   */
  fun preAttachResources(
    activity: Activity,
    launchRecord: PendingLaunchRecord,
  ) {
    runCatching {
      val field = ContextThemeWrapper::class.java.getDeclaredField("mResources")
      field.isAccessible = true
      field.set(activity, launchRecord.session.guestResources)
    }
  }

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

    probes += applyGuestThemeProbe(activity, launchRecord)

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

  private fun applyGuestThemeProbe(
    activity: Activity,
    launchRecord: PendingLaunchRecord,
  ): AdapterProbeResult {
    val session = launchRecord.session
    val guestRes = session.guestResources
    val guestThemeResId =
      if (VirtualRuntimeManager.isInitialized()) {
        VirtualRuntimeManager.packageManagerFacade.resolveThemeResId(
          session.packageRecord,
          launchRecord.targetActivityClassName,
        )
      } else {
        session.packageRecord.activityThemes[launchRecord.targetActivityClassName]
          ?: session.packageRecord.applicationThemeResId
      }

    return runCatching {
      val currentTheme = activity.theme
      val alreadyBoundToGuest =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
          currentTheme?.resources === guestRes
        } else {
          true
        }

      if (!alreadyBoundToGuest) {
        // Fallback reset if preAttachResources wasn't invoked prior to Activity.setTheme()
        runCatching {
          val mThemeField = ContextThemeWrapper::class.java.getDeclaredField("mTheme")
          mThemeField.isAccessible = true
          mThemeField.set(activity, null)
        }
      }

      val resolvedTheme =
        if (guestThemeResId != 0) guestThemeResId
        else android.R.style.Theme_Material_Light_NoActionBar

      val activeTheme = activity.theme
      val nowBoundToGuest =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
          activeTheme?.resources === guestRes
        } else {
          true
        }

      if (activeTheme != null && nowBoundToGuest) {
        val freshGuestTheme = guestRes.newTheme()
        freshGuestTheme.applyStyle(resolvedTheme, true)
        activeTheme.setTo(freshGuestTheme)
        activity.setTheme(resolvedTheme)
        AdapterProbeResult(
          component = "Theme.guestBinding",
          status = CompatibilityStatus.WORKING,
          detail = "Bound via Guest Resources (theme=0x${resolvedTheme.toString(16)})",
        )
      } else {
        // Even if OS kept stub Theme object, apply resolvedTheme best-effort via public API
        runCatching { activity.setTheme(resolvedTheme) }
        AdapterProbeResult(
          component = "Theme.guestBinding",
          status = CompatibilityStatus.PARTIAL,
          detail = "Theme resources mismatch (theme=0x${resolvedTheme.toString(16)})",
        )
      }
    }.getOrElse { err ->
      AdapterProbeResult(
        component = "Theme.guestBinding",
        status = CompatibilityStatus.BLOCKED,
        detail = "${err.javaClass.simpleName}: ${err.message}",
      )
    }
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
