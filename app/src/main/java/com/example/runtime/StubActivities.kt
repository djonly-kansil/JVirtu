package com.example.runtime

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.content.res.Resources
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import kotlinx.coroutines.runBlocking
import java.io.File

abstract class BaseGuestStubActivity : Activity() {
  private val lifecycleAdapter = ActivityLifecycleAdapter()
  private var session: ActiveRuntimeSession? = null
  private var guestActivity: Activity? = null
  private var instanceId: String = ""
  private var guestComponentClass: String = ""
  private var backCallback: OnBackInvokedCallback? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val instId = intent.getStringExtra(VirtualIntentRouter.EXTRA_INSTANCE_ID)
    val componentCls = intent.getStringExtra(VirtualIntentRouter.EXTRA_GUEST_COMPONENT)
    if (instId.isNullOrBlank() || componentCls.isNullOrBlank()) {
      showErrorFallback("Missing virtual instance routing extras.", null)
      return
    }
    instanceId = instId
    guestComponentClass = componentCls

    val manager = VirtualRuntimeManager.getInstance(applicationContext)
    try {
      val resolvedSession = runBlocking { manager.getOrCreateSession(instId) }
      session = resolvedSession

      val forwardedIntent = intent.getParcelableExtra(
        VirtualIntentRouter.EXTRA_FORWARDED_GUEST_INTENT,
        Intent::class.java,
      ) ?: Intent().setClassName(resolvedSession.packageName, componentCls)

      val (guest, telemetry) = lifecycleAdapter.createAndBindGuestActivity(
        stubActivity = this,
        guestClassLoader = resolvedSession.guestClassLoader,
        guestActivityClassName = componentCls,
        guestIntent = forwardedIntent,
        guestContext = resolvedSession.guestContext,
        guestApplication = resolvedSession.guestApplication,
      )
      guestActivity = guest
      manager.updateAttachTelemetry(instId, telemetry)
      manager.recordLog(
        virtualPackageId = resolvedSession.virtualPackageId,
        instanceId = instId,
        sessionId = resolvedSession.sessionId,
        componentClass = componentCls,
        lifecycleEvent = "Activity.onCreate",
        level = "INFO",
        message = "Attached=${telemetry.attachedFields.size}, Blocked=${telemetry.blockedOrMissingFields}",
      )

      lifecycleAdapter.callOnCreate(guest, savedInstanceState)
      registerAndroid13BackCallback(guest)
    } catch (t: Throwable) {
      runBlocking { manager.reportInstanceCrash(instId, componentCls, t) }
      showErrorFallback("Guest Activity failed during onCreate", t)
    }
  }

  override fun onStart() {
    super.onStart()
    val guest = guestActivity ?: return
    runCatching {
      lifecycleAdapter.callOnStart(guest)
    }.onFailure { t -> handleLifecycleCrash("onStart", t) }
  }

  override fun onResume() {
    super.onResume()
    val guest = guestActivity ?: return
    runCatching {
      lifecycleAdapter.callOnResume(guest)
      session?.lastActiveAtMillis = System.currentTimeMillis()
    }.onFailure { t -> handleLifecycleCrash("onResume", t) }
  }

  override fun onPause() {
    guestActivity?.let { guest ->
      runCatching { lifecycleAdapter.callOnPause(guest) }
    }
    super.onPause()
  }

  override fun onStop() {
    guestActivity?.let { guest ->
      runCatching { lifecycleAdapter.callOnStop(guest) }
    }
    super.onStop()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    guestActivity?.let { guest ->
      runCatching { lifecycleAdapter.callOnSaveInstanceState(guest, outState) }
    }
  }

  override fun onDestroy() {
    backCallback?.let { cb ->
      runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
    }
    guestActivity?.let { guest ->
      runCatching {
        lifecycleAdapter.callOnDestroy(guest)
        session?.let { s ->
          VirtualRuntimeManager.getInstance(applicationContext).recordLog(
            s.virtualPackageId,
            s.instanceId,
            s.sessionId,
            guestComponentClass,
            "Activity.onDestroy",
            "INFO",
            "Guest Activity destroyed cleanly",
          )
        }
      }
    }
    super.onDestroy()
  }

  override fun startActivityFromChild(
    child: Activity,
    intent: Intent,
    requestCode: Int,
    options: Bundle?,
  ) {
    val activeSession = session
    if (activeSession == null) {
      super.startActivityFromChild(child, intent, requestCode, options)
      return
    }
    val router = VirtualIntentRouter()
    val pkgEntity = runBlocking {
      com.example.data.db.JVirtuDatabase.getInstance(applicationContext)
        .virtualPackageDao()
        .getById(activeSession.virtualPackageId)
    }
    if (pkgEntity == null) {
      super.startActivityForResult(intent, requestCode, options)
      return
    }
    val resolved = router.resolveActivityIntent(
      hostContext = this,
      instanceId = activeSession.instanceId,
      slot = activeSession.slot,
      guestPackage = pkgEntity,
      guestIntent = intent,
    )
    when (resolved) {
      is ResolvedVirtualIntent.GuestActivity -> {
        VirtualRuntimeManager.getInstance(applicationContext).recordLog(
          activeSession.virtualPackageId,
          activeSession.instanceId,
          activeSession.sessionId,
          resolved.targetComponentClass,
          "Activity.startActivityFromChild",
          "INFO",
          "Routed to ${activeSession.slot.slotId} (req=$requestCode)",
        )
        super.startActivityForResult(resolved.stubIntent, requestCode, options)
      }
      is ResolvedVirtualIntent.ExternalIntent -> {
        super.startActivityForResult(resolved.intent, requestCode, options)
      }
    }
  }

  override fun finishFromChild(child: Activity) {
    lifecycleAdapter.syncResultFromGuest(this, child)
    finish()
  }

  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    val guest = guestActivity ?: return
    lifecycleAdapter.dispatchActivityResult(guest, requestCode, resultCode, data)
  }

  override fun onRequestPermissionsResult(
    requestCode: Int,
    permissions: Array<out String>,
    grantResults: IntArray,
  ) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    val guest = guestActivity ?: return
    lifecycleAdapter.dispatchRequestPermissionsResult(guest, requestCode, permissions, grantResults)
  }

  override fun getResources(): Resources =
    session?.guestResources?.resources ?: super.getResources()

  override fun getAssets(): AssetManager =
    session?.guestResources?.resources?.assets ?: super.getAssets()

  override fun getClassLoader(): ClassLoader =
    session?.guestClassLoader ?: super.getClassLoader()

  override fun getFilesDir(): File =
    session?.guestContext?.filesDir ?: super.getFilesDir()

  override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
    if (name != null && session != null) {
      session!!.guestContext.getSharedPreferences(name, mode)
    } else {
      super.getSharedPreferences(name, mode)
    }

  private fun registerAndroid13BackCallback(guest: Activity) {
    val cb = OnBackInvokedCallback {
      runCatching {
        @Suppress("DEPRECATION")
        guest.onBackPressed()
      }.onFailure { finish() }
    }
    backCallback = cb
    onBackInvokedDispatcher.registerOnBackInvokedCallback(
      OnBackInvokedDispatcher.PRIORITY_DEFAULT,
      cb,
    )
  }

  private fun handleLifecycleCrash(stage: String, throwable: Throwable) {
    if (instanceId.isNotBlank()) {
      runBlocking {
        VirtualRuntimeManager.getInstance(applicationContext)
          .reportInstanceCrash(instanceId, guestComponentClass, throwable)
      }
    }
    showErrorFallback("Guest crashed during $stage", throwable)
  }

  private fun showErrorFallback(title: String, error: Throwable?) {
    val root = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setBackgroundColor(Color.parseColor("#0B0F17"))
      setPadding(48, 80, 48, 48)
    }
    root.addView(
      TextView(this).apply {
        text = "JVirtu Runtime Boundary: $title"
        setTextColor(Color.parseColor("#F87171"))
        textSize = 18f
      },
    )
    root.addView(
      TextView(this).apply {
        text = buildString {
          appendLine("Instance: $instanceId")
          appendLine("Component: $guestComponentClass")
          appendLine("Process: ${android.app.Application.getProcessName()}")
          if (error != null) {
            appendLine()
            appendLine("${error.javaClass.name}: ${error.message}")
            appendLine(error.stackTraceToString().take(1200))
          }
        }
        setTextColor(Color.parseColor("#CBD5E1"))
        textSize = 12f
        setPadding(0, 24, 0, 32)
      },
    )
    root.addView(
      Button(this).apply {
        text = "Close Session & Return to JVirtu"
        gravity = Gravity.CENTER
        setOnClickListener { finish() }
      },
    )
    setContentView(root)
  }
}

class StubActivityHost0 : BaseGuestStubActivity()
class StubActivityGuest0 : BaseGuestStubActivity()
class StubActivityGuest1 : BaseGuestStubActivity()
