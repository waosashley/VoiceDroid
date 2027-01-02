package io.github.waosashley.voicedroid.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The app's own settings, in a private JSON file.
 *
 * Not SharedPreferences on purpose: once the module is active, the framework moves that whole folder
 * to a place the hooked apps can read. Settings would seem to vanish, and would stop being private.
 */
class SettingsFile private constructor(file: File) {
    private val atomic = AtomicFile(file)
    private val json = runCatching { JSONObject(String(atomic.readFully())) }.getOrDefault(JSONObject())

    fun getBoolean(k: String, d: Boolean) = json.optBoolean(k, d)
    fun getFloat(k: String, d: Float) = json.optDouble(k, d.toDouble()).toFloat()
    fun getString(k: String, d: String?): String? = if (json.has(k)) json.optString(k) else d
    fun getStringSet(k: String, d: Set<String>?): Set<String>? =
        json.optJSONArray(k)?.let { a -> List(a.length()) { a.optString(it) }.toSet() } ?: d

    fun putBoolean(k: String, v: Boolean) { json.put(k, v) }
    fun putFloat(k: String, v: Float) { json.put(k, v.toDouble()) }
    fun putString(k: String, v: String) { json.put(k, v) }
    fun putStringSet(k: String, v: Set<String>) { json.put(k, JSONArray(v)) }

    fun edit(change: SettingsFile.() -> Unit) {
        change()
        val out = atomic.startWrite()
        try {
            out.write(json.toString().toByteArray())
            atomic.finishWrite(out)
        } catch (e: java.io.IOException) {
            atomic.failWrite(out)
        }
    }

    companion object {
        fun open(context: Context): SettingsFile {
            val file = File(context.filesDir, "settings.json")
            val isNew = !file.exists()
            val s = SettingsFile(file)
            if (isNew) context.getSharedPreferences("app", Context.MODE_PRIVATE).all.takeIf { it.isNotEmpty() }?.let { old ->
                // Version 1.0 kept them in SharedPreferences.
                s.edit { old.forEach { (k, v) -> if (v is Set<*>) putStringSet(k, v.filterIsInstance<String>().toSet()) else json.put(k, v) } }
                context.getSharedPreferences("app", Context.MODE_PRIVATE).edit().clear().apply()
            }
            return s
        }
    }
}
