package com.example.compat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.storage.VirtualStorageManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

enum class EffectivePermissionState(val label: String) {
  GRANTED_BY_HOST("Granted by Host"),
  DENIED_BY_HOST("Denied by Host"),
  GUEST_POLICY_BLOCKED("Guest policy blocked"),
  UNSUPPORTED("Unsupported"),
  REQUIRES_SYSTEM_PRIVILEGE("Requires system privilege"),
  NOT_APPLICABLE("Not declared on Host"),
}

data class PermissionAuditRow(
  val permission: String,
  val purpose: String,
  val requiresUserApproval: Boolean,
  val hostDeclared: Boolean,
  val hostGranted: Boolean,
  val instancePolicyAllowed: Boolean,
  val effectiveState: EffectivePermissionState,
  val canPassToGuest: Boolean,
  val technicalNote: String,
)

class PermissionBroker(private val storageManager: VirtualStorageManager) {

  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val policyMapAdapter =
    moshi.adapter<Map<String, Boolean>>(
      Types.newParameterizedType(Map::class.java, String::class.java, Boolean::class.javaObjectType)
    ).indent("  ")

  val privilegedOrUnsupportedPermissions: Map<String, String> =
    linkedMapOf(
      "android.permission.INSTALL_PACKAGES" to "System/privileged only; requires PackageInstaller session confirmation or platform signature.",
      "android.permission.INJECT_EVENTS" to "System signature permission; standard apps cannot inject input across windows.",
      "android.permission.INTERACT_ACROSS_USERS" to "System/signature permission for OS multi-user profiles.",
      "android.permission.FORCE_STOP_PACKAGES" to "System/privileged only; Host can only stop in-process Guest sessions.",
      "android.permission.WRITE_SECURE_SETTINGS" to "System/ADB shell grant only; blocked for normal sideloaded APKs.",
      "android.permission.READ_PRIVILEGED_PHONE_STATE" to "Privileged/carrier/system only since Android 10.",
      "android.permission.MANAGE_EXTERNAL_STORAGE" to "Avoided by design; cannot bypass other apps' /Android/data restrictions on Android 13.",
    )

  fun readInstancePolicy(instanceId: String): Map<String, Boolean> {
    val file = policyFile(instanceId)
    if (!file.exists()) return emptyMap()
    return runCatching {
      policyMapAdapter.fromJson(file.readText(Charsets.UTF_8)) ?: emptyMap()
    }.getOrDefault(emptyMap())
  }

  fun setInstancePermissionPolicy(instanceId: String, permission: String, allowed: Boolean) {
    val current = readInstancePolicy(instanceId).toMutableMap()
    current[permission] = allowed
    storageManager.writeAtomicText(policyFile(instanceId), policyMapAdapter.toJson(current))
  }

  fun isPolicyAllowed(instanceId: String, permission: String): Boolean =
    readInstancePolicy(instanceId)[permission] ?: true

  fun evaluateEffectiveStatus(
    context: Context,
    instanceId: String,
    permission: String,
  ): EffectivePermissionState {
    if (permission in privilegedOrUnsupportedPermissions.keys) {
      return EffectivePermissionState.REQUIRES_SYSTEM_PRIVILEGE
    }
    val declaredSet = getHostDeclaredPermissions(context)
    if (permission !in declaredSet) {
      return EffectivePermissionState.NOT_APPLICABLE
    }
    val hostGranted =
      ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    if (!hostGranted) {
      return EffectivePermissionState.DENIED_BY_HOST
    }
    val policyAllowed = isPolicyAllowed(instanceId, permission)
    return if (policyAllowed) {
      EffectivePermissionState.GRANTED_BY_HOST
    } else {
      EffectivePermissionState.GUEST_POLICY_BLOCKED
    }
  }

