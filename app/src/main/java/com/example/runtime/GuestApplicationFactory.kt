package com.example.runtime

import android.app.AppComponentFactory
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.os.Build
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore

data class CreatedGuestApplication(
  val application: Application,
  val guestComponentFactory: AppComponentFactory?,
  val probeResult: AdapterProbeResult,
)

object GuestApplicationFactory {

  fun createAndInitialize(
    guestClassLoader: ClassLoader,
    guestAppContext: Context,
    applicationClassName: String?,
    appComponentFactoryClassName: String?,
    packageId: String,
    instanceId: String,
    sessionId: String,
  ): CreatedGuestApplication {
    val guestFactory =
      if (!appComponentFactoryClassName.isNullOrBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching {
          val factoryClass = guestClassLoader.loadClass(appComponentFactoryClassName)
          factoryClass.getDeclaredConstructor().newInstance() as? AppComponentFactory
        }.onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.WARN,
            packageId = packageId,
            instanceId = instanceId,
            sessionId = sessionId,
            component = appComponentFactoryClassName,
            event = "GUEST_APP_COMPONENT_FACTORY_LOAD_FAILED",
            detail = err.message ?: err.javaClass.simpleName,
          )
        }.getOrNull()
      } else {
        null
      }

    val resolvedAppClass = applicationClassName ?: Application::class.java.name
    val appClass =
      if (resolvedAppClass == Application::class.java.name) {
        Application::class.java
      } else {
        guestClassLoader.loadClass(resolvedAppClass)
      }

    val instrumentation = Instrumentation()
    val guestApp =
      if (guestFactory != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val instantiated = guestFactory.instantiateApplication(guestClassLoader, resolvedAppClass)
        val attachMethod = Application::class.java.getDeclaredMethod("attach", Context::class.java)
        attachMethod.isAccessible = true
        attachMethod.invoke(instantiated, guestAppContext)
        instantiated
      } else {
        Instrumentation.newApplication(appClass, guestAppContext)
      }

    instrumentation.callApplicationOnCreate(guestApp)

    val probe =
      AdapterProbeResult(
        component = "GuestApplication",
        status = CompatibilityStatus.WORKING,
        detail =
          "class=$resolvedAppClass, factory=${guestFactory?.javaClass?.simpleName ?: "default"}",
      )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = packageId,
      instanceId = instanceId,
      sessionId = sessionId,
      component = resolvedAppClass,
      event = "GUEST_APPLICATION_ON_CREATE",
      detail = probe.detail,
    )

    return CreatedGuestApplication(
      application = guestApp,
      guestComponentFactory = guestFactory,
      probeResult = probe,
    )
  }
}
