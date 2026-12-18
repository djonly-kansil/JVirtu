package com.example.runtime

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.IBinder
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore

/**
 * Isolated Instrumentation adapter intercepting Guest Activity.startActivity and startActivityForResult
 * calls and rewriting internal Guest targets into Host StubActivity launches without modifying Guest bytecode.
 */
class VirtualInstrumentation(
  private val baseInstrumentation: Instrumentation?,
  private val session: GuestRuntimeSession,
) : Instrumentation() {

  @Suppress("unused")
  fun execStartActivity(
    who: Context,
    contextThread: IBinder?,
    token: IBinder?,
    target: Activity?,
    intent: Intent,
    requestCode: Int,
    options: Bundle?,
  ): ActivityResult? {
    val rewritten = VirtualRuntimeManager.rewriteGuestIntentIfNeeded(session, intent, who, requestCode)
    val base = baseInstrumentation
    if (base != null) {
      val method =
        runCatching {
          Instrumentation::class.java.getDeclaredMethod(
            "execStartActivity",
            Context::class.java,
            IBinder::class.java,
            IBinder::class.java,
            Activity::class.java,
            Intent::class.java,
            Int::class.javaPrimitiveType,
            Bundle::class.java,
          )
        }.getOrNull()

      if (method != null) {
        return runCatching {
          method.isAccessible = true
          method.invoke(
            base,
            who,
            contextThread,
            token,
            target,
            rewritten,
            requestCode,
            options,
          ) as? ActivityResult
        }.onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.WARN,
            packageId = session.packageRecord.virtualPackageId,
            instanceId = session.instanceId,
            sessionId = session.sessionId,
            component = "VirtualInstrumentation",
            event = "EXEC_START_ACTIVITY_INVOKE_FAILED",
            detail = "Falling back to Context.startActivity: ${err.cause?.message ?: err.message}",
          )
          who.startActivity(rewritten, options)
        }.getOrNull()
      }
    }

    who.startActivity(rewritten, options)
    return null
  }
}
