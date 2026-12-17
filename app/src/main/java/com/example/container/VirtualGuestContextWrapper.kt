package com.example.container

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.res.AssetManager
import android.content.res.Resources
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import com.example.engine.SlotStorageLayout
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Public-API Context isolation wrapper for a virtualized slot.
 * Redirects files, cache, databases, SharedPreferences, external storage, OBB,
 * ClassLoader, and Resources strictly to the clone's isolated slot directories.
 */
class VirtualGuestContextWrapper(
    private val hostBase: Context,
    val virtualSlot: Int,
    private val virtualPackageName: String,
    val layout: SlotStorageLayout,
    private val guestResources: Resources?,
    private val guestClassLoader: ClassLoader?,
    private val guestAppInfo: ApplicationInfo?
) : ContextWrapper(hostBase) {

    private val prefsCache = ConcurrentHashMap<String, SlotSharedPreferences>()
    private var guestTheme: Resources.Theme? = null

    val hostPackageName: String
        get() = hostBase.packageName

    override fun getApplicationContext(): Context = this

    override fun getPackageName(): String = virtualPackageName

    override fun getOpPackageName(): String {
        // Return host package name for Android AppOps/Binder IPC consistency (non-root UID rule)
        return hostBase.packageName
    }

    override fun getDataDir(): File = layout.internalDataDir.apply { mkdirs() }

    override fun getFilesDir(): File = layout.filesDir.apply { mkdirs() }

    override fun getCacheDir(): File = layout.cacheDir.apply { mkdirs() }

    override fun getCodeCacheDir(): File = layout.codeCacheDir.apply { mkdirs() }

    override fun getNoBackupFilesDir(): File = layout.noBackupDir.apply { mkdirs() }

    override fun getDir(name: String?, mode: Int): File {
        val safeName = (name ?: "default").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(layout.internalDataDir, "app_$safeName").apply { mkdirs() }
    }

    override fun getExternalFilesDir(type: String?): File {
        val base = File(layout.externalSlotDir, "files")
        val target = if (type.isNullOrBlank()) base else File(base, type)
        return target.apply { mkdirs() }
    }

    override fun getExternalCacheDir(): File =
        File(layout.externalSlotDir, "cache").apply { mkdirs() }

    override fun getObbDir(): File = layout.obbDir.apply { mkdirs() }

    override fun getFileStreamPath(name: String?): File {
        val safeName = requireNotNull(name).replace("/", "_")
        return File(getFilesDir(), safeName)
    }

    override fun openFileInput(name: String?): FileInputStream {
        return FileInputStream(getFileStreamPath(name))
    }

    override fun openFileOutput(name: String?, mode: Int): FileOutputStream {
        val file = getFileStreamPath(name)
        file.parentFile?.mkdirs()
        val append = (mode and MODE_APPEND) != 0
        return FileOutputStream(file, append)
    }

    override fun deleteFile(name: String?): Boolean {
        return getFileStreamPath(name).delete()
    }

    override fun fileList(): Array<String> {
        return getFilesDir().list() ?: emptyArray()
    }

    override fun getDatabasePath(name: String?): File {
        val raw = requireNotNull(name)
        val file = if (raw.startsWith("/")) File(raw) else File(layout.databasesDir, raw)
        file.parentFile?.mkdirs()
        return file
    }

    override fun databaseList(): Array<String> {
        return layout.databasesDir.list() ?: emptyArray()
    }

    override fun deleteDatabase(name: String?): Boolean {
        return SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    }

    override fun openOrCreateDatabase(
        name: String?,
        mode: Int,
        factory: SQLiteDatabase.CursorFactory?
    ): SQLiteDatabase {
        return openOrCreateDatabase(name, mode, factory, null)
    }

    override fun openOrCreateDatabase(
        name: String?,
        mode: Int,
        factory: SQLiteDatabase.CursorFactory?,
        errorHandler: DatabaseErrorHandler?
    ): SQLiteDatabase {
        val dbFile = getDatabasePath(name)
        return SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            factory,
            SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE,
            errorHandler
        )
    }

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
        val safeName = (name ?: "default").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return prefsCache.getOrPut(safeName) {
            layout.sharedPrefsDir.mkdirs()
            SlotSharedPreferences(File(layout.sharedPrefsDir, "$safeName.xml"))
        }
    }

    override fun deleteSharedPreferences(name: String?): Boolean {
        val safeName = (name ?: "default").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        prefsCache.remove(safeName)
        return File(layout.sharedPrefsDir, "$safeName.xml").delete()
    }

    override fun getClassLoader(): ClassLoader = guestClassLoader ?: hostBase.classLoader

    override fun getResources(): Resources = guestResources ?: hostBase.resources

    override fun getAssets(): AssetManager = (guestResources ?: hostBase.resources).assets

    override fun getTheme(): Resources.Theme {
        if (guestTheme == null) {
            val res = resources
            guestTheme = res.newTheme().apply {
                val appThemeRes = guestAppInfo?.theme ?: 0
                if (appThemeRes != 0) {
                    applyStyle(appThemeRes, true)
                }
            }
        }
        return guestTheme!!
    }

    override fun getApplicationInfo(): ApplicationInfo = guestAppInfo ?: hostBase.applicationInfo

    override fun getPackageCodePath(): String =
        guestAppInfo?.sourceDir ?: hostBase.packageCodePath

    override fun getPackageResourcePath(): String =
        guestAppInfo?.publicSourceDir ?: hostBase.packageResourcePath

    override fun createContextForSplit(splitName: String?): Context {
        // Keep everything pinned to this isolated slot context
        return this
    }

    override fun createDeviceProtectedStorageContext(): Context {
        return this
    }
}
