package com.example.runtime

import android.content.BroadcastReceiver
import android.content.ComponentName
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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.view.LayoutInflater
import com.example.compat.VirtualGuestPackageManager
import com.example.compat.VirtualPackageManagerFacade
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * ContextWrapper isolating Guest package identity (at Context level), PackageManager, Resources,
 * ClassLoader, internal storage (filesDir, cacheDir, shared_prefs, databases), AND external/OBB
 * storage (/Android/data/com.jvirtu.virtual/virtual/<slotIndex>/<packageName>/...), plus
 * Services, Receivers, and Providers.
 */
class VirtualGuestContext(
  base: Context,
  private val session: GuestRuntimeSession,
  private val storageManager: VirtualStorageManager,
) : ContextWrapper(base) {

  private var layoutInflater: LayoutInflater? = null
  private val guestPackageManager: PackageManager by lazy {
    VirtualGuestPackageManager(
      base = baseContext.packageManager,
      facade = VirtualRuntimeManager.packageManagerFacade,
      session = session,
    )
  }

  fun virtualPackageManager(): VirtualPackageManagerFacade =
    VirtualRuntimeManager.packageManagerFacade

  override fun getPackageManager(): PackageManager =
    if (VirtualRuntimeManager.isInitialized()) guestPackageManager else super.getPackageManager()

  override fun getPackageName(): String = session.packageRecord.packageName

  override fun getOpPackageName(): String = baseContext.packageName

  override fun getApplicationContext(): Context = session.guestApplication ?: this

  override fun getApplicationInfo(): ApplicationInfo = session.guestApplicationInfo

  override fun getResources(): Resources = session.guestResources

  override fun getAssets(): AssetManager = session.guestResources.assets

  override fun getClassLoader(): ClassLoader = session.guestClassLoader

  override fun createPackageContext(packageName: String?, flags: Int): Context {
    if (packageName == session.packageRecord.packageName) {
      return this
    }
    return super.createPackageContext(packageName, flags)
  }

  override fun getSystemService(name: String): Any? {
    if (LAYOUT_INFLATER_SERVICE == name) {
      if (layoutInflater == null) {
        val baseInflater = super.getSystemService(name) as? LayoutInflater
        layoutInflater = baseInflater?.cloneInContext(this)
      }
      return layoutInflater
    }
    return super.getSystemService(name)
  }

  override fun getDataDir(): File = session.storagePaths.dataDir

  override fun getFilesDir(): File = session.storagePaths.filesDir

  override fun getCacheDir(): File = session.storagePaths.cacheDir

  override fun getCodeCacheDir(): File = session.storagePaths.codeCacheDir

  override fun getNoBackupFilesDir(): File = session.storagePaths.noBackupDir

  override fun getExternalFilesDir(type: String?): File {
    val baseExt = session.storagePaths.externalFilesDir.apply { mkdirs() }
    if (type.isNullOrBlank()) return baseExt
    return storageManager.resolveChildSafe(baseExt, storageManager.sanitizeSegment(type)).apply { mkdirs() }
  }

  override fun getExternalFilesDirs(type: String?): Array<File> =
    arrayOf(getExternalFilesDir(type))

  override fun getExternalCacheDir(): File =
    session.storagePaths.externalCacheDir.apply { mkdirs() }

  override fun getExternalCacheDirs(): Array<File> =
    arrayOf(getExternalCacheDir())

  @Deprecated("Deprecated in Java")
  override fun getExternalMediaDirs(): Array<File> =
    arrayOf(session.storagePaths.externalMediaDir.apply { mkdirs() })

  override fun getObbDir(): File =
    session.storagePaths.obbDir.apply { mkdirs() }

  override fun getObbDirs(): Array<File> =
    arrayOf(getObbDir())

  override fun getDir(name: String, mode: Int): File =
    storageManager.resolveChildSafe(session.storagePaths.dataDir, "app_$name").apply { mkdirs() }

  override fun openFileInput(name: String): FileInputStream {
    val target = storageManager.resolveInstanceFile(session.storagePaths.filesDir, name)
    return FileInputStream(target)
  }

  override fun openFileOutput(name: String, mode: Int): FileOutputStream {
    val target = storageManager.resolveInstanceFile(session.storagePaths.filesDir, name)
    target.parentFile?.mkdirs()
    val append = (mode and MODE_APPEND) != 0
    return FileOutputStream(target, append)
  }

  override fun deleteFile(name: String): Boolean =
    storageManager.resolveInstanceFile(session.storagePaths.filesDir, name).delete()

  override fun fileList(): Array<String> =
    session.storagePaths.filesDir.list() ?: emptyArray()

  override fun getFileStreamPath(name: String): File =
    storageManager.resolveInstanceFile(session.storagePaths.filesDir, name)

  override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
    storageManager.getSharedPreferences(session.instanceId, name)

  override fun getDatabasePath(name: String): File =
    storageManager.resolveInstanceFile(session.storagePaths.databasesDir, name)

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

  override fun deleteDatabase(name: String): Boolean {
    val dbFile = getDatabasePath(name)
    return SQLiteDatabase.deleteDatabase(dbFile)
  }

  override fun databaseList(): Array<String> =
    session.storagePaths.databasesDir.list() ?: emptyArray()

  override fun startActivity(intent: Intent) {
    val rewritten = VirtualRuntimeManager.rewriteGuestIntentIfNeeded(session, intent, baseContext)
    super.startActivity(rewritten)
  }

  override fun startActivity(intent: Intent, options: Bundle?) {
    val rewritten = VirtualRuntimeManager.rewriteGuestIntentIfNeeded(session, intent, baseContext)
    super.startActivity(rewritten, options)
  }

  override fun startService(service: Intent): ComponentName? {
    val pkg = service.component?.packageName
    if (pkg == null || pkg == session.packageRecord.packageName || pkg == baseContext.packageName) {
      return VirtualServiceRouter.startService(session, this, service)
    }
    return super.startService(service)
  }

  override fun stopService(name: Intent): Boolean {
    val pkg = name.component?.packageName
    if (pkg == null || pkg == session.packageRecord.packageName || pkg == baseContext.packageName) {
      return VirtualServiceRouter.stopService(session, name)
    }
    return super.stopService(name)
  }

  override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
    val pkg = service.component?.packageName
    if (pkg == null || pkg == session.packageRecord.packageName || pkg == baseContext.packageName) {
      return VirtualServiceRouter.bindService(session, this, service, conn)
    }
    return super.bindService(service, conn, flags)
  }

  override fun unbindService(conn: ServiceConnection) {
    VirtualServiceRouter.unbindService(session, conn)
  }

  override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter): Intent? =
    VirtualBroadcastRouter.registerReceiver(session, receiver, filter, Context.RECEIVER_NOT_EXPORTED)

  override fun registerReceiver(
    receiver: BroadcastReceiver?,
    filter: IntentFilter,
    flags: Int,
  ): Intent? = VirtualBroadcastRouter.registerReceiver(session, receiver, filter, flags)

  override fun registerReceiver(
    receiver: BroadcastReceiver?,
    filter: IntentFilter,
    broadcastPermission: String?,
    scheduler: Handler?,
  ): Intent? =
    VirtualBroadcastRouter.registerReceiver(session, receiver, filter, Context.RECEIVER_NOT_EXPORTED)

  override fun registerReceiver(
    receiver: BroadcastReceiver?,
    filter: IntentFilter,
    broadcastPermission: String?,
    scheduler: Handler?,
    flags: Int,
  ): Intent? = VirtualBroadcastRouter.registerReceiver(session, receiver, filter, flags)

  override fun unregisterReceiver(receiver: BroadcastReceiver) {
    VirtualBroadcastRouter.unregisterReceiver(session.instanceId, receiver)
  }

  override fun sendBroadcast(intent: Intent) {
    val targetPkg = intent.`package` ?: intent.component?.packageName
    if (targetPkg == null || targetPkg == session.packageRecord.packageName) {
      VirtualBroadcastRouter.sendBroadcast(session, this, intent)
    } else {
      super.sendBroadcast(intent)
    }
  }

  override fun checkPermission(permission: String, pid: Int, uid: Int): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && VirtualRuntimeManager.isInitialized()) {
      return VirtualRuntimeManager.packageManagerFacade.checkPermission(permission, session.instanceId)
    }
    return super.checkPermission(permission, pid, uid)
  }
}
