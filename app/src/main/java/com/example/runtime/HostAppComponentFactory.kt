package com.example.runtime

import android.app.Activity
import android.app.AppComponentFactory
import android.content.Intent
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore

/**
 * Public SDK AppComponentFactory (API 28+) intercepting Host Stub Activity pool instantiation
 * and returning the real Guest Activity class loaded from the Guest APK ClassLoader.
 */
class HostAppComponentFactory : AppComponentFactory() {

  override fun instantiateActivity(cl: ClassLoader, className: String, intent: Intent?): Activity {
    if (className in StubSlotSelector.ALL_STUB_CLASS_NAMES && VirtualRuntimeManager.isInitialized()) {
      val token = intent?.getStringExtra(VirtualRuntimeManager.EXTRA_LAUNCH_TOKEN)
      val launchRecord = VirtualRuntimeManager.findPendingLaunch(token)
      if (launchRecord != null) {
        runCatching {
          val session = launchRecord.session
          val guestFactory = session.guestComponentFactory
          val instance =
            if (guestFactory != null) {
              guestFactory.instantiateActivity(
                session.guestClassLoader,
                launchRecord.targetActivityClassName,
                launchRecord.guestIntent ?: intent,
              )
            } else {
              val guestClass = session.guestClassLoader.loadClass(launchRecord.targetActivityClassName)
              guestClass.getDeclaredConstructor().newInstance() as Activity
            }
          VirtualRuntimeManager.bindActivityInstance(instance, launchRecord)
          VirtualActivityAdapter.preAttachResources(instance, launchRecord)
          RuntimeLogStore.log(
            level = LogLevel.INFO,
            packageId = session.packageRecord.virtualPackageId,
            instanceId = session.instanceId,
            sessionId = session.sessionId,
            component = launchRecord.targetActivityClassName,
            event = "APP_COMPONENT_FACTORY_INSTANTIATED",
            detail = "stub=${className.substringAfterLast('.')} token=$token",
          )
          return instance
        }.onFailure { err ->
          val crash =
            CrashBoundary.buildCrashRecord(
              sessionId = launchRecord.session.sessionId,
              component = launchRecord.targetActivityClassName,
              throwable = err,
            )
          CrashBoundary.saveCrashRecord(
            VirtualRuntimeManager.storageManager,
            launchRecord.session.instanceId,
            crash,
          )
          launchRecord.session.lastCrash = crash
          launchRecord.session.state = RuntimeSessionState.CRASHED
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
