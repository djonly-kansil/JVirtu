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

enum class PermissionCategory(val label: String) {
  ALL("All"),
  HARDWARE("Hardware"),
  LOCATION("Location"),
  MEDIA("Media"),
  SOCIAL("Contacts & Phone"),
  SYSTEM_NETWORK("Core & Network"),
}

enum class HostPermissionStatus(val label: String) {
  GRANTED_BY_HOST("Granted by Host"),
  NEEDS_OS_CONSENT("Needs OS Consent"),
  DENIED_BY_HOST("Not Declared in Host"),
  NOT_APPLICABLE("Not Applicable"),
  REQUIRES_SYSTEM_PRIVILEGE("Requires System Privilege"),
}

data class PermissionBrokerEntry(
  val permissionName: String,
  val displayTitle: String,
  val purpose: String,
  val category: PermissionCategory,
  val hostStatus: HostPermissionStatus,
  val instancePolicyAllowed: Boolean,
  val requiresUserConsent: Boolean,
  val effectiveStatus: CompatibilityStatus,
  val limitationNote: String,
)

private data class HostPermissionMeta(
  val name: String,
  val title: String,
  val purpose: String,
  val category: PermissionCategory,
  val isRuntimeDangerous: Boolean,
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

  fun pendingRuntimePermissions(): List<String> =
    RUNTIME_DANGEROUS_PERMISSIONS.filter { perm ->
      ContextCompat.checkSelfPermission(hostContext, perm) != PackageManager.PERMISSION_GRANTED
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

    val allToDisplay = (HOST_CORE_PERMISSIONS.map { it.name } + guestRequestedPermissions + SYSTEM_PRIVILEGED_PERMISSIONS)
      .distinct()

    return allToDisplay.map { perm ->
      val isSystemPriv = perm in SYSTEM_PRIVILEGED_PERMISSIONS
      val meta = HOST_CORE_PERMISSIONS.firstOrNull { it.name == perm }
      val isHostDeclared = perm in HOST_DECLARED_PERMISSIONS
      val isDangerous = meta?.isRuntimeDangerous == true || perm in RUNTIME_DANGEROUS_PERMISSIONS
      val osGranted = isHostDeclared &&
        ContextCompat.checkSelfPermission(hostContext, perm) == PackageManager.PERMISSION_GRANTED

      val hostStatus = when {
        isSystemPriv -> HostPermissionStatus.REQUIRES_SYSTEM_PRIVILEGE
        !isHostDeclared -> HostPermissionStatus.DENIED_BY_HOST
        osGranted -> HostPermissionStatus.GRANTED_BY_HOST
        isDangerous -> HostPermissionStatus.NEEDS_OS_CONSENT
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
      val inferredCategory = meta?.category ?: inferCategory(perm)
      val note = when {
        isSystemPriv ->
          "Signature/system-UID permission unavailable to regular apps on Android 13."
        !isHostDeclared ->
          "Not declared in JVirtu Host manifest (special/restricted or unrequested). Logical toggle cannot grant OS access."
        hostStatus == HostPermissionStatus.NEEDS_OS_CONSENT ->
          "Declared in JVirtu Host manifest. Tap 'Grant OS' or 'Grant All Runtime' to authorize on Android 13."
        !policyAllowed ->
          "Clone policy blocked inside JVirtu facade; Host UID stays authorized until revoked in Android Settings."
        else ->
          "Authorized under Host UID (com.jvirtu.virtual). Clones follow per-clone policy gate."
      }
      PermissionBrokerEntry(
        permissionName = perm,
        displayTitle = meta?.title ?: perm.substringAfterLast('.'),
        purpose = meta?.purpose ?: "Requested by cloned Guest APK or system capability check.",
        category = inferredCategory,
        hostStatus = hostStatus,
        instancePolicyAllowed = policyAllowed,
        requiresUserConsent = isHostDeclared && isDangerous && !osGranted,
        effectiveStatus = effective,
        limitationNote = note,
      )
    }
  }

  private fun inferCategory(perm: String): PermissionCategory = when {
    perm.contains("CAMERA") || perm.contains("AUDIO") || perm.contains("BLUETOOTH") || perm.contains("SENSOR") ->
      PermissionCategory.HARDWARE
    perm.contains("LOCATION") -> PermissionCategory.LOCATION
    perm.contains("MEDIA") || perm.contains("STORAGE") -> PermissionCategory.MEDIA
    perm.contains("CONTACT") || perm.contains("CALENDAR") || perm.contains("PHONE") || perm.contains("SMS") ->
      PermissionCategory.SOCIAL
    else -> PermissionCategory.SYSTEM_NETWORK
  }

  companion object {
    val RUNTIME_DANGEROUS_PERMISSIONS = listOf(
      Manifest.permission.POST_NOTIFICATIONS,
      Manifest.permission.CAMERA,
      Manifest.permission.RECORD_AUDIO,
      Manifest.permission.ACCESS_FINE_LOCATION,
      Manifest.permission.ACCESS_COARSE_LOCATION,
      Manifest.permission.READ_MEDIA_IMAGES,
      Manifest.permission.READ_MEDIA_VIDEO,
      Manifest.permission.READ_MEDIA_AUDIO,
      Manifest.permission.READ_CONTACTS,
      Manifest.permission.WRITE_CONTACTS,
      Manifest.permission.READ_CALENDAR,
      Manifest.permission.WRITE_CALENDAR,
      Manifest.permission.READ_PHONE_STATE,
      Manifest.permission.BLUETOOTH_CONNECT,
      Manifest.permission.BLUETOOTH_SCAN,
      Manifest.permission.BLUETOOTH_ADVERTISE,
      Manifest.permission.BODY_SENSORS,
      Manifest.permission.ACTIVITY_RECOGNITION,
    )

    val HOST_DECLARED_PERMISSIONS = setOf(
      Manifest.permission.QUERY_ALL_PACKAGES,
      Manifest.permission.INTERNET,
      Manifest.permission.ACCESS_NETWORK_STATE,
      Manifest.permission.CHANGE_NETWORK_STATE,
      Manifest.permission.ACCESS_WIFI_STATE,
      Manifest.permission.CHANGE_WIFI_STATE,
      Manifest.permission.WAKE_LOCK,
      Manifest.permission.VIBRATE,
      Manifest.permission.FOREGROUND_SERVICE,
      Manifest.permission.RECEIVE_BOOT_COMPLETED,
      Manifest.permission.USE_BIOMETRIC,
      Manifest.permission.NFC,
      Manifest.permission.MODIFY_AUDIO_SETTINGS,
    ) + RUNTIME_DANGEROUS_PERMISSIONS

    val SYSTEM_PRIVILEGED_PERMISSIONS = setOf(
      "android.permission.INSTALL_PACKAGES",
      "android.permission.INJECT_EVENTS",
      "android.permission.INTERACT_ACROSS_USERS",
      "android.permission.FORCE_STOP_PACKAGES",
      "android.permission.WRITE_SECURE_SETTINGS",
      "android.permission.READ_PRIVILEGED_PHONE_STATE",
    )

    private val HOST_CORE_PERMISSIONS = listOf(
      HostPermissionMeta(
        Manifest.permission.QUERY_ALL_PACKAGES,
        "Full App Discovery (Cloning)",
        "Scans installed user & system apps so you can clone them directly inside JVirtu.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.POST_NOTIFICATIONS,
        "Post Notifications (Android 13)",
        "Host-mediated notifications per virtual clone & foreground runtime alerts.",
        PermissionCategory.SYSTEM_NETWORK,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.CAMERA,
        "Camera",
        "Camera capture, QR scanning, and video calls inside cloned apps.",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.RECORD_AUDIO,
        "Microphone / Audio Recording",
        "Voice messages, audio recording, and calls for cloned apps.",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.MODIFY_AUDIO_SETTINGS,
        "Audio Routing & Volume",
        "Speakerphone/Bluetooth audio routing for cloned media & voice apps.",
        PermissionCategory.HARDWARE,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.BLUETOOTH_CONNECT,
        "Bluetooth Connect",
        "Connect to paired headsets, wearables, and peripherals from cloned apps.",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.BLUETOOTH_SCAN,
        "Bluetooth Scan",
        "Discover nearby Bluetooth devices (neverForLocation mode).",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.BLUETOOTH_ADVERTISE,
        "Bluetooth Advertise",
        "Allow cloned apps to advertise BLE presence to nearby devices.",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.BODY_SENSORS,
        "Body Sensors",
        "Biometric fitness/health sensor access for cloned health utilities.",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.ACTIVITY_RECOGNITION,
        "Activity Recognition",
        "Step counting and motion state detection inside cloned apps.",
        PermissionCategory.HARDWARE,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.USE_BIOMETRIC,
        "Biometric Hardware",
        "Fingerprint/biometric prompt support for cloned banking or lock screens.",
        PermissionCategory.HARDWARE,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.NFC,
        "NFC Hardware",
        "Near-field tag reading/emulation inside compatible clones.",
        PermissionCategory.HARDWARE,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.ACCESS_FINE_LOCATION,
        "Precise Location (GPS)",
        "High-accuracy GPS location for maps, ride-hailing, and local clones.",
        PermissionCategory.LOCATION,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.ACCESS_COARSE_LOCATION,
        "Approximate Location",
        "Network-based location for weather, stores, and regional clones.",
        PermissionCategory.LOCATION,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.READ_MEDIA_IMAGES,
        "Read Images (Android 13)",
        "Allow cloned apps to access shared device photos when authorized.",
        PermissionCategory.MEDIA,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.READ_MEDIA_VIDEO,
        "Read Video (Android 13)",
        "Allow cloned apps to browse shared device video clips.",
        PermissionCategory.MEDIA,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.READ_MEDIA_AUDIO,
        "Read Audio (Android 13)",
        "Allow cloned apps to access music & audio files.",
        PermissionCategory.MEDIA,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.READ_CONTACTS,
        "Read Contacts",
        "Contact list lookup inside cloned messaging & dialer apps.",
        PermissionCategory.SOCIAL,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.WRITE_CONTACTS,
        "Write Contacts",
        "Save or sync new contacts from cloned apps.",
        PermissionCategory.SOCIAL,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.READ_CALENDAR,
        "Read Calendar",
        "View calendar events inside cloned productivity apps.",
        PermissionCategory.SOCIAL,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.WRITE_CALENDAR,
        "Write Calendar",
        "Create reminders or calendar events from cloned apps.",
        PermissionCategory.SOCIAL,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.READ_PHONE_STATE,
        "Read Phone State",
        "Basic telephony/call state compatibility for cloned dialer/OTP apps.",
        PermissionCategory.SOCIAL,
        true,
      ),
      HostPermissionMeta(
        Manifest.permission.INTERNET,
        "Internet Access",
        "Network access for Host & cloned Guest apps under Host UID.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.ACCESS_NETWORK_STATE,
        "Network State",
        "Connectivity status for cloned apps & diagnostics.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.CHANGE_NETWORK_STATE,
        "Change Network State",
        "Allow cloned apps to manage mobile/Wi-Fi connectivity requests.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.ACCESS_WIFI_STATE,
        "Wi-Fi State",
        "Inspect active Wi-Fi state inside cloned apps.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.CHANGE_WIFI_STATE,
        "Change Wi-Fi State",
        "Support Wi-Fi configuration checks in cloned utilities.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.WAKE_LOCK,
        "Wake Lock",
        "Keep background sync or media playback alive for active clones.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.VIBRATE,
        "Vibration / Haptics",
        "Tactile notifications and feedback inside cloned apps.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.FOREGROUND_SERVICE,
        "Foreground Service",
        "HostProxyService mediation for active Guest services.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
      HostPermissionMeta(
        Manifest.permission.RECEIVE_BOOT_COMPLETED,
        "Boot Completed Receiver",
        "Supports boot-state checks for cloned background workers.",
        PermissionCategory.SYSTEM_NETWORK,
        false,
      ),
    )
  }
}
