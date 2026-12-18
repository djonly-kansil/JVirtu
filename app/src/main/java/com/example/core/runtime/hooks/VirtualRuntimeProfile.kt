package com.example.core.runtime.hooks

import android.content.res.Resources
import com.example.core.model.VirtualDeviceIdentity
import com.example.core.model.VirtualSurfaceMode

data class VirtualRuntimeProfile(
    val hostPackageName: String,
    val virtualPackageName: String,
    val userId: Int,
    val virtualUid: Int,
    val stubIndex: Int,
    val internalCePath: String,
    val internalDePath: String,
    val externalSlotPath: String,
    val gmsInternalCePath: String,
    val gmsInternalDePath: String,
    val gsfInternalCePath: String,
    val gsfInternalDePath: String,
    val isolatedClassLoader: ClassLoader,
    val surfaceMode: VirtualSurfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
    val deviceIdentity: VirtualDeviceIdentity? = null,
    val targetResources: Resources? = null,
    val targetThemeResId: Int = 0,
    val targetApkPath: String = "",
    val targetMainActivity: String? = null,
    val splitApkPaths: List<String> = emptyList(),
) {
    val processSuffix: String get() = ":v$stubIndex"
}

data class BinderHookSnapshot(
    val hiddenApiJavaExempted: Boolean = false,
    val hiddenApiNativeExempted: Boolean = false,
    val packageManagerHooked: Boolean = false,
    val activityManagerHooked: Boolean = false,
    val activityTaskManagerHooked: Boolean = false,
    val instrumentationHooked: Boolean = false,
    val handlerCallbackHooked: Boolean = false,
    val accountManagerHooked: Boolean = false,
    val contentProviderBridgeActive: Boolean = false,
    val signatureSpooferReady: Boolean = false,
    val resourceLoaderReady: Boolean = false,
    val notificationManagerHooked: Boolean = false,
    val jobSchedulerHooked: Boolean = false,
    val alarmManagerHooked: Boolean = false,
    val broadcastIsolationActive: Boolean = false,
) {
    val hiddenApiExempted: Boolean
        get() = hiddenApiJavaExempted || hiddenApiNativeExempted
}
