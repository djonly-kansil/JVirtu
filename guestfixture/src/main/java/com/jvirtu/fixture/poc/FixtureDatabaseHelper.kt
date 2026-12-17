package com.jvirtu.fixture.poc

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class FixtureDatabaseHelper(context: Context) :
  SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS $TABLE_ENTRIES (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        note TEXT NOT NULL,
        created_at INTEGER NOT NULL
      )
      """.trimIndent()
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    db.execSQL("DROP TABLE IF EXISTS $TABLE_ENTRIES")
    onCreate(db)
  }

  fun insertNote(note: String): Long {
    val values =
      ContentValues().apply {
        put("note", note)
        put("created_at", System.currentTimeMillis())
      }
    return writableDatabase.insert(TABLE_ENTRIES, null, values)
  }

  fun readSummary(): Pair<Int, String> {
    val db = readableDatabase
    val countCursor = db.rawQuery("SELECT COUNT(*) FROM $TABLE_ENTRIES", null)
    val count =
      countCursor.use { cursor ->
        if (cursor.moveToFirst()) cursor.getInt(0) else 0
      }
    val latestCursor =
      db.rawQuery("SELECT id, note FROM $TABLE_ENTRIES ORDER BY id DESC LIMIT 1", null)
    val latest =
      latestCursor.use { cursor ->
        if (cursor.moveToFirst()) "#${cursor.getInt(0)}: ${cursor.getString(1)}" else "(empty)"
      }
    return count to latest
  }

  companion object {
    const val DB_NAME = "fixture.db"
    const val DB_VERSION = 1
    const val TABLE_ENTRIES = "entries"
  }
}
