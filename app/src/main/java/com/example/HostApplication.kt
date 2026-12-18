package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.registry.VirtualRegistryRepository
import com.example.runtime.VirtualActivityAdapter
import com.example.runtime.VirtualRuntimeManager
import com.example.storage.VirtualStorageManager

class HostApplication : Application() {

  lateinit var storageManager: VirtualStorageManager
    private set

  lateinit var registryRepository: VirtualRegistryRepository
    private set

  override fun onCreate() {
    super.onCreate()
    RuntimeLogStore.init(this)
    storageManager = VirtualStorageManager(this)
    registryRepository = VirtualRegistryRepository(storageManager)
    VirtualRuntimeManager.initialize(this, storageManager, registryRepository)

    registerActivityLifecycleCallbacks(
      object : ActivityLifecycleCallbacks {
        override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
          val bound = VirtualRuntimeManager.lookupBoundActivity(activity) ?: return
          VirtualActivityAdapter.attachVirtualEnvironment(activity, bound, storageManager)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
          VirtualRuntimeManager.markActivityCreated(activity)
          logGuestLifecycle(activity, "onCreate")
        }

        override fun onActivityStarted(activity: Activity) {
          logGuestLifecycle(activity, "onStart")
        }

        override fun onActivityResumed(activity: Activity) {
          logGuestLifecycle(activity, "onResume")
        }

        override fun onActivityPaused(activity: Activity) {
          logGuestLifecycle(activity, "onPause")
        }

        override fun onActivityStopped(activity: Activity) {
          logGuestLifecycle(activity, "onStop")
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
          logGuestLifecycle(activity, "onSaveInstanceState")
        }

        override fun onActivityDestroyed(activity: Activity) {
          logGuestLifecycle(activity, "onDestroy")
          VirtualRuntimeManager.onActivityDestroyed(activity)
        }
      }
    )

    RuntimeLogStore.log(
      level = LogLevel.INFO,
      component = "HostApplication",
      event = "HOST_INITIALIZED",
      detail = "pkg=$packageName",
    )
  }

  private fun logGuestLifecycle(activity: Activity, event: String) {
    val bound = VirtualRuntimeManager.lookupBoundActivity(activity) ?: return
    RuntimeLogStore.log(
      level = LogLevel.INFO,
      packageId = bound.session.packageRecord.virtualPackageId,
      instanceId = bound.session.instanceId,
      sessionId = bound.session.sessionId,
      component = activity.javaClass.name,
      event = "GUEST_ACTIVITY_$event",
    )
  }
}