  fun auditPermissions(
    context: Context,
    instanceId: String?,
    guestDeclaredPermissions: List<String>,
  ): List<PermissionAuditRow> {
    val hostDeclared = getHostDeclaredPermissions(context)
    val policyMap = if (instanceId != null) readInstancePolicy(instanceId) else emptyMap()
    val tracked =
      (listOf(
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.ACCESS_NETWORK_STATE,
        Manifest.permission.INTERNET,
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.ACCESS_FINE_LOCATION,
      ) + guestDeclaredPermissions + privilegedOrUnsupportedPermissions.keys)
        .distinct()

    return tracked.map { perm ->
      val isSystemOnly = perm in privilegedOrUnsupportedPermissions.keys
      val isDeclaredOnHost = perm in hostDeclared
      val hostGranted =
        !isSystemOnly &&
          isDeclaredOnHost &&
          ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
      val policyAllowed = policyMap[perm] ?: true
      val requiresApproval = requiresRuntimeApproval(context, perm)

      val effective =
        when {
          isSystemOnly -> EffectivePermissionState.REQUIRES_SYSTEM_PRIVILEGE
          !isDeclaredOnHost -> EffectivePermissionState.NOT_APPLICABLE
          !hostGranted -> EffectivePermissionState.DENIED_BY_HOST
          !policyAllowed -> EffectivePermissionState.GUEST_POLICY_BLOCKED
          else -> EffectivePermissionState.GRANTED_BY_HOST
        }

      PermissionAuditRow(
        permission = perm,
        purpose = describePermission(perm),
        requiresUserApproval = requiresApproval,
        hostDeclared = isDeclaredOnHost,
        hostGranted = hostGranted,
        instancePolicyAllowed = policyAllowed,
        effectiveState = effective,
        canPassToGuest = hostGranted && policyAllowed,
        technicalNote =
          privilegedOrUnsupportedPermissions[perm]
            ?: if (!isDeclaredOnHost) {
              "Not requested in Host manifest (least-privilege rule). Guest calls requiring this OS grant will be denied by Android."
            } else if (!policyAllowed) {
              "Blocked logically by JVirtu per-instance policy before Host mediation; OS UID remains Host."
            } else {
              "Mediated through Host UID. Policies isolate Guest facade checks, not OS UID permissions."
            },
      )
    }
  }

  private fun policyFile(instanceId: String): File =
    storageManager.resolveChildSafe(storageManager.instancePaths(instanceId).configDir, "permissions.json")

  private fun getHostDeclaredPermissions(context: Context): Set<String> {
    val pkgInfo =
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
          )
        } else {
          @Suppress("DEPRECATION")
          context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
      }.getOrNull()
    return pkgInfo?.requestedPermissions?.toSet() ?: emptySet()
  }

  private fun requiresRuntimeApproval(context: Context, permission: String): Boolean {
    return runCatching {
      val info = context.packageManager.getPermissionInfo(permission, 0)
      @Suppress("DEPRECATION")
      val base = info.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
      base == PermissionInfo.PROTECTION_DANGEROUS
    }.getOrDefault(
      permission == Manifest.permission.POST_NOTIFICATIONS ||
        permission == Manifest.permission.CAMERA ||
        permission == Manifest.permission.RECORD_AUDIO ||
        permission == Manifest.permission.ACCESS_FINE_LOCATION
    )
  }

  private fun describePermission(perm: String): String =
    when (perm) {
      Manifest.permission.POST_NOTIFICATIONS -> "Host-mediated Guest notification alerts (Android 13+ runtime)"
      Manifest.permission.ACCESS_NETWORK_STATE -> "Read network connectivity state for diagnostics & probe"
      Manifest.permission.INTERNET -> "Network socket access under Host UID"
      Manifest.permission.CAMERA -> "Camera hardware passthrough (not declared by default)"
      Manifest.permission.RECORD_AUDIO -> "Microphone hardware passthrough (not declared by default)"
      Manifest.permission.ACCESS_FINE_LOCATION -> "Location/GPS hardware passthrough (not declared by default)"
      "android.permission.INSTALL_PACKAGES" -> "Silent OS package installation"
      "android.permission.INJECT_EVENTS" -> "Cross-app touch/key event injection"
      "android.permission.INTERACT_ACROSS_USERS" -> "Android OS multi-user profile switching"
      "android.permission.FORCE_STOP_PACKAGES" -> "Force stop external installed apps"
      "android.permission.WRITE_SECURE_SETTINGS" -> "Modify protected system settings"
      "android.permission.READ_PRIVILEGED_PHONE_STATE" -> "Read hardware IMEI/serial identifiers"
      "android.permission.MANAGE_EXTERNAL_STORAGE" -> "All-files storage access"
      else -> "Guest-declared permission"
    }
}
