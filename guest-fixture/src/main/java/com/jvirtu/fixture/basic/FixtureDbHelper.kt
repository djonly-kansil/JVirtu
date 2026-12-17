package com.jvirtu.fixture.basic

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class FixtureDbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS fixture_notes (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        note_key TEXT NOT NULL,
        note_val TEXT NOT NULL,
        created_at INTEGER NOT NULL
      )
      """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

  fun insertNote(key: String, value: String): Long {
    val cv = ContentValues().apply {
      put("note_key", key)
      put("note_val", value)
      put("created_at", System.currentTimeMillis())
    }
    return writableDatabase.insert("fixture_notes", null, cv)
  }

  fun queryAllCursor(): Cursor =
    readableDatabase.query(
      "fixture_notes",
      arrayOf("id", "note_key", "note_val", "created_at"),
      null,
      null,
      null,
      null,
      "id DESC",
    )

  fun readAllSummary(): List<String> {
    val items = mutableListOf<String>()
    queryAllCursor().use { cursor ->
      while (cursor.moveToNext()) {
        val id = cursor.getLong(0)
        val k = cursor.getString(1)
        val v = cursor.getString(2)
        items += "#$id [$k] = $v"
      }
    }
    return items
  }

  companion object {
    const val DB_NAME = "fixture_store.db"
    const val DB_VERSION = 1
  }
}
