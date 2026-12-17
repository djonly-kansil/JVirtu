package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ClonedAppEntity::class,
        IsolationLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class JVirtuDatabase : RoomDatabase() {
    abstract fun cloneDao(): CloneDao

    companion object {
        @Volatile
        private var INSTANCE: JVirtuDatabase? = null

        fun getInstance(context: Context): JVirtuDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    JVirtuDatabase::class.java,
                    "jvirtu_vault.db"
                )
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
