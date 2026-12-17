package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.PerformanceMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.hostSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "jvirtu_host_settings",
)

data class HostSettingsState(
  val performanceMode: PerformanceMode = PerformanceMode.BALANCED,
  val dynamicAccentEnabled: Boolean = false,
  val verboseRuntimeLogging: Boolean = true,
  val maxActiveInstancesCap: Int = 2,
)

class HostSettingsRepository(private val context: Context) {
  val settingsFlow: Flow<HostSettingsState> = context.hostSettingsDataStore.data.map { prefs ->
    val modeName = prefs[KEY_PERFORMANCE_MODE] ?: PerformanceMode.BALANCED.name
    val mode = PerformanceMode.entries.firstOrNull { it.name == modeName } ?: PerformanceMode.BALANCED
    HostSettingsState(
      performanceMode = mode,
      dynamicAccentEnabled = prefs[KEY_DYNAMIC_ACCENT] ?: false,
      verboseRuntimeLogging = prefs[KEY_VERBOSE_LOGGING] ?: true,
      maxActiveInstancesCap = (prefs[KEY_MAX_ACTIVE_CAP] ?: 2).coerceIn(1, 4),
    )
  }

  suspend fun setPerformanceMode(mode: PerformanceMode) {
    context.hostSettingsDataStore.edit { it[KEY_PERFORMANCE_MODE] = mode.name }
  }

  suspend fun setDynamicAccentEnabled(enabled: Boolean) {
    context.hostSettingsDataStore.edit { it[KEY_DYNAMIC_ACCENT] = enabled }
  }

  suspend fun setVerboseRuntimeLogging(enabled: Boolean) {
    context.hostSettingsDataStore.edit { it[KEY_VERBOSE_LOGGING] = enabled }
  }

  suspend fun setMaxActiveInstancesCap(cap: Int) {
    context.hostSettingsDataStore.edit { it[KEY_MAX_ACTIVE_CAP] = cap.coerceIn(1, 4) }
  }

  private companion object {
    val KEY_PERFORMANCE_MODE = stringPreferencesKey("performance_mode")
    val KEY_DYNAMIC_ACCENT = booleanPreferencesKey("dynamic_accent_enabled")
    val KEY_VERBOSE_LOGGING = booleanPreferencesKey("verbose_runtime_logging")
    val KEY_MAX_ACTIVE_CAP = intPreferencesKey("max_active_instances_cap")
  }
}
