package com.example.core.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import com.example.core.runtime.hooks.VirtualBroadcastRouter
import com.example.core.virtual.VirtualPaths
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Per-slot ContextWrapper that isolates internal CE/DE directories, external files,
 * SharedPreferences, and BroadcastReceivers into the assigned JVirtu virtual slot
 * while keeping GMS/GSF strictly internal and serving target APK Resources/AssetManager.
 */
class VirtualContextWrapper(
    base: Context,
    private val virtualPackageName: String,
    private val internalCeDir: File,
    private val internalDeDir: File,
    private val externalSlotDir: File,
    private val isolatedClassLoader: ClassLoader,
    private val deviceProtectedMode: Boolean = false,
    private val virtualResources: Resources? = null,
    private val virtualThemeResId: Int = 0,
    private val userId: Int = 0,
) : ContextWrapper(base) {

    private var cachedTheme: Resources.Theme? = null
    private val wrappedReceivers: MutableMap<BroadcastReceiver, BroadcastReceiver> =
        Collections.synchronizedMap(IdentityHashMap())

    private val activeInternalRoot: File
        get() = if (deviceProtectedMode) internalDeDir else internalCeDir

    override fun getPackageName(): String = virtualPackageName

    override fun getOpPackageName(): String = baseContext.packageName

    override fun getClassLoader(): ClassLoader = isolatedClassLoader

    override fun getResources(): Resources = virtualResources ?: super.getResources()

    override fun getAssets(): AssetManager = virtualResources?.assets ?: super.getAssets()

    override fun getTheme(): Resources.Theme {
        val targetRes = virtualResources ?: return super.getTheme()
        return cachedTheme ?: targetRes.newTheme().apply {
            if (virtualThemeResId != 0) {
                applyStyle(virtualThemeResId, true)
            }
        }.also { cachedTheme = it }
    }

    override fun getDataDir(): File = activeInternalRoot.apply { mkdirs() }

    override fun getFilesDir(): File = File(activeInternalRoot, "files").apply { mkdirs() }

    override fun getCacheDir(): File = File(activeInternalRoot, "cache").apply { mkdirs() }

    override fun getCodeCacheDir(): File = File(activeInternalRoot, "code_cache").apply { mkdirs() }

    override fun getNoBackupFilesDir(): File = File(activeInternalRoot, "no_backup").apply { mkdirs() }

    override fun getDatabasePath(name: String): File {
        val dbDir = File(activeInternalRoot, "databases").apply { mkdirs() }
        return File(dbDir, name)
    }

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
        val safeName = "jv_u${userId}_${virtualPackageName.replace('.', '_')}_${name ?: "default"}"
        return baseContext.getSharedPreferences(safeName, mode)
    }

    override fun sendBroadcast(intent: Intent) {
        VirtualBroadcastRouter.sealOutgoingBroadcast(
            intent = intent,
            userId = userId,
            virtualPackageName = virtualPackageName,
            hostPackageName = baseContext.packageName,
        )
        super.sendBroadcast(intent)
    }

    override fun sendBroadcast(intent: Intent, receiverPermission: String?) {
        VirtualBroadcastRouter.sealOutgoingBroadcast(
            intent = intent,
            userId = userId,
            virtualPackageName = virtualPackageName,
            hostPackageName = baseContext.packageName,
        )
        super.sendBroadcast(intent, receiverPermission)
    }

    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
        return super.registerReceiver(wrapForSlot(receiver), filter)
    }

    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?, flags: Int): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            super.registerReceiver(wrapForSlot(receiver), filter, flags)
        } else {
            super.registerReceiver(wrapForSlot(receiver), filter)
        }
    }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?,
    ): Intent? {
        return super.registerReceiver(wrapForSlot(receiver), filter, broadcastPermission, scheduler)
    }

    override fun registerReceiver(
        receiver: BroadcastReceiver?,
        filter: IntentFilter?,
        broadcastPermission: String?,
        scheduler: Handler?,
        flags: Int,
    ): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            super.registerReceiver(wrapForSlot(receiver), filter, broadcastPermission, scheduler, flags)
        } else {
            super.registerReceiver(wrapForSlot(receiver), filter, broadcastPermission, scheduler)
        }
    }

    override fun unregisterReceiver(receiver: BroadcastReceiver?) {
        val target = if (receiver != null) wrappedReceivers.remove(receiver) ?: receiver else null
        super.unregisterReceiver(target)
    }

    private fun wrapForSlot(receiver: BroadcastReceiver?): BroadcastReceiver? {
        if (receiver == null) return null
        return wrappedReceivers.getOrPut(receiver) {
            VirtualBroadcastRouter.wrapReceiver(receiver, userId) ?: receiver
        }
    }

    override fun getExternalFilesDir(type: String?): File {
        val root = if (VirtualPaths.isProtectedGoogleCore(virtualPackageName)) {
            File(internalCeDir, "files/protected_internal")
        } else {
            File(externalSlotDir, "files")
        }
        val dir = if (type.isNullOrBlank()) root else File(root, type)
        return dir.apply { mkdirs() }
    }

    override fun getExternalCacheDir(): File {
        val dir = if (VirtualPaths.isProtectedGoogleCore(virtualPackageName)) {
            File(internalCeDir, "cache/protected_internal")
        } else {
            File(externalSlotDir, "cache")
        }
        return dir.apply { mkdirs() }
    }

    override fun createDeviceProtectedStorageContext(): Context {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            VirtualContextWrapper(
                base = baseContext.createDeviceProtectedStorageContext(),
                virtualPackageName = virtualPackageName,
                internalCeDir = internalCeDir,
                internalDeDir = internalDeDir,
                externalSlotDir = externalSlotDir,
                isolatedClassLoader = isolatedClassLoader,
                deviceProtectedMode = true,
                virtualResources = virtualResources,
                virtualThemeResId = virtualThemeResId,
                userId = userId,
            )
        } else {
            this
        }
    }
}
