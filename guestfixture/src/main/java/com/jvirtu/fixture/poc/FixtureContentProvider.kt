package com.jvirtu.fixture.poc

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

class FixtureContentProvider : ContentProvider() {
  private val items = mutableListOf("seed-provider-row")

  override fun onCreate(): Boolean = true

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    val cursor = MatrixCursor(arrayOf("_id", "value"))
    items.forEachIndexed { idx, value ->
      cursor.addRow(arrayOf<Any?>(idx + 1, value))
    }
    return cursor
  }

  override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.jvirtu.fixture.items"

  override fun insert(uri: Uri, values: ContentValues?): Uri {
    val value = values?.getAsString("value") ?: "item-${items.size + 1}"
    items += value
    return Uri.withAppendedPath(uri, items.size.toString())
  }

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
    val count = items.size
    items.clear()
    return count
  }

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int = 0
}
