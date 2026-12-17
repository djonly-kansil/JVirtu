package com.example.storage

import android.content.SharedPreferences
import org.w3c.dom.Element
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Isolated SharedPreferences backed directly by an XML file inside a Guest instance directory.
 * Avoids Host shared_prefs namespace collision without requiring any hidden APIs.
 */
class VirtualSharedPreferences(private val file: File) : SharedPreferences {

  private val lock = Any()
  private val data = ConcurrentHashMap<String, Any?>()
  private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

  init {
    loadFromDisk()
  }

  override fun getAll(): MutableMap<String, *> = synchronized(lock) { HashMap(data) }

  override fun getString(key: String?, defValue: String?): String? =
    synchronized(lock) { (data[key] as? String) ?: defValue }

  @Suppress("UNCHECKED_CAST")
  override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
    synchronized(lock) {
      val existing = data[key] as? Set<String>
      existing?.toMutableSet() ?: defValues
    }

  override fun getInt(key: String?, defValue: Int): Int =
    synchronized(lock) { (data[key] as? Int) ?: defValue }

  override fun getLong(key: String?, defValue: Long): Long =
    synchronized(lock) { (data[key] as? Long) ?: defValue }

  override fun getFloat(key: String?, defValue: Float): Float =
    synchronized(lock) { (data[key] as? Float) ?: defValue }

  override fun getBoolean(key: String?, defValue: Boolean): Boolean =
    synchronized(lock) { (data[key] as? Boolean) ?: defValue }

  override fun contains(key: String?): Boolean = synchronized(lock) { key != null && data.containsKey(key) }

  override fun edit(): SharedPreferences.Editor = VirtualEditor()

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

  private fun loadFromDisk() {
    synchronized(lock) {
      if (!file.exists()) return
      runCatching {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = doc.documentElement ?: return
        val children = root.childNodes
        for (i in 0 until children.length) {
          val node = children.item(i) as? Element ?: continue
          val name = node.getAttribute("name").takeIf { it.isNotEmpty() } ?: continue
          when (node.tagName) {
            "string" -> data[name] = node.textContent ?: ""
            "int" -> node.getAttribute("value").toIntOrNull()?.let { data[name] = it }
            "long" -> node.getAttribute("value").toLongOrNull()?.let { data[name] = it }
            "float" -> node.getAttribute("value").toFloatOrNull()?.let { data[name] = it }
            "boolean" -> node.getAttribute("value").toBooleanStrictOrNull()?.let { data[name] = it }
            "set" -> {
              val set = mutableSetOf<String>()
              val items = node.childNodes
              for (j in 0 until items.length) {
                val item = items.item(j) as? Element ?: continue
                if (item.tagName == "string") {
                  set.add(item.textContent ?: "")
                }
              }
              data[name] = set
            }
          }
        }
      }
    }
  }

  private fun persistAtomicLocked(): Boolean {
    return runCatching {
      file.parentFile?.mkdirs()
      val tempFile = File(file.parentFile, "${file.name}.tmp")
      val xml =
        buildString {
          appendLine("""<?xml version="1.0" encoding="utf-8" standalone="yes"?>""")
          appendLine("<map>")
          for ((k, v) in data) {
            val escapedKey = escapeXml(k)
            when (v) {
              is String -> appendLine("""  <string name="$escapedKey">${escapeXml(v)}</string>""")
              is Int -> appendLine("""  <int name="$escapedKey" value="$v" />""")
              is Long -> appendLine("""  <long name="$escapedKey" value="$v" />""")
              is Float -> appendLine("""  <float name="$escapedKey" value="$v" />""")
              is Boolean -> appendLine("""  <boolean name="$escapedKey" value="$v" />""")
              is Set<*> -> {
                appendLine("""  <set name="$escapedKey">""")
                v.filterIsInstance<String>().forEach { item ->
                  appendLine("""    <string>${escapeXml(item)}</string>""")
                }
                appendLine("  </set>")
              }
            }
          }
          appendLine("</map>")
        }
      FileOutputStream(tempFile).use { fos ->
        fos.write(xml.toByteArray(Charsets.UTF_8))
        fos.fd.sync()
      }
      if (file.exists()) file.delete()
      tempFile.renameTo(file)
    }.getOrDefault(false)
  }

  private fun escapeXml(raw: String): String =
    buildString(raw.length) {
      raw.forEach { ch ->
        when (ch) {
          '&' -> append("&amp;")
          '<' -> append("&lt;")
          '>' -> append("&gt;")
          '"' -> append("&quot;")
          '\'' -> append("&apos;")
          else -> append(ch)
        }
      }
    }

  private inner class VirtualEditor : SharedPreferences.Editor {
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
      val ok =
        synchronized(lock) {
          if (clearRequested) {
            changedKeys.addAll(data.keys)
            data.clear()
          }
          for ((k, v) in pending) {
            if (v === REMOVE_SENTINEL || v == null) {
              if (data.remove(k) != null) changedKeys.add(k)
            } else {
              data[k] = v
              changedKeys.add(k)
            }
          }
          persistAtomicLocked()
        }
      changedKeys.distinct().forEach { key ->
        listeners.forEach { it.onSharedPreferenceChanged(this@VirtualSharedPreferences, key) }
      }
      return ok
    }

    override fun apply() {
      commit()
    }
  }

  companion object {
    private val REMOVE_SENTINEL = Any()
  }
}
