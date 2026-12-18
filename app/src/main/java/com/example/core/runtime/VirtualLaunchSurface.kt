package com.example.core.runtime

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import com.example.core.model.VirtualSurfaceMode

data class VirtualLaunchRequest(
    val userId: Int,
    val packageName: String,
    val appName: String,
    val virtualUid: Int,
    val stubIndex: Int,
    val internalDataPath: String,
    val internalDeDataPath: String,
    val externalDataPath: String,
    val surfaceMode: VirtualSurfaceMode = VirtualSurfaceMode.HOST_CONTAINER,
    val splitApkPaths: List<String> = emptyList(),
) {
    val slotKey: String get() = "$userId:$packageName"
    val processSuffix: String get() = ":v$stubIndex"

    fun writeToIntent(intent: Intent): Intent = intent.apply {
        putExtra(EXTRA_USER_ID, userId)
        putExtra(EXTRA_PACKAGE_NAME, packageName)
        putExtra(EXTRA_APP_NAME, appName)
        putExtra(EXTRA_VIRTUAL_UID, virtualUid)
        putExtra(EXTRA_STUB_INDEX, stubIndex)
        putExtra(EXTRA_INTERNAL_DATA_PATH, internalDataPath)
        putExtra(EXTRA_INTERNAL_DE_DATA_PATH, internalDeDataPath)
        putExtra(EXTRA_EXTERNAL_DATA_PATH, externalDataPath)
        putExtra(EXTRA_SURFACE_MODE, surfaceMode.name)
        putStringArrayListExtra(EXTRA_SPLIT_APK_PATHS, ArrayList(splitApkPaths))
    }

    companion object {
        private const val EXTRA_USER_ID = "jvirtu_user_id"
        private const val EXTRA_PACKAGE_NAME = "jvirtu_package_name"
        private const val EXTRA_APP_NAME = "jvirtu_app_name"
        private const val EXTRA_VIRTUAL_UID = "jvirtu_virtual_uid"
        private const val EXTRA_STUB_INDEX = "jvirtu_stub_index"
        private const val EXTRA_INTERNAL_DATA_PATH = "jvirtu_internal_data_path"
        private const val EXTRA_INTERNAL_DE_DATA_PATH = "jvirtu_internal_de_data_path"
        private const val EXTRA_EXTERNAL_DATA_PATH = "jvirtu_external_data_path"
        private const val EXTRA_SURFACE_MODE = "jvirtu_surface_mode"
        private const val EXTRA_SPLIT_APK_PATHS = "jvirtu_split_apk_paths"

        fun fromIntent(intent: Intent?): VirtualLaunchRequest? {
            if (intent == null) return null
            val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME) ?: return null
            val modeName = intent.getStringExtra(EXTRA_SURFACE_MODE)
            val surfaceMode = runCatching {
                if (modeName != null) VirtualSurfaceMode.valueOf(modeName) else VirtualSurfaceMode.HOST_CONTAINER
            }.getOrDefault(VirtualSurfaceMode.HOST_CONTAINER)

            return VirtualLaunchRequest(
                userId = intent.getIntExtra(EXTRA_USER_ID, 0),
                packageName = pkg,
                appName = intent.getStringExtra(EXTRA_APP_NAME) ?: pkg,
                virtualUid = intent.getIntExtra(EXTRA_VIRTUAL_UID, 10001),
                stubIndex = intent.getIntExtra(EXTRA_STUB_INDEX, 0),
                internalDataPath = intent.getStringExtra(EXTRA_INTERNAL_DATA_PATH).orEmpty(),
                internalDeDataPath = intent.getStringExtra(EXTRA_INTERNAL_DE_DATA_PATH).orEmpty(),
                externalDataPath = intent.getStringExtra(EXTRA_EXTERNAL_DATA_PATH).orEmpty(),
                surfaceMode = surfaceMode,
                splitApkPaths = intent.getStringArrayListExtra(EXTRA_SPLIT_APK_PATHS).orEmpty(),
            )
        }
    }
}

/**
 * Decoupled window presentation contract for cloned applications.
 *
 * Supports Host Container (embedded inside JVirtu task), Separate Task (independent card
 * in Android Recents), and Floating Window (freeform / adjacent multi-window bounds).
 */
interface VirtualLaunchSurface {
    val mode: VirtualSurfaceMode
    fun createLaunchIntent(
        context: Context,
        stubActivityClass: Class<*>,
        request: VirtualLaunchRequest,
    ): Intent

    fun createLaunchOptions(context: Context): Bundle? = null

    companion object {
        fun forMode(mode: VirtualSurfaceMode): VirtualLaunchSurface = when (mode) {
            VirtualSurfaceMode.HOST_CONTAINER -> HostContainerLaunchSurface
            VirtualSurfaceMode.SEPARATE_TASK_WINDOW -> SeparateTaskLaunchSurface
            VirtualSurfaceMode.FLOATING_WINDOW -> FloatingWindowLaunchSurface
        }
    }
}

object HostContainerLaunchSurface : VirtualLaunchSurface {
    override val mode: VirtualSurfaceMode = VirtualSurfaceMode.HOST_CONTAINER

    override fun createLaunchIntent(
        context: Context,
        stubActivityClass: Class<*>,
        request: VirtualLaunchRequest,
    ): Intent {
        return request.writeToIntent(Intent(context, stubActivityClass)).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }
}

object SeparateTaskLaunchSurface : VirtualLaunchSurface {
    override val mode: VirtualSurfaceMode = VirtualSurfaceMode.SEPARATE_TASK_WINDOW

    override fun createLaunchIntent(
        context: Context,
        stubActivityClass: Class<*>,
        request: VirtualLaunchRequest,
    ): Intent {
        return request.writeToIntent(Intent(context, stubActivityClass)).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT,
            )
        }
    }
}

object FloatingWindowLaunchSurface : VirtualLaunchSurface {
    override val mode: VirtualSurfaceMode = VirtualSurfaceMode.FLOATING_WINDOW

    override fun createLaunchIntent(
        context: Context,
        stubActivityClass: Class<*>,
        request: VirtualLaunchRequest,
    ): Intent {
        return request.writeToIntent(Intent(context, stubActivityClass)).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT,
            )
        }
    }

    override fun createLaunchOptions(context: Context): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        return runCatching {
            val metrics = context.resources.displayMetrics
            val w = metrics.widthPixels.coerceAtLeast(720)
            val h = metrics.heightPixels.coerceAtLeast(1280)
            val left = (w * 0.10f).toInt()
            val top = (h * 0.14f).toInt()
            val right = (w * 0.90f).toInt()
            val bottom = (h * 0.82f).toInt()
            ActivityOptions.makeBasic()
                .setLaunchBounds(Rect(left, top, right, bottom))
                .toBundle()
        }.getOrNull()
    }
}
