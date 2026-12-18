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
import com.example.compat.VirtualGmsEngine
import com.example.compat.VirtualGuestPackageManager
import com.example.compat.VirtualPackageManagerFacade
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RuntimeLogStore
import com.example.storage.VirtualStorageManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * ContextWrapper isolating Guest package identity (at Context level), PackageManager, Resources,
 * ClassLoader, CE internal storage (filesDir, cacheDir, shared_prefs, databases),
 * DE device-protected storage (`virtual/data/user_de/<slot>/<pkg>`),
 * external/OBB storage (`/Android/data/com.jvirtu.virtual/virtual/<slotIndex>/<packageName>/...`),
 * and GMS/GSF `createPackageContext` slot mediation.
 */
class VirtualGuestContext(
  base: Context,
  private val session: GuestRuntimeSession,
  private val storageManager: VirtualStorageManager,
  private val deviceProtected: Boolean = false,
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

  private var guestTheme: Resources.Theme? = null

  override fun setTheme(resid: Int) {
    theme.applyStyle(resid, true)
  }

  override fun getTheme(): Resources.Theme {
    val existing = guestTheme
    if (existing != null) return existing
    val created = session.guestResources.newTheme()
    val appTheme =
      session.packageRecord.applicationThemeResId.takeIf { it != 0 }
        ?: android.R.style.Theme_Material_Light_NoActionBar
    created.applyStyle(appTheme, true)
    guestTheme = created
    return created
  }

  override fun getClassLoader(): ClassLoader = session.guestClassLoader

  override fun createPackageContext(packageName: String?, flags: Int): Context {
    if (packageName == session.packageRecord.packageName) {
      return this
    }
    if (packageName != null && VirtualRuntimeManager.isInitialized()) {
      val engine = VirtualRuntimeManager.gmsEngine
      if (engine != null && engine.isEnabled() && engine.isManagedSystemPackage(packageName)) {
        engine
          .createVirtualPackageContext(
            baseGuestContext = baseContext,
            targetPackageName = packageName,
            flags = flags,
            slotIndex = session.instanceRecord.slotIndex,
            deviceProtected = deviceProtected,
          )
          ?.let { gmsCtx ->
            session.recordProbe(
              AdapterProbeResult(
                component = "VirtualGmsEngine",
                status = CompatibilityStatus.HOST_MEDIATED,
                detail = "Served createPackageContext($packageName) -> slot ${session.instanceRecord.slotIndex} (de=$deviceProtected)",
              )
            )
            return gmsCtx
          }
      }
    }
    return super.createPackageContext(packageName, flags)
  }

  override fun isDeviceProtectedStorage(): Boolean = deviceProtected

  override fun createDeviceProtectedStorageContext(): Context =
    if (deviceProtected) this
    else VirtualGuestContext(baseContext, session, storageManager, deviceProtected = true)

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

  private fun activeDataRoot(): File =
    if (deviceProtected) session.storagePaths.deviceProtectedRootDir.apply { mkdirs() }
    else session.storagePaths.dataDir.apply { mkdirs() }

  private fun activeFilesDir(): File =
    if (deviceProtected) File(session.storagePaths.deviceProtectedRootDir, "files").apply { mkdirs() }
    else session.storagePaths.filesDir.apply { mkdirs() }

  private fun activeCacheDir(): File =
    if (deviceProtected) File(session.storagePaths.deviceProtectedRootDir, "cache").apply { mkdirs() }
    else session.storagePaths.cacheDir.apply { mkdirs() }

  private fun activeCodeCacheDir(): File =
    if (deviceProtected) File(session.storagePaths.deviceProtectedRootDir, "code_cache").apply { mkdirs() }
    else session.storagePaths.codeCacheDir.apply { mkdirs() }

  private fun activeNoBackupDir(): File =
    if (deviceProtected) File(session.storagePaths.deviceProtectedRootDir, "no_backup").apply { mkdirs() }
    else session.storagePaths.noBackupDir.apply { mkdirs() }

  private fun activeSharedPrefsDir(): File =
    if (deviceProtected) File(session.storagePaths.deviceProtectedRootDir, "shared_prefs").apply { mkdirs() }
    else session.storagePaths.sharedPrefsDir.apply { mkdirs() }

  private fun activeDatabasesDir(): File =
    if (deviceProtected) File(session.storagePaths.deviceProtectedRootDir, "databases").apply { mkdirs() }
    else session.storagePaths.databasesDir.apply { mkdirs() }

  override fun getDataDir(): File = activeDataRoot()

  override fun getFilesDir(): File = activeFilesDir()

  override fun getCacheDir(): File = activeCacheDir()

  override fun getCodeCacheDir(): File = activeCodeCacheDir()

  override fun getNoBackupFilesDir(): File = activeNoBackupDir()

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
    storageManager.resolveChildSafe(activeDataRoot(), "app_$name").apply { mkdirs() }

  override fun openFileInput(name: String): FileInputStream {
    val target = storageManager.resolveInstanceFile(activeFilesDir(), name)
    return FileInputStream(target)
  }

  override fun openFileOutput(name: String, mode: Int): FileOutputStream {
    val target = storageManager.resolveInstanceFile(activeFilesDir(), name)
    target.parentFile?.mkdirs()
    val append = (mode and MODE_APPEND) != 0
    return FileOutputStream(target, append)
  }

  override fun deleteFile(name: String): Boolean =
    storageManager.resolveInstanceFile(activeFilesDir(), name).delete()

  override fun fileList(): Array<String> =
    activeFilesDir().list() ?: emptyArray()

  override fun getFileStreamPath(name: String): File =
    storageManager.resolveInstanceFile(activeFilesDir(), name)

  override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
    storageManager.getSharedPreferencesForDir(activeSharedPrefsDir(), name)

  override fun getDatabasePath(name: String): File =
    storageManager.resolveInstanceFile(activeDatabasesDir(), name)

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
    activeDatabasesDir().list() ?: emptyArray()

  override fun startActivity(intent: Intent) {
    val rewritten = VirtualRuntimeManager.rewriteGuestIntentIfNeeded(session, intent, baseContext)
    super.startActivity(rewritten)
  }

  override fun startActivity(intent: Intent, options: Bundle?) {
    val rewritten = VirtualRuntimeManager.rewriteGuestIntentIfNeeded(session, intent, baseContext)
    super.startActivity(rewritten, options)
  }

  override fun startService(service: Intent): ComponentName? {
    val pkg = service.component?.packageName ?: service.`package`
    if (pkg == VirtualGmsEngine.PKG_GMS || pkg == VirtualGmsEngine.PKG_GSF) {
      RuntimeLogStore.log(
        level = LogLevel.INFO,
        packageId = session.packageRecord.virtualPackageId,
        instanceId = session.instanceId,
        sessionId = session.sessionId,
        component = "VirtualGmsEngine",
        event = "GMS_START_SERVICE_MEDIATED",
        detail = "pkg=$pkg action=${service.action ?: service.component?.className}",
      )
      return runCatching { super.startService(service) }.getOrNull()
    }
    if (pkg == null || pkg == session.packageRecord.packageName || pkg == baseContext.packageName) {
      return VirtualServiceRouter.startService(session, this, service)
    }
    return runCatching { super.startService(service) }.getOrNull()
  }

  override fun stopService(name: Intent): Boolean {
    val pkg = name.component?.packageName ?: name.`package`
    if (pkg == VirtualGmsEngine.PKG_GMS || pkg == VirtualGmsEngine.PKG_GSF) {
      return runCatching { super.stopService(name) }.getOrDefault(false)
    }
    if (pkg == null || pkg == session.packageRecord.packageName || pkg == baseContext.packageName) {
      return VirtualServiceRouter.stopService(session, name)
    }
    return runCatching { super.stopService(name) }.getOrDefault(false)
  }

  override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
    val pkg = service.component?.packageName ?: service.`package`
    val isGmsIntent =
      pkg == VirtualGmsEngine.PKG_GMS ||
        pkg == VirtualGmsEngine.PKG_GSF ||
        (service.action?.startsWith("com.google.android.gms.") == true) ||
        (service.action?.startsWith("com.google.android.c2dm.") == true)
    if (isGmsIntent) {
      RuntimeLogStore.log(
        level = LogLevel.INFO,
        packageId = session.packageRecord.virtualPackageId,
        instanceId = session.instanceId,
        sessionId = session.sessionId,
        component = "VirtualGmsEngine",
        event = "GMS_BIND_SERVICE_MEDIATED",
        detail = "pkg=${pkg ?: "implicit"} action=${service.action ?: service.component?.className}",
      )
      return runCatching { super.bindService(service, conn, flags) }
        .onFailure { err ->
          RuntimeLogStore.log(
            level = LogLevel.WARN,
            packageId = session.packageRecord.virtualPackageId,
            instanceId = session.instanceId,
            sessionId = session.sessionId,
            component = "VirtualGmsEngine",
            event = "GMS_BIND_RESTRICTED",
            detail = "${err.javaClass.simpleName}: ${err.message}",
          )
        }
        .getOrDefault(false)
    }
    if (pkg == null || pkg == session.packageRecord.packageName || pkg == baseContext.packageName) {
      return VirtualServiceRouter.bindService(session, this, service, conn)
    }
    return runCatching { super.bindService(service, conn, flags) }.getOrDefault(false)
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
