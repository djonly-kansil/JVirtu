package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.jvirtuDataStore: DataStore<Preferences> by preferencesDataStore(name = "jvirtu_prefs")

class SpacePreferences(private val context: Context) {
    private val activeSpaceIdKey = longPreferencesKey("active_space_id")

    val activeSpaceIdFlow: Flow<Long?> = context.jvirtuDataStore.data.map { prefs ->
        prefs[activeSpaceIdKey]
    }

    suspend fun setActiveSpaceId(spaceId: Long) {
        context.jvirtuDataStore.edit { prefs ->
            prefs[activeSpaceIdKey] = spaceId
        }
    }
}
