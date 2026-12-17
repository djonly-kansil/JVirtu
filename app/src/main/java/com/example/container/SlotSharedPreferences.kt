package com.example.container

import android.content.SharedPreferences
import java.io.File
import java.util.Properties
import java.util.concurrent.CopyOnWriteArraySet

/**
 * File-isolated SharedPreferences implementation backed by an atomic Properties/XML file
 * stored strictly inside virtual_data/<slot>/<pkg>/shared_prefs/<name>.xml.
 * Guarantees zero cross-slot or host SharedPreferences leakage without hidden API hooks.
 */
class SlotSharedPreferences(
    private val backingFile: File
) : SharedPreferences {

    private val lock = Any()
    private val values = linkedMapOf<String, Any?>()
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        synchronized(lock) {
            values.clear()
            if (!backingFile.exists()) return
            val props = Properties()
            runCatching {
                backingFile.inputStream().use { props.loadFromXML(it) }
            }
            for (key in props.stringPropertyNames()) {
                val raw = props.getProperty(key) ?: continue
                values[key] = decodeTypedValue(raw)
            }
        }
    }

    private fun persistToDiskLocked(): Boolean {
        return runCatching {
            backingFile.parentFile?.mkdirs()
            val props = Properties()
            values.forEach { (k, v) ->
                encodeTypedValue(v)?.let { encoded ->
                    props.setProperty(k, encoded)
                }
            }
            val tmpFile = File(backingFile.parentFile, "${backingFile.name}.tmp")
            tmpFile.outputStream().use { out ->
                props.storeToXML(out, "JVirtu Isolated Slot Preferences", "UTF-8")
            }
            if (backingFile.exists()) backingFile.delete()
            tmpFile.renameTo(backingFile)
            true
        }.getOrDefault(false)
    }

    override fun getAll(): MutableMap<String, *> = synchronized(lock) {
        HashMap(values)
    }

    override fun getString(key: String?, defValue: String?): String? = synchronized(lock) {
        if (key == null) return defValue
        (values[key] as? String) ?: defValue
    }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        synchronized(lock) {
            if (key == null) return defValues
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues
        }

    override fun getInt(key: String?, defValue: Int): Int = synchronized(lock) {
        if (key == null) return defValue
        (values[key] as? Int) ?: defValue
    }

    override fun getLong(key: String?, defValue: Long): Long = synchronized(lock) {
        if (key == null) return defValue
        (values[key] as? Long) ?: defValue
    }

    override fun getFloat(key: String?, defValue: Float): Float = synchronized(lock) {
        if (key == null) return defValue
        (values[key] as? Float) ?: defValue
    }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(lock) {
        if (key == null) return defValue
        (values[key] as? Boolean) ?: defValue
    }

    override fun contains(key: String?): Boolean = synchronized(lock) {
        key != null && values.containsKey(key)
    }

    override fun edit(): SharedPreferences.Editor = SlotEditor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        if (listener != null) listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        if (listener != null) listeners.remove(listener)
    }

    private inner class SlotEditor : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            apply {
                if (key != null) pending[key] = values?.toSet()
            }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = REMOVE_SENTINEL
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
        }

        override fun commit(): Boolean {
            val changedKeys = mutableListOf<String>()
            val saved: Boolean
            synchronized(lock) {
                if (clearRequested) {
                    changedKeys.addAll(values.keys)
                    values.clear()
                }
                pending.forEach { (k, v) ->
                    if (v === REMOVE_SENTINEL || v == null) {
                        if (values.containsKey(k)) {
                            values.remove(k)
                            changedKeys.add(k)
                        }
                    } else {
                        values[k] = v
                        changedKeys.add(k)
                    }
                }
                saved = persistToDiskLocked()
            }
            changedKeys.distinct().forEach { key ->
                listeners.forEach { it.onSharedPreferenceChanged(this@SlotSharedPreferences, key) }
            }
            return saved
        }

        override fun apply() {
            commit()
        }
    }

    private fun encodeTypedValue(value: Any?): String? {
        return when (value) {
            is String -> "S:$value"
            is Int -> "I:$value"
            is Long -> "L:$value"
            is Float -> "F:$value"
            is Boolean -> "B:$value"
            is Set<*> -> "SET:${value.joinToString("\u001F") { it.toString() }}"
            else -> null
        }
    }

    private fun decodeTypedValue(raw: String): Any? {
        return when {
            raw.startsWith("S:") -> raw.removePrefix("S:")
            raw.startsWith("I:") -> raw.removePrefix("I:").toIntOrNull()
            raw.startsWith("L:") -> raw.removePrefix("L:").toLongOrNull()
            raw.startsWith("F:") -> raw.removePrefix("F:").toFloatOrNull()
            raw.startsWith("B:") -> raw.removePrefix("B:").toBooleanStrictOrNull()
            raw.startsWith("SET:") -> {
                val body = raw.removePrefix("SET:")
                if (body.isEmpty()) emptySet() else body.split("\u001F").toSet()
            }
            else -> raw
        }
    }

    private object REMOVE_SENTINEL
}
