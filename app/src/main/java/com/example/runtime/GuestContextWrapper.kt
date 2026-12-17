package com.example.runtime

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.Handler
import com.example.core.model.RuntimeProcessSlot
import com.example.data.db.VirtualPackageEntity
import com.example.storage.InstanceDirectoryLayout
import com.example.storage.InstanceSharedPreferences
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class GuestContextWrapper(
  private val hostBaseContext: Context,
  val instanceId: String,
  val slot: RuntimeProcessSlot,
  private val guestPackage: VirtualPackageEntity,
  private val guestAppInfo: ApplicationInfo,
  private val guestResources: Resources,
  private val guestTheme: Resources.Theme,
  private val guestClassLoader: ClassLoader,
  private val storage: VirtualStorageManager,
  private val layout: InstanceDirectoryLayout,
  private val virtualPackageManager: VirtualPackageManager,
  private val intentRouter: VirtualIntentRouter,
  private val serviceManager: VirtualServiceManager,
  private val broadcastDispatcher: VirtualBroadcastDispatcher,
  private val guestContentResolver: ContentResolver,
  private val logEvent: (String, String, String) -> Unit,
) : ContextWrapper(hostBaseContext) {

  private val prefsCache = ConcurrentHashMap<String, InstanceSharedPreferences>()
  private var guestApplicationContext: Context = this

  fun bindGuestApplicationContext(appContext: Context) {
    guestApplicationContext = appContext
  }

  override fun getApplicationContext(): Context = guestApplicationContext

  override fun getPackageName(): String = guestPackage.packageName

  // Keep Host opPackageName so Android 13 AppOps/Binder calls match Host UID cleanly.
  override fun getOpPackageName(): String = hostBaseContext.packageName

  override fun getApplicationInfo(): ApplicationInfo = guestAppInfo

  override fun getPackageManager(): PackageManager = virtualPackageManager

  override fun getResources(): Resources = guestResources

  override fun getAssets(): AssetManager = guestResources.assets

  override fun getTheme(): Resources.Theme = guestTheme

  override fun getClassLoader(): ClassLoader = guestClassLoader

  override fun getContentResolver(): ContentResolver = guestContentResolver

  override fun getDataDir(): File = layout.dataDir

  override fun getFilesDir(): File = layout.filesDir

  override fun getCacheDir(): File = layout.cacheDir

  override fun getCodeCacheDir(): File = layout.codeCacheDir

  override fun getNoBackupFilesDir(): File = layout.noBackupFilesDir

  override fun getExternalFilesDir(type: String?): File =
    if (type.isNullOrBlank()) {
      storage.resolveSafeChild(layout.filesDir, "external").apply { mkdirs() }
    } else {
      storage.resolveSafeChild(layout.filesDir, "external_${storage.sanitizeId(type)}")
        .apply { mkdirs() }
    }

  override fun getExternalCacheDir(): File =
    storage.resolveSafeChild(layout.cacheDir, "external").apply { mkdirs() }

  override fun getDir(name: String, mode: Int): File =
    storage.resolveSafeChild(layout.dataDir, "app_${storage.sanitizeId(name)}").apply { mkdirs() }

  override fun getFileStreamPath(name: String): File =
    storage.resolveSafeChild(layout.filesDir, name)

  override fun openFileInput(name: String): FileInputStream =
    FileInputStream(getFileStreamPath(name))

  override fun openFileOutput(name: String, mode: Int): FileOutputStream {
    val target = getFileStreamPath(name)
    target.parentFile?.mkdirs()
    val append = (mode and MODE_APPEND) != 0
    return FileOutputStream(target, append)
  }

  override fun deleteFile(name: String): Boolean = getFileStreamPath(name).delete()

  override fun fileList(): Array<String> = layout.filesDir.list() ?: emptyArray()

  override fun getDatabasePath(name: String): File =
    if (name.startsWith("/")) {
      val clean = storage.sanitizeId(File(name).name)
      storage.resolveSafeChild(layout.databasesDir, clean)
    } else {
      storage.resolveSafeChild(layout.databasesDir, name)
    }

  override fun openOrCreateDatabase(
    name: String,
    mode: Int,
    factory: SQLiteDatabase.CursorFactory?,
  ): SQLiteDatabase = openOrCreateDatabase(name, mode, factory, null)

  override fun openOrCreateDatabase(
    name: String,
    mode: Int,
    factory: SQLiteDatabase.CursorFactory?,
    errorHandler: DatabaseErrorHandler?,
  ): SQLiteDatabase {
    val dbFile = getDatabasePath(name)
    dbFile.parentFile?.mkdirs()
    return SQLiteDatabase.openOrCreateDatabase(dbFile.absolutePath, factory, errorHandler)
  }

  override fun deleteDatabase(name: String): Boolean =
    SQLiteDatabase.deleteDatabase(getDatabasePath(name))

  override fun databaseList(): Array<String> = layout.databasesDir.list() ?: emptyArray()

  override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
    val safeName = storage.sanitizeId(name)
    return prefsCache.getOrPut(safeName) {
      val file = storage.resolveSafeChild(layout.sharedPrefsDir, "$safeName.xml")
      InstanceSharedPreferences(file)
    }
  }

  override fun deleteSharedPreferences(name: String): Boolean {
    val safeName = storage.sanitizeId(name)
    prefsCache.remove(safeName)
    return storage.resolveSafeChild(layout.sharedPrefsDir, "$safeName.xml").delete()
  }

  override fun startActivity(intent: Intent) {
    startActivity(intent, null)
  }

  override fun startActivity(intent: Intent, options: Bundle?) {
    val resolved = intentRouter.resolveActivityIntent(
      hostBaseContext,
      instanceId,
      slot,
      guestPackage,
      intent,
    )
    val launchIntent = when (resolved) {
      is ResolvedVirtualIntent.GuestActivity -> {
        logEvent(resolved.targetComponentClass, "Intent.startActivity", "Routing to $slot")
        resolved.stubIntent
      }
      is ResolvedVirtualIntent.ExternalIntent -> {
        logEvent(intent.component?.className ?: "External", "Intent.external", "Delegating external intent")
        resolved.intent
      }
    }
    if (hostBaseContext !is android.app.Activity) {
      launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    hostBaseContext.startActivity(launchIntent, options)
  }

  override fun startService(service: Intent): ComponentName? =
    serviceManager.startGuestService(instanceId, this, guestClassLoader, guestPackage, service)

  override fun stopService(name: Intent): Boolean =
    serviceManager.stopGuestService(instanceId, guestPackage, name)

  override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean =
    serviceManager.bindGuestService(instanceId, this, guestClassLoader, guestPackage, service, conn)

  override fun unbindService(conn: ServiceConnection) =
    serviceManager.unbindGuestService(conn)

  override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
    if (receiver != null && filter != null) {
      broadcastDispatcher.registerDynamic(receiver, filter)
    }
    return null
  }

  override fun registerReceiver(
    receiver: BroadcastReceiver?,
    filter: IntentFilter?,
    flags: Int,
  ): Intent? = registerReceiver(receiver, filter)

  override fun registerReceiver(
    receiver: BroadcastReceiver?,
    filter: IntentFilter?,
    broadcastPermission: String?,
    scheduler: Handler?,
  ): Intent? = registerReceiver(receiver, filter)

  override fun registerReceiver(
    receiver: BroadcastReceiver?,
    filter: IntentFilter?,
    broadcastPermission: String?,
    scheduler: Handler?,
    flags: Int,
  ): Intent? = registerReceiver(receiver, filter)

  override fun unregisterReceiver(receiver: BroadcastReceiver?) {
    if (receiver != null) {
      broadcastDispatcher.unregisterDynamic(receiver)
    }
  }

  override fun sendBroadcast(intent: Intent) {
    val delivered = broadcastDispatcher.dispatchGuestBroadcast(this, intent)
    logEvent(intent.action ?: "broadcast", "Broadcast.send", "Delivered to $delivered guest receiver(s)")
  }

  override fun sendBroadcast(intent: Intent, receiverPermission: String?) {
    sendBroadcast(intent)
  }

  override fun checkSelfPermission(permission: String): Int =
    virtualPackageManager.checkPermission(permission, guestPackage.packageName)

  override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
    virtualPackageManager.checkPermission(permission, guestPackage.packageName)

  override fun checkCallingOrSelfPermission(permission: String): Int =
    virtualPackageManager.checkPermission(permission, guestPackage.packageName)
}
