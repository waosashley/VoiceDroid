package io.github.waosashley.voicedroid.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.log2

/** What a voice should end up sounding like, regardless of who is talking. */
data class Target(val pitchHz: Float, val tract: Float)

/** How the user talks. [pitchHz] is measured in the app from a short recording. */
data class Speaker(val pitchHz: Float) {
    /** Rough vocal tract scale: adult men 1.0, women about 1.17, children about 1.3. */
    val tract: Float
        get() = when {
            pitchHz < 165f -> 1f
            pitchHz < 260f -> 1.17f
            else -> 1.3f
        }

    companion object {
        val DEFAULT = Speaker(130f)
    }
}

data class Voice(
    val id: String,
    val name: String,
    val emoji: String,
    val params: VoiceParams,
    /** Set on "become a woman / a child / ..." voices: pitch and formant adapt to the speaker. */
    val target: Target? = null,
) {
    val isCustom get() = id.startsWith(CUSTOM_PREFIX)

    fun paramsFor(speaker: Speaker): VoiceParams {
        val t = target ?: return params
        return params
            .with(Param.PITCH, 12f * log2(t.pitchHz / speaker.pitchHz.coerceIn(60f, 500f)))
            .with(Param.FORMANT, t.tract / speaker.tract)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("n", name).put("e", emoji)
        .put("p", JSONArray().also { a -> params.toArray().forEach { v -> a.put(v.toString().toDouble()) } })

    companion object {
        const val CUSTOM_PREFIX = "my_"
        const val MAX_NAME = 24

        fun cleanName(s: String) = s.filterNot { it.isISOControl() }.trim().take(MAX_NAME)
        fun cleanEmoji(s: String) = s.filterNot { it.isISOControl() || it.isWhitespace() }.take(12).ifEmpty { "🎤" }

        fun fromJson(o: JSONObject): Voice? {
            val id = o.optString("id")
            val name = cleanName(o.optString("n"))
            val p = o.optJSONArray("p") ?: return null
            if (id.isEmpty() || name.isEmpty()) return null
            val values = List(minOf(p.length(), 256)) { p.optDouble(it, Double.NaN).toFloat() }
            return Voice(id, name, cleanEmoji(o.optString("e")), VoiceParams.of(values))
        }
    }
}
