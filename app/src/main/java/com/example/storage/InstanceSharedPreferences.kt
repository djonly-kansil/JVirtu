package com.example.storage

import android.content.SharedPreferences
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.io.StringWriter
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap

/**
 * Isolated per-instance SharedPreferences persisted as XML inside
 * files/virtual/instances/<instanceId>/shared_prefs/<name>.xml.
 *
 * Prevents Android ContextImpl.sSharedPrefsCache from leaking values across
 * instances or into the Host's shared_prefs directory.
 */
class InstanceSharedPreferences(
  private val xmlFile: File,
) : SharedPreferences {

  private val lock = Any()
  private val values = mutableMapOf<String, Any>()
  private val listeners = Collections.newSetFromMap(
    WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, Boolean>(),
  )

  init {
    loadFromDisk()
  }

  override fun getAll(): MutableMap<String, *> = synchronized(lock) {
    values.toMutableMap()
  }

  override fun getString(key: String?, defValue: String?): String? = synchronized(lock) {
    if (key == null) defValue else (values[key] as? String) ?: defValue
  }

  @Suppress("UNCHECKED_CAST")
  override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
    synchronized(lock) {
      if (key == null) return defValues
      val set = values[key] as? Set<String>
      set?.toMutableSet() ?: defValues
    }

  override fun getInt(key: String?, defValue: Int): Int = synchronized(lock) {
    if (key == null) defValue else (values[key] as? Int) ?: defValue
  }

  override fun getLong(key: String?, defValue: Long): Long = synchronized(lock) {
    if (key == null) defValue else (values[key] as? Long) ?: defValue
  }

  override fun getFloat(key: String?, defValue: Float): Float = synchronized(lock) {
    if (key == null) defValue else (values[key] as? Float) ?: defValue
  }

  override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(lock) {
    if (key == null) defValue else (values[key] as? Boolean) ?: defValue
  }

  override fun contains(key: String?): Boolean = synchronized(lock) {
    key != null && values.containsKey(key)
  }

  override fun edit(): SharedPreferences.Editor = EditorImpl()

  override fun registerOnSharedPreferenceChangeListener(
    listener: SharedPreferences.OnSharedPreferenceChangeListener?,
  ) {
    if (listener == null) return
    synchronized(lock) { listeners.add(listener) }
  }

  override fun unregisterOnSharedPreferenceChangeListener(
    listener: SharedPreferences.OnSharedPreferenceChangeListener?,
  ) {
    if (listener == null) return
    synchronized(lock) { listeners.remove(listener) }
  }

  private fun loadFromDisk() {
    if (!xmlFile.exists() || xmlFile.length() == 0L) return
    synchronized(lock) {
      runCatching {
        FileInputStream(xmlFile).use { fis ->
          val parser = Xml.newPullParser()
          parser.setInput(fis, "UTF-8")
          var eventType = parser.eventType
          while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
              val tag = parser.name
              val key = parser.getAttributeValue(null, "name")
              if (key != null) {
                when (tag) {
                  "string" -> values[key] = parser.nextText()
                  "int" -> parser.getAttributeValue(null, "value")?.toIntOrNull()?.let { values[key] = it }
                  "long" -> parser.getAttributeValue(null, "value")?.toLongOrNull()?.let { values[key] = it }
                  "float" -> parser.getAttributeValue(null, "value")?.toFloatOrNull()?.let { values[key] = it }
                  "boolean" -> parser.getAttributeValue(null, "value")?.toBooleanStrictOrNull()?.let { values[key] = it }
                  "set" -> {
                    val items = mutableSetOf<String>()
                    var inner = parser.next()
                    while (!(inner == XmlPullParser.END_TAG && parser.name == "set") &&
                      inner != XmlPullParser.END_DOCUMENT
                    ) {
                      if (inner == XmlPullParser.START_TAG && parser.name == "string") {
                        items += parser.nextText()
                      }
                      inner = parser.next()
                    }
                    values[key] = items
                  }
                }
              }
            }
            eventType = parser.next()
          }
        }
      }
    }
  }

  private fun writeToDisk(snapshot: Map<String, Any>): Boolean {
    return runCatching {
      xmlFile.parentFile?.mkdirs()
      val sw = StringWriter()
      val serializer = Xml.newSerializer()
      serializer.setOutput(sw)
      serializer.startDocument("UTF-8", true)
      serializer.startTag(null, "map")
      for ((k, v) in snapshot) {
        when (v) {
          is String -> {
            serializer.startTag(null, "string")
            serializer.attribute(null, "name", k)
            serializer.text(v)
            serializer.endTag(null, "string")
          }
          is Int -> {
            serializer.startTag(null, "int")
            serializer.attribute(null, "name", k)
            serializer.attribute(null, "value", v.toString())
            serializer.endTag(null, "int")
          }
          is Long -> {
            serializer.startTag(null, "long")
            serializer.attribute(null, "name", k)
            serializer.attribute(null, "value", v.toString())
            serializer.endTag(null, "long")
          }
          is Float -> {
            serializer.startTag(null, "float")
            serializer.attribute(null, "name", k)
            serializer.attribute(null, "value", v.toString())
            serializer.endTag(null, "float")
          }
          is Boolean -> {
            serializer.startTag(null, "boolean")
            serializer.attribute(null, "name", k)
            serializer.attribute(null, "value", v.toString())
            serializer.endTag(null, "boolean")
          }
          is Set<*> -> {
            serializer.startTag(null, "set")
            serializer.attribute(null, "name", k)
            v.filterIsInstance<String>().forEach { entry ->
              serializer.startTag(null, "string")
              serializer.text(entry)
              serializer.endTag(null, "string")
            }
            serializer.endTag(null, "set")
          }
        }
      }
      serializer.endTag(null, "map")
      serializer.endDocument()

      val tmp = File(xmlFile.parentFile, ".tmp_${xmlFile.name}_${UUID.randomUUID()}")
      tmp.writeText(sw.toString(), Charsets.UTF_8)
      if (!tmp.renameTo(xmlFile)) {
        tmp.copyTo(xmlFile, overwrite = true)
        tmp.delete()
      }
      true
    }.getOrDefault(false)
  }

  private inner class EditorImpl : SharedPreferences.Editor {
    private val pending = mutableMapOf<String, Any?>()
    private var clearRequested = false

    override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
      if (key != null) pending[key] = value
    }

    override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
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
      if (key != null) pending[key] = null
    }

    override fun clear(): SharedPreferences.Editor = apply {
      clearRequested = true
    }

    override fun commit(): Boolean {
      val (changedKeys, snapshot, activeListeners) = applyToMemory()
      val ok = writeToDisk(snapshot)
      notifyListeners(changedKeys, activeListeners)
      return ok
    }

    override fun apply() {
      val (changedKeys, snapshot, activeListeners) = applyToMemory()
      writeToDisk(snapshot)
      notifyListeners(changedKeys, activeListeners)
    }

    private fun applyToMemory(): Triple<List<String>, Map<String, Any>, List<SharedPreferences.OnSharedPreferenceChangeListener>> =
      synchronized(lock) {
        val changed = mutableListOf<String>()
        if (clearRequested) {
          changed.addAll(values.keys)
          values.clear()
        }
        for ((k, v) in pending) {
          if (v == null) {
            if (values.remove(k) != null && !changed.contains(k)) changed += k
          } else {
            val prev = values[k]
            if (prev != v) {
              values[k] = v
              if (!changed.contains(k)) changed += k
            }
          }
        }
        Triple(changed, values.toMap(), listeners.toList())
      }

    private fun notifyListeners(
      keys: List<String>,
      activeListeners: List<SharedPreferences.OnSharedPreferenceChangeListener>,
    ) {
      for (listener in activeListeners) {
        for (k in keys) {
          listener.onSharedPreferenceChanged(this@InstanceSharedPreferences, k)
        }
      }
    }
  }
}
