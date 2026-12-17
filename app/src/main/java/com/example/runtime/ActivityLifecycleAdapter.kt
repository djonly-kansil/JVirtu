package com.example.runtime

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.IBinder
import java.lang.reflect.Field

data class ActivityAttachTelemetry(
  val attachedFields: List<String>,
  val blockedOrMissingFields: List<String>,
  val usedPublicInstrumentationCallbacks: Boolean,
)

/**
 * Isolated experimental lifecycle adapter for hosting unmodified Guest Activity subclasses inside
 * Host StubActivity slots on Android 13 without VMRuntime hidden-API exemptions.
 */
class ActivityLifecycleAdapter(
  private val instrumentation: Instrumentation = Instrumentation(),
) {

  fun instantiateAndAttachGuestApplication(
    classLoader: ClassLoader,
    appClassName: String?,
    guestContext: GuestContextWrapper,
  ): Application {
    val resolvedName = appClassName?.takeIf { it.isNotBlank() } ?: Application::class.java.name
    val app = instrumentation.newApplication(classLoader, resolvedName, guestContext)
    guestContext.bindGuestApplicationContext(app)
    instrumentation.callApplicationOnCreate(app)
    return app
  }

  fun createAndBindGuestActivity(
    stubActivity: Activity,
    guestClassLoader: ClassLoader,
    guestActivityClassName: String,
    guestIntent: Intent,
    guestContext: GuestContextWrapper,
    guestApplication: Application,
  ): Pair<Activity, ActivityAttachTelemetry> {
    val guestActivity = instrumentation.newActivity(
      guestClassLoader,
      guestActivityClassName,
      guestIntent,
    )

    // 1. Attach ContextWrapper base context (protected method on public SDK ContextWrapper)
    val attachBase = ContextWrapper::class.java.getDeclaredMethod(
      "attachBaseContext",
      Context::class.java,
    )
    attachBase.isAccessible = true
    attachBase.invoke(guestActivity, guestContext)

    // 2. Bind essential Activity host references via isolated reflection with explicit telemetry
    val attached = mutableListOf<String>()
    val blocked = mutableListOf<String>()

    fun copyField(fieldName: String, valueOverride: Any? = null) {
      runCatching {
        val field = findField(Activity::class.java, fieldName)
        field.isAccessible = true
        val value = valueOverride ?: field.get(stubActivity)
        field.set(guestActivity, value)
        attached += fieldName
      }.onFailure { err ->
        blocked += "$fieldName (${err.javaClass.simpleName})"
      }
    }

    copyField("mWindow", stubActivity.window)
    copyField("mWindowManager", stubActivity.windowManager)
    copyField("mMainThread")
    copyField("mInstrumentation")
    copyField("mToken")
    copyField("mApplication", guestApplication)
    copyField("mIntent", guestIntent)
    copyField(
      "mActivityInfo",
      ActivityInfo().apply {
        packageName = guestContext.packageName
        name = guestActivityClassName
        applicationInfo = guestContext.applicationInfo
      },
    )
    copyField("mUiThread")
    copyField("mHandler")
    copyField("mParent", stubActivity)
    copyField("mEmbeddedID")

    // Route Window.Callback events (keys, menu, focus) to Guest Activity
    runCatching {
      stubActivity.window?.callback = guestActivity
    }

    return guestActivity to ActivityAttachTelemetry(
      attachedFields = attached,
      blockedOrMissingFields = blocked,
      usedPublicInstrumentationCallbacks = true,
    )
  }

  fun callOnCreate(guestActivity: Activity, savedInstanceState: Bundle?) {
    instrumentation.callActivityOnCreate(guestActivity, savedInstanceState)
  }

  fun callOnStart(guestActivity: Activity) {
    instrumentation.callActivityOnStart(guestActivity)
  }

  fun callOnResume(guestActivity: Activity) {
    instrumentation.callActivityOnResume(guestActivity)
  }

  fun callOnPause(guestActivity: Activity) {
    instrumentation.callActivityOnPause(guestActivity)
  }

  fun callOnStop(guestActivity: Activity) {
    instrumentation.callActivityOnStop(guestActivity)
  }

  fun callOnDestroy(guestActivity: Activity) {
    instrumentation.callActivityOnDestroy(guestActivity)
  }

  fun callOnSaveInstanceState(guestActivity: Activity, outState: Bundle) {
    instrumentation.callActivityOnSaveInstanceState(guestActivity, outState)
  }

  fun dispatchActivityResult(
    guestActivity: Activity,
    requestCode: Int,
    resultCode: Int,
    data: Intent?,
  ) {
    runCatching {
      val method = Activity::class.java.getDeclaredMethod(
        "onActivityResult",
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Intent::class.java,
      )
      method.isAccessible = true
      method.invoke(guestActivity, requestCode, resultCode, data)
    }
  }

  fun dispatchRequestPermissionsResult(
    guestActivity: Activity,
    requestCode: Int,
    permissions: Array<out String>,
    grantResults: IntArray,
  ) {
    guestActivity.onRequestPermissionsResult(requestCode, permissions, grantResults)
  }

  fun syncResultFromGuest(stubActivity: Activity, guestActivity: Activity): Boolean {
    return runCatching {
      val codeField = findField(Activity::class.java, "mResultCode")
      val dataField = findField(Activity::class.java, "mResultData")
      codeField.isAccessible = true
      dataField.isAccessible = true
      val code = codeField.getInt(guestActivity)
      val data = dataField.get(guestActivity) as? Intent
      stubActivity.setResult(code, data)
      true
    }.getOrDefault(false)
  }

  private fun findField(clazz: Class<*>, name: String): Field {
    var current: Class<*>? = clazz
    while (current != null) {
      runCatching {
        return current.getDeclaredField(name)
      }
      current = current.superclass
    }
    throw NoSuchFieldException(name)
  }
}
