package com.example.runtime

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.VirtualPackageEntity
import org.json.JSONArray

sealed class ResolvedVirtualIntent {
  data class GuestActivity(
    val instanceId: String,
    val targetComponentClass: String,
    val stubIntent: Intent,
  ) : ResolvedVirtualIntent()

  data class ExternalIntent(val intent: Intent) : ResolvedVirtualIntent()
}

class VirtualIntentRouter {

  fun stubClassForSlot(slot: RuntimeProcessSlot): Class<*> = when (slot) {
    RuntimeProcessSlot.HOST_MAIN -> StubActivityHost0::class.java
    RuntimeProcessSlot.GUEST_0 -> StubActivityGuest0::class.java
    RuntimeProcessSlot.GUEST_1 -> StubActivityGuest1::class.java
  }

  fun resolveActivityIntent(
    hostContext: Context,
    instanceId: String,
    slot: RuntimeProcessSlot,
    guestPackage: VirtualPackageEntity,
    guestIntent: Intent,
  ): ResolvedVirtualIntent {
    val declaredActivities = parseJsonStringList(guestPackage.activitiesJson)
    val explicitPkg = guestIntent.component?.packageName ?: guestIntent.`package`
    val explicitClass = guestIntent.component?.className

    val targetClass = when {
      explicitClass != null && (explicitPkg == null || explicitPkg == guestPackage.packageName) &&
        (declaredActivities.isEmpty() || explicitClass in declaredActivities) -> explicitClass
      guestIntent.action == Intent.ACTION_MAIN &&
        (explicitPkg == null || explicitPkg == guestPackage.packageName) ->
        guestPackage.launchableActivity ?: declaredActivities.firstOrNull()
      else -> null
    }

    if (targetClass != null) {
      val stubIntent = Intent(hostContext, stubClassForSlot(slot)).apply {
        putExtra(EXTRA_INSTANCE_ID, instanceId)
        putExtra(EXTRA_VIRTUAL_PKG_ID, guestPackage.virtualPackageId)
        putExtra(EXTRA_GUEST_PACKAGE, guestPackage.packageName)
        putExtra(EXTRA_GUEST_COMPONENT, targetClass)
        putExtra(EXTRA_PROCESS_SLOT, slot.slotId)
        putExtra(EXTRA_FORWARDED_GUEST_INTENT, Intent(guestIntent))
        val callerFlags = guestIntent.flags and
          (Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        addFlags(callerFlags)
      }
      return ResolvedVirtualIntent.GuestActivity(
        instanceId = instanceId,
        targetComponentClass = targetClass,
        stubIntent = stubIntent,
      )
    }

    return ResolvedVirtualIntent.ExternalIntent(guestIntent)
  }

  fun createInstancePendingActivityIntent(
    hostContext: Context,
    instanceId: String,
    slot: RuntimeProcessSlot,
    guestPackage: VirtualPackageEntity,
    guestIntent: Intent,
    rawRequestCode: Int,
    flags: Int,
  ): PendingIntent {
    val resolved = resolveActivityIntent(hostContext, instanceId, slot, guestPackage, guestIntent)
    val finalIntent = when (resolved) {
      is ResolvedVirtualIntent.GuestActivity -> resolved.stubIntent
      is ResolvedVirtualIntent.ExternalIntent -> resolved.intent
    }
    val namespacedRequestCode = (instanceId.hashCode() * 31) xor rawRequestCode
    val safeFlags = enforceAndroid13Mutability(flags)
    return PendingIntent.getActivity(hostContext, namespacedRequestCode, finalIntent, safeFlags)
  }

  fun enforceAndroid13Mutability(flags: Int): Int {
    val hasMut = (flags and PendingIntent.FLAG_MUTABLE) != 0
    val hasImm = (flags and PendingIntent.FLAG_IMMUTABLE) != 0
    return if (!hasMut && !hasImm) {
      flags or PendingIntent.FLAG_IMMUTABLE
    } else {
      flags
    }
  }

  private fun parseJsonStringList(json: String): List<String> = runCatching {
    val arr = JSONArray(json)
    List(arr.length()) { idx -> arr.getString(idx) }
  }.getOrDefault(emptyList())

  companion object {
    const val EXTRA_INSTANCE_ID = "jvirtu_instance_id"
    const val EXTRA_VIRTUAL_PKG_ID = "jvirtu_virtual_pkg_id"
    const val EXTRA_GUEST_PACKAGE = "jvirtu_guest_package"
    const val EXTRA_GUEST_COMPONENT = "jvirtu_guest_component"
    const val EXTRA_PROCESS_SLOT = "jvirtu_process_slot"
    const val EXTRA_FORWARDED_GUEST_INTENT = "jvirtu_forwarded_guest_intent"
  }
}
