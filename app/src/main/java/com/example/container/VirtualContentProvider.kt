package com.example.container

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Process
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Isolated ContentProvider stubs running inside :vproc0..:vproc3.
 * Stores probe records strictly per process slot for real cross-process URI verification.
 */
abstract class BaseVirtualContentProvider : ContentProvider() {

    abstract val procSlot: Int

    private val records = CopyOnWriteArrayList<Triple<Int, String, Int>>()

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cursor = MatrixCursor(arrayOf("virtual_slot", "token", "provider_pid", "proc_slot"))
        records.forEach { (slot, token, pid) ->
            cursor.addRow(arrayOf<Any>(slot, token, pid, procSlot))
        }
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.jvirtu.slot$procSlot"

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val slot = values?.getAsInteger("slot") ?: procSlot
        val token = values?.getAsString("token") ?: "empty"
        records.add(Triple(slot, token, Process.myPid()))
        return Uri.withAppendedPath(uri, records.size.toString())
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val count = records.size
        records.clear()
        return count
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}

class VirtualContentProvider0 : BaseVirtualContentProvider() { override val procSlot: Int = 0 }
class VirtualContentProvider1 : BaseVirtualContentProvider() { override val procSlot: Int = 1 }
class VirtualContentProvider2 : BaseVirtualContentProvider() { override val procSlot: Int = 2 }
class VirtualContentProvider3 : BaseVirtualContentProvider() { override val procSlot: Int = 3 }
