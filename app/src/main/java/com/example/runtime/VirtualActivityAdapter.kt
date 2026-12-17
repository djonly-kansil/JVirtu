package com.example.runtime

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.view.ContextThemeWrapper
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.storage.VirtualStorageManager

/**
 * Isolated framework adapter attaching virtual Guest context, resources, application, and
 * instrumentation to a Guest Activity instantiated via HostAppComponentFactory.
 * Every reflection step is guarded and explicitly logged for Android 13 diagnostics.
 */
object VirtualActivityAdapter {

  fun attachVirtualEnvironment(
    activity: Activity,
    launchRecord: PendingLaunchRecord,
    storageManager: VirtualStorageManager,
  ) {
    val session = launchRecord.session
    val originalBase = activity.baseContext
    val virtualContext = VirtualGuestContext(originalBase, session, storageManager)

    val results = mutableListOf<String>()

    // 1. Replace ContextWrapper.mBase so Activity.getFilesDir/SharedPrefs/Databases route to instance
    results +=
      injectField(
        target = activity,
        ownerClass = ContextWrapper::class.java,
        fieldName = "mBase",
        value = virtualContext,
      )

    // 2. Replace ContextThemeWrapper.mResources & reset mTheme so Guest XML/strings/drawables resolve
    results +=
      injectField(
        target = activity,
        ownerClass = ContextThemeWrapper::class.java,
        fieldName = "mResources",
        value = session.guestResources,
      )
    results +=
      injectField(
        target = activity,
        ownerClass = ContextThemeWrapper::class.java,
        fieldName = "mTheme",
        value = null,
      )

    // 3. Replace Activity.mApplication with Guest Application instance
    session.guestApplication?.let { guestApp ->
      results +=
        injectField(
          target = activity,
          ownerClass = Activity::class.java,
          fieldName = "mApplication",
          value = guestApp,
        )
    }

    // 4. Wrap Activity.mInstrumentation so Guest Activity.startActivity routes through Host Stubs
    val originalInstrumentation = readField<Instrumentation>(activity, Activity::class.java, "mInstrumentation")
    results +=
      injectField(
        target = activity,
        ownerClass = Activity::class.java,
        fieldName = "mInstrumentation",
        value = VirtualInstrumentation(originalInstrumentation, session),
      )

    // 5. Restore original Guest Intent extras/component on the Activity
    launchRecord.guestIntent?.let { guestIntent ->
      val mergedIntent = Intent(guestIntent)
      activity.intent = mergedIntent
      results += "mIntent=OK"
    }

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = session.packageRecord.virtualPackageId,
      instanceId = session.instanceId,
      sessionId = session.sessionId,
      component = activity.javaClass.name,
      event = "ACTIVITY_VIRTUAL_ENV_ATTACHED",
      detail = results.joinToString(", "),
    )
  }

  private fun injectField(
    target: Any,
    ownerClass: Class<*>,
    fieldName: String,
    value: Any?,
  ): String {
    return runCatching {
      val field = ownerClass.getDeclaredField(fieldName)
      field.isAccessible = true
      field.set(target, value)
      "$fieldName=OK"
    }.getOrElse { err ->
      "$fieldName=FAIL(${err.javaClass.simpleName}:${err.message})"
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
