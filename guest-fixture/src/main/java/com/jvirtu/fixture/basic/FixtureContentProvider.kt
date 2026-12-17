package com.jvirtu.fixture.basic

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

class FixtureContentProvider : ContentProvider() {
  private var dbHelper: FixtureDbHelper? = null

  override fun onCreate(): Boolean {
    val ctx = context ?: return false
    dbHelper = FixtureDbHelper(ctx)
    return true
  }

  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor? = dbHelper?.queryAllCursor()

  override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.com.jvirtu.fixture.items"

  override fun insert(uri: Uri, values: ContentValues?): Uri? {
    val k = values?.getAsString("note_key") ?: "provider"
    val v = values?.getAsString("note_val") ?: "inserted"
    val id = dbHelper?.insertNote(k, v) ?: return null
    return ContentUris.withAppendedId(uri, id)
  }

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int = 0
}
