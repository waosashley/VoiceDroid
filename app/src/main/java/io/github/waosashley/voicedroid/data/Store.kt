package io.github.waosashley.voicedroid.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import io.github.waosashley.voicedroid.core.BridgeConfig
import io.github.waosashley.voicedroid.core.Presets
import io.github.waosashley.voicedroid.core.Speaker
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.system.StatusReceiver
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

data class AppStatus(val hooks: Int, val frames: Long, val seenAt: Long, val recorders: Int = 0)

/** The user's settings. Main thread only; writing the bridge file happens in the background. */
class Store private constructor(private val context: Context) {
    private val prefs: SettingsFile = SettingsFile.open(context)
    private val io = Executors.newSingleThreadExecutor()

    val presets: List<Voice> = Presets.all.map { it.toVoice(context) }
    var custom by mutableStateOf(readCustom()); private set
    var enabled by mutableStateOf(prefs.getBoolean("enabled", false)); private set
    var currentId by mutableStateOf(prefs.getString("voice", null) ?: "robot"); private set
    var favorites by mutableStateOf(prefs.getStringSet("favorites", null).orEmpty().toSet()); private set
    /** package -> voice id, or [ORIGINAL] */
    var appVoices by mutableStateOf(readMap()); private set
    var speaker by mutableStateOf(prefs.getFloat("pitch", 0f).takeIf { it > 0 }?.let(::Speaker)); private set
    var rootAllowed by mutableStateOf(prefs.getBoolean("root", false)); private set
    val status = mutableStateMapOf<String, AppStatus>()

    val voices get() = custom + presets
    fun find(id: String) = voices.firstOrNull { it.id == id }
    val current get() = find(currentId) ?: presets.first()
    fun params(v: Voice) = v.paramsFor(speaker ?: Speaker.DEFAULT)

    fun turn(on: Boolean) { enabled = on; save { putBoolean("enabled", on) } }

    fun select(id: String) { currentId = id; save { putString("voice", id) } }

    fun toggleFavorite(id: String) {
        favorites = if (id in favorites) favorites - id else favorites + id
        prefs.edit { putStringSet("favorites", favorites) }
    }

    fun setAppVoice(pkg: String, voiceId: String?) {
        appVoices = if (voiceId == null) appVoices - pkg else appVoices + (pkg to voiceId)
        save { putString("apps", JSONObject(appVoices).toString()) }
    }

    fun setSpeaker(hz: Float) { speaker = Speaker(hz); save { putFloat("pitch", hz) } }

    fun rememberRoot(v: Boolean) { rootAllowed = v; prefs.edit { putBoolean("root", v) } }

    fun newId() = Voice.CUSTOM_PREFIX + UUID.randomUUID().toString().take(12)

    fun saveVoice(v: Voice) {
        custom = if (custom.any { it.id == v.id }) custom.map { if (it.id == v.id) v else it } else listOf(v) + custom
        writeCustom()
    }

    fun deleteVoice(id: String) {
        custom = custom.filterNot { it.id == id }
        appVoices = appVoices.filterValues { it != id }
        favorites = favorites - id
        if (currentId == id) currentId = presets.first().id
        prefs.edit {
            putString("voice", currentId); putStringSet("favorites", favorites); putString("apps", JSONObject(appVoices).toString())
        }
        writeCustom()
    }

    fun onStatus(pkg: String, process: String, hooks: Int, frames: Long, recorders: Int) {
        status["$pkg|$process"] = AppStatus(hooks, frames, System.currentTimeMillis(), recorders)
    }
    fun statusOf(pkg: String) = status.filterKeys { it.substringBefore('|') == pkg }.values
        .takeIf { it.isNotEmpty() }?.let { l -> AppStatus(l.fold(0) { a, s -> a or s.hooks }, l.sumOf { it.frames }, l.maxOf { it.seenAt }, l.sumOf { it.recorders }) }

    /** Writes the file the hooked apps read, then tells them to look at it. */
    fun publish() {
        val config = BridgeConfig(
            enabled, params(current),
            appVoices.mapValues { (_, id) -> if (id == ORIGINAL) null else params(find(id) ?: current) },
        ).toJson()
        io.execute {
            bridge().edit(commit = true) { putString(BridgeConfig.KEY, config) }
            StatusReceiver.sync(context)
        }
    }

    // With "xposedsharedprefs" in the manifest, the framework makes world-readable mean "readable by
    // the apps this module is active in". Without the framework Android refuses, and private will do.
    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    private fun bridge(): SharedPreferences = try {
        context.getSharedPreferences(BridgeConfig.PREFS, Context.MODE_WORLD_READABLE)
    } catch (_: SecurityException) {
        context.getSharedPreferences(BridgeConfig.PREFS, Context.MODE_PRIVATE)
    }

    private fun save(change: SettingsFile.() -> Unit) { prefs.edit { change() }; publish() }

    private fun writeCustom() = save { putString("custom", JSONArray().also { a -> custom.forEach { a.put(it.toJson()) } }.toString()) }

    private fun readCustom(): List<Voice> = runCatching {
        val a = JSONArray(prefs.getString("custom", "[]"))
        List(a.length()) { a.optJSONObject(it)?.let(Voice::fromJson) }.filterNotNull()
    }.getOrDefault(emptyList())

    private fun readMap(): Map<String, String> = runCatching {
        val o = JSONObject(prefs.getString("apps", "{}")!!)
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    companion object {
        const val ORIGINAL = "original"
        @SuppressLint("StaticFieldLeak")   // application context
        private var instance: Store? = null
        fun get(context: Context): Store = context.applicationContext.let { app ->
            instance?.takeIf { it.context === app } ?: Store(app).also { instance = it }
        }
    }
}
