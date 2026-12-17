package com.example.runtime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.core.model.CompatibilityStatus
import com.example.data.db.LogicalPermissionPolicyEntity
import com.example.data.db.PermissionPolicyDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking

enum class HostPermissionStatus(val label: String) {
  GRANTED_BY_HOST("Granted by Host"),
  DENIED_BY_HOST("Denied by Host"),
  NOT_APPLICABLE("Not Applicable"),
  REQUIRES_SYSTEM_PRIVILEGE("Requires System Privilege"),
}

data class PermissionBrokerEntry(
  val permissionName: String,
  val displayTitle: String,
  val purpose: String,
  val hostStatus: HostPermissionStatus,
  val instancePolicyAllowed: Boolean,
  val requiresUserConsent: Boolean,
  val effectiveStatus: CompatibilityStatus,
  val limitationNote: String,
)

class PermissionBroker(
  private val hostContext: Context,
  private val policyDao: PermissionPolicyDao,
) {

  fun observePolicies(instanceId: String): Flow<List<LogicalPermissionPolicyEntity>> =
    policyDao.observeForInstance(instanceId)

  suspend fun setInstancePolicy(instanceId: String, permissionName: String, allowed: Boolean) {
    policyDao.upsert(
      LogicalPermissionPolicyEntity(
        instanceId = instanceId,
        permissionName = permissionName,
        allowedByInstancePolicy = allowed,
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
  }

  fun isPermissionEffectivelyGranted(instanceId: String, permissionName: String): Boolean {
    if (permissionName in SYSTEM_PRIVILEGED_PERMISSIONS) return false
    val hostGranted = ContextCompat.checkSelfPermission(hostContext, permissionName) ==
      PackageManager.PERMISSION_GRANTED
    if (!hostGranted) return false
    val policies = runBlocking { policyDao.getForInstance(instanceId) }
    val override = policies.firstOrNull { it.permissionName == permissionName }
    return override?.allowedByInstancePolicy ?: true
  }

  fun buildReport(
    instanceId: String?,
    guestRequestedPermissions: List<String>,
  ): List<PermissionBrokerEntry> {
    val policies = if (instanceId != null) {
      runBlocking { policyDao.getForInstance(instanceId) }.associateBy { it.permissionName }
    } else {
      emptyMap()
    }

    val allToDisplay = (HOST_CORE_PERMISSIONS.map { it.first } + guestRequestedPermissions + SYSTEM_PRIVILEGED_PERMISSIONS)
      .distinct()

    return allToDisplay.map { perm ->
      val isSystemPriv = perm in SYSTEM_PRIVILEGED_PERMISSIONS
      val isHostDeclared = perm in HOST_DECLARED_PERMISSIONS
      val hostStatus = when {
        isSystemPriv -> HostPermissionStatus.REQUIRES_SYSTEM_PRIVILEGE
        !isHostDeclared -> HostPermissionStatus.DENIED_BY_HOST
        ContextCompat.checkSelfPermission(hostContext, perm) == PackageManager.PERMISSION_GRANTED ->
          HostPermissionStatus.GRANTED_BY_HOST
        else -> HostPermissionStatus.DENIED_BY_HOST
      }
      val policyAllowed = policies[perm]?.allowedByInstancePolicy ?: true
      val effective = when {
        isSystemPriv -> CompatibilityStatus.UNSUPPORTED
        !isHostDeclared -> CompatibilityStatus.UNSUPPORTED
        hostStatus == HostPermissionStatus.GRANTED_BY_HOST && policyAllowed ->
          CompatibilityStatus.HOST_MEDIATED
        else -> CompatibilityStatus.PARTIAL
      }
      val meta = HOST_CORE_PERMISSIONS.firstOrNull { it.first == perm }
      val note = when {
        isSystemPriv ->
          "Signature/system-UID permission unavailable to regular apps on Android 13."
        !isHostDeclared ->
          "Not declared in JVirtu Host manifest (least-privilege rule). Logical toggle cannot grant OS access."
        !policyAllowed ->
          "Guest policy blocked inside JVirtu facade; Host UID remains authorized until revoked in Android Settings."
        else ->
          "Authorized under Host UID (com.jvirtu.virtual). Clones do not receive independent OS permissions."
      }
      PermissionBrokerEntry(
        permissionName = perm,
        displayTitle = meta?.second ?: perm.substringAfterLast('.'),
        purpose = meta?.third ?: "Requested by Guest APK or system capability check.",
        hostStatus = hostStatus,
        instancePolicyAllowed = policyAllowed,
        requiresUserConsent = perm == Manifest.permission.POST_NOTIFICATIONS,
        effectiveStatus = effective,
        limitationNote = note,
      )
    }
  }

  companion object {
    val HOST_DECLARED_PERMISSIONS = setOf(
      Manifest.permission.INTERNET,
      Manifest.permission.ACCESS_NETWORK_STATE,
      Manifest.permission.POST_NOTIFICATIONS,
      Manifest.permission.FOREGROUND_SERVICE,
    )

    val SYSTEM_PRIVILEGED_PERMISSIONS = setOf(
      "android.permission.INSTALL_PACKAGES",
      "android.permission.INJECT_EVENTS",
      "android.permission.INTERACT_ACROSS_USERS",
      "android.permission.FORCE_STOP_PACKAGES",
      "android.permission.WRITE_SECURE_SETTINGS",
      "android.permission.READ_PRIVILEGED_PHONE_STATE",
    )

    private val HOST_CORE_PERMISSIONS = listOf(
      Triple(
        Manifest.permission.INTERNET,
        "Internet Access",
        "Network access for Host & Guest code under Host UID.",
      ),
      Triple(
        Manifest.permission.ACCESS_NETWORK_STATE,
        "Network State",
        "Connectivity diagnostics for Host & Guest probes.",
      ),
      Triple(
        Manifest.permission.POST_NOTIFICATIONS,
        "Post Notifications (Android 13)",
        "Host-mediated notifications per Guest instance & foreground service.",
      ),
      Triple(
        Manifest.permission.FOREGROUND_SERVICE,
        "Foreground Service",
        "HostProxyService mediation for active Guest services.",
      ),
    )
  }
}
