package com.example.runtime

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.res.AssetManager
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.view.LayoutInflater
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * ContextWrapper isolating Guest package identity (at Context level), Resources, ClassLoader,
 * filesDir, cacheDir, SharedPreferences, LayoutInflater, and SQLite databases into the instance directory.
 */
class VirtualGuestContext(
  base: Context,
  private val session: GuestRuntimeSession,
  private val storageManager: VirtualStorageManager,
) : ContextWrapper(base) {

  private var layoutInflater: LayoutInflater? = null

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
}
