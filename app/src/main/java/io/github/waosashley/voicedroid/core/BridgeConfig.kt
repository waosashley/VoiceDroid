package io.github.waosashley.voicedroid.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the app tells the hooked processes: which sound each of them should make. Already resolved to
 * plain numbers, so the hook side knows nothing about names, presets or the user's own voice.
 */
class BridgeConfig(
    val enabled: Boolean,
    val default: VoiceParams?,
    /** Exceptions per package. A null value means "leave this app's microphone alone". */
    val perApp: Map<String, VoiceParams?> = emptyMap(),
) {
    fun forPackage(pkg: String): VoiceParams? = when {
        !enabled -> null
        perApp.containsKey(pkg) -> perApp[pkg]
        else -> default
    }

    fun toJson(): String = JSONObject()
        .put("on", enabled)
        .put("voice", encode(default))
        .put("apps", JSONObject().also { o -> perApp.forEach { (k, v) -> o.put(k, encode(v)) } })
        .toString()

    companion object {
        const val PREFS = "bridge"
        const val KEY = "config"
        const val ACTION_SYNC = "io.github.waosashley.voicedroid.SYNC"
        /** Plays [EXTRA_SOUND] over the microphone, or stops if there is none. */
        const val ACTION_SOUND = "io.github.waosashley.voicedroid.SOUND"
        const val EXTRA_SOUND = "sound"
        const val EXTRA_GAIN = "gain"
        fun isSoundId(id: String) = Regex("[a-z0-9]{1,32}").matches(id)
        fun soundFile(id: String) = "sound_$id.pcm"
        const val PERMISSION = "io.github.waosashley.voicedroid.permission.CONTROL"
        const val EXTRA_REPLY = "reply"

        val OFF = BridgeConfig(false, null)

        fun parse(json: String?): BridgeConfig = runCatching {
            val o = JSONObject(json ?: return OFF)
            val apps = o.optJSONObject("apps") ?: JSONObject()
            BridgeConfig(o.optBoolean("on"), decode(o.opt("voice")), apps.keys().asSequence().associateWith { decode(apps.opt(it)) })
        }.getOrDefault(OFF)

        private fun encode(p: VoiceParams?): Any =
            p?.let { JSONArray().also { a -> it.toArray().forEach { v -> a.put(v.toString().toDouble()) } } } ?: false

        private fun decode(a: Any?): VoiceParams? =
            (a as? JSONArray)?.let { arr -> VoiceParams.of(List(arr.length()) { arr.optDouble(it, Double.NaN).toFloat() }) }
    }
}
