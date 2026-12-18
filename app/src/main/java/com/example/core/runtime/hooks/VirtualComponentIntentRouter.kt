package com.example.core.runtime.hooks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.core.model.VirtualSurfaceMode
import com.example.core.runtime.FloatingWindowLaunchSurface
import com.example.core.runtime.HostContainerLaunchSurface
import com.example.core.runtime.SeparateTaskLaunchSurface
import com.example.core.runtime.StubProcessRegistry
import com.example.core.runtime.VirtualLaunchRequest
import com.example.core.runtime.VirtualLaunchSurface

/**
 * Wraps and unwraps cloned component Intents so Activity and Service launches route through
 * JVirtu's manifest-declared stub pool (:v0..:v19) while respecting decoupled launch surfaces.
 */
object VirtualComponentIntentRouter {

    const val EXTRA_WRAPPED_TARGET_INTENT = "jvirtu_wrapped_target_intent"
    const val EXTRA_TARGET_COMPONENT = "jvirtu_target_component"
    const val EXTRA_TARGET_USER_ID = "jvirtu_target_user_id"

    fun shouldInterceptComponent(intent: Intent?, profile: VirtualRuntimeProfile): Boolean {
        if (intent == null) return false
        if (intent.hasExtra(EXTRA_WRAPPED_TARGET_INTENT)) return false

        val comp = intent.component
        if (comp != null) {
            if (comp.packageName == profile.hostPackageName &&
                comp.className.startsWith("com.example.core.runtime.Stub")
            ) {
                return false
            }
            return comp.packageName == profile.virtualPackageName
        }

        return intent.`package` == profile.virtualPackageName
    }

    fun wrapActivityIntent(
        context: Context,
        original: Intent,
        profile: VirtualRuntimeProfile,
        surface: VirtualLaunchSurface = resolveSurface(profile.surfaceMode),
    ): Intent {
        if (!shouldInterceptComponent(original, profile)) return original

        val stubActivityClass = StubProcessRegistry.activityClass(profile.stubIndex)
        val request = VirtualLaunchRequest(
            userId = profile.userId,
            packageName = profile.virtualPackageName,
            appName = profile.virtualPackageName,
            virtualUid = profile.virtualUid,
            stubIndex = profile.stubIndex,
            internalDataPath = profile.internalCePath,
            internalDeDataPath = profile.internalDePath,
            externalDataPath = profile.externalSlotPath,
            surfaceMode = surface.mode,
        )

        return surface.createLaunchIntent(context, stubActivityClass, request).apply {
            putExtra(EXTRA_WRAPPED_TARGET_INTENT, Intent(original))
            putExtra(EXTRA_TARGET_USER_ID, profile.userId)
            original.component?.let { comp ->
                putExtra(EXTRA_TARGET_COMPONENT, comp.flattenToString())
            }
        }
    }

    fun wrapServiceIntent(
        context: Context,
        original: Intent,
        profile: VirtualRuntimeProfile,
    ): Intent {
        if (!shouldInterceptComponent(original, profile)) return original

        val stubServiceClass = StubProcessRegistry.serviceClass(profile.stubIndex)
        val request = VirtualLaunchRequest(
            userId = profile.userId,
            packageName = profile.virtualPackageName,
            appName = profile.virtualPackageName,
            virtualUid = profile.virtualUid,
            stubIndex = profile.stubIndex,
            internalDataPath = profile.internalCePath,
            internalDeDataPath = profile.internalDePath,
            externalDataPath = profile.externalSlotPath,
            surfaceMode = profile.surfaceMode,
        )

        return request.writeToIntent(Intent(context, stubServiceClass)).apply {
            putExtra(EXTRA_WRAPPED_TARGET_INTENT, Intent(original))
            putExtra(EXTRA_TARGET_USER_ID, profile.userId)
            original.component?.let { comp ->
                putExtra(EXTRA_TARGET_COMPONENT, comp.flattenToString())
            }
        }
    }

    fun unwrapTargetIntent(stubIntent: Intent?): Intent? {
        if (stubIntent == null) return null
        val nested = getParcelableIntentCompat(stubIntent, EXTRA_WRAPPED_TARGET_INTENT) ?: return null
        if (nested.component == null) {
            stubIntent.getStringExtra(EXTRA_TARGET_COMPONENT)?.let { flat ->
                ComponentName.unflattenFromString(flat)?.let { nested.component = it }
            }
        }
        return nested
    }

    fun resolveSurface(mode: VirtualSurfaceMode): VirtualLaunchSurface = when (mode) {
        VirtualSurfaceMode.HOST_CONTAINER -> HostContainerLaunchSurface
        VirtualSurfaceMode.SEPARATE_TASK_WINDOW -> SeparateTaskLaunchSurface
        VirtualSurfaceMode.FLOATING_WINDOW -> FloatingWindowLaunchSurface
    }

    @Suppress("DEPRECATION")
    private fun getParcelableIntentCompat(intent: Intent, key: String): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Intent::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }
}
