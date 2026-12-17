package com.example.runtime

import android.app.Activity
import android.app.AppComponentFactory
import android.content.Intent
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore

/**
 * Public SDK AppComponentFactory (API 28+) intercepting StubActivityStandard creation and
 * returning the real Guest Activity class loaded from the Guest APK ClassLoader.
 */
class HostAppComponentFactory : AppComponentFactory() {

  override fun instantiateActivity(cl: ClassLoader, className: String, intent: Intent?): Activity {
    if (className == StubActivityStandard::class.java.name && VirtualRuntimeManager.isInitialized()) {
      val token = intent?.getStringExtra(VirtualRuntimeManager.EXTRA_LAUNCH_TOKEN)
      val launchRecord = VirtualRuntimeManager.findPendingLaunch(token)
      if (launchRecord != null) {
        runCatching {
          val guestClass =
            launchRecord.session.guestClassLoader.loadClass(launchRecord.targetActivityClassName)
          val instance = guestClass.getDeclaredConstructor().newInstance()
          require(instance is Activity) {
            "${launchRecord.targetActivityClassName} does not extend android.app.Activity"
          }
          VirtualRuntimeManager.bindActivityInstance(instance, launchRecord)
          RuntimeLogStore.log(
            level = LogLevel.INFO,
            packageId = launchRecord.session.packageRecord.virtualPackageId,
            instanceId = launchRecord.session.instanceId,
            sessionId = launchRecord.session.sessionId,
            component = launchRecord.targetActivityClassName,
            event = "APP_COMPONENT_FACTORY_INSTANTIATED",
            detail = "stub=$className token=$token",
          )
          return instance
        }.onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.ERROR,
            packageId = launchRecord.session.packageRecord.virtualPackageId,
            instanceId = launchRecord.session.instanceId,
            sessionId = launchRecord.session.sessionId,
            component = launchRecord.targetActivityClassName,
            event = "INSTANTIATE_ACTIVITY_FAILED",
            detail = err.message ?: err.javaClass.simpleName,
            throwable = err,
          )
        }
      }
    }
    return super.instantiateActivity(cl, className, intent)
  }
}
