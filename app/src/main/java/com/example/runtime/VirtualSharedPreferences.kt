package com.example.runtime

import android.content.SharedPreferences
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.WeakHashMap

/**
 * Genuine file-backed SharedPreferences implementation strictly scoped to:
 * <virtualDataDir>/shared_prefs/<sanitizedName>.xml
 *
 * Prevents cross-device, cross-instance, and host SharedPreferences leakage.
 */
class VirtualSharedPreferences private constructor(
    private val prefsFile: File
) : SharedPreferences {

    private val lock = Any()
    private val map: MutableMap<String, Any?> = linkedMapOf()
    private val listeners = WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, Any>()

    init {
        prefsFile.parentFile?.mkdirs()
        loadFromDisk()
    }

    override fun getAll(): MutableMap<String, *> = synchronized(lock) { HashMap(map) }

    override fun getString(key: String?, defValue: String?): String? =
        synchronized(lock) { (map[key] as? String) ?: defValue }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        synchronized(lock) {
            val existing = map[key] as? Set<String>
            existing?.toMutableSet() ?: defValues
        }

    override fun getInt(key: String?, defValue: Int): Int =
        synchronized(lock) { (map[key] as? Number)?.toInt() ?: defValue }

    override fun getLong(key: String?, defValue: Long): Long =
        synchronized(lock) { (map[key] as? Number)?.toLong() ?: defValue }

    override fun getFloat(key: String?, defValue: Float): Float =
        synchronized(lock) { (map[key] as? Number)?.toFloat() ?: defValue }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        synchronized(lock) { (map[key] as? Boolean) ?: defValue }

    override fun contains(key: String?): Boolean = synchronized(lock) { map.containsKey(key) }

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) {
            synchronized(lock) { listeners[listener] = PRESENT }
        }
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) {
            synchronized(lock) { listeners.remove(listener) }
        }
    }

    private fun loadFromDisk() {
        if (!prefsFile.exists() || prefsFile.length() == 0L) return
        runCatching {
            FileInputStream(prefsFile).use { input ->
                val parser = Xml.newPullParser()
                parser.setInput(input, "UTF-8")
                var event = parser.eventType
                var currentSet: MutableSet<String>? = null
                var currentSetKey: String? = null

                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            val tag = parser.name
                            val nameAttr = parser.getAttributeValue(null, "name")
                            val valAttr = parser.getAttributeValue(null, "value")
                            when (tag) {
                                "string" -> if (nameAttr != null) map[nameAttr] = parser.nextText()
                                "int" -> if (nameAttr != null && valAttr != null) map[nameAttr] = valAttr.toInt()
                                "long" -> if (nameAttr != null && valAttr != null) map[nameAttr] = valAttr.toLong()
                                "float" -> if (nameAttr != null && valAttr != null) map[nameAttr] = valAttr.toFloat()
                                "boolean" -> if (nameAttr != null && valAttr != null) map[nameAttr] = valAttr.toBoolean()
                                "set" -> if (nameAttr != null) {
                                    currentSetKey = nameAttr
                                    currentSet = linkedSetOf()
                                }
                                "item" -> currentSet?.add(parser.nextText())
                            }
                        }
                        XmlPullParser.END_TAG -> {
                            if (parser.name == "set" && currentSetKey != null && currentSet != null) {
                                map[currentSetKey] = currentSet
                                currentSetKey = null
                                currentSet = null
                            }
                        }
                    }
                    event = parser.next()
                }
            }
        }
    }

    private fun writeToDiskLocked(): Boolean {
        return runCatching {
            val temp = File(prefsFile.parentFile, "${prefsFile.name}.tmp")
            FileOutputStream(temp).use { out ->
                val serializer = Xml.newSerializer()
                serializer.setOutput(out, "UTF-8")
                serializer.startDocument("UTF-8", true)
                serializer.startTag(null, "map")
                map.forEach { (k, v) ->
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
                            v.filterIsInstance<String>().forEach { item ->
                                serializer.startTag(null, "item")
                                serializer.text(item)
                                serializer.endTag(null, "item")
                            }
                            serializer.endTag(null, "set")
                        }
                    }
                }
                serializer.endTag(null, "map")
                serializer.endDocument()
            }
            if (prefsFile.exists()) prefsFile.delete()
            temp.renameTo(prefsFile)
        }.getOrDefault(false)
    }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value ?: REMOVE_SENTINEL
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = values?.toSet() ?: REMOVE_SENTINEL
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
            val activeListeners: List<SharedPreferences.OnSharedPreferenceChangeListener>
            val success: Boolean
            synchronized(lock) {
                if (clearRequested) {
                    changedKeys.addAll(map.keys)
                    map.clear()
                    clearRequested = false
                }
                pending.forEach { (k, v) ->
                    if (v === REMOVE_SENTINEL) {
                        if (map.containsKey(k)) {
                            map.remove(k)
                            changedKeys.add(k)
                        }
                    } else {
                        if (map[k] != v) {
                            map[k] = v
                            changedKeys.add(k)
                        }
                    }
                }
                pending.clear()
                success = writeToDiskLocked()
                activeListeners = listeners.keys.toList()
            }
            changedKeys.distinct().forEach { k ->
                activeListeners.forEach { l -> l.onSharedPreferenceChanged(this@VirtualSharedPreferences, k) }
            }
            return success
        }

        override fun apply() {
            commit()
        }
    }

    companion object {
        private val PRESENT = Any()
        private val REMOVE_SENTINEL = Any()
        private val cache = mutableMapOf<String, VirtualSharedPreferences>()

        @Synchronized
        fun get(sharedPrefsDir: File, prefsName: String): VirtualSharedPreferences {
            sharedPrefsDir.mkdirs()
            val safeName = prefsName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
            val target = File(sharedPrefsDir, "$safeName.xml").canonicalFile
            val canonicalDir = sharedPrefsDir.canonicalFile
            require(target.path.startsWith(canonicalDir.path + File.separator)) {
                "Path traversal blocked for SharedPreferences: $prefsName"
            }
            return cache.getOrPut(target.absolutePath) { VirtualSharedPreferences(target) }
        }

        @Synchronized
        fun delete(sharedPrefsDir: File, prefsName: String): Boolean {
            val safeName = prefsName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "default" }
            val target = File(sharedPrefsDir, "$safeName.xml").canonicalFile
            cache.remove(target.absolutePath)
            return !target.exists() || target.delete()
        }

        @Synchronized
        fun clearCache() {
            cache.clear()
        }
    }
}
