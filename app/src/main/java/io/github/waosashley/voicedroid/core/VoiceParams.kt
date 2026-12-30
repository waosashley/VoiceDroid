package io.github.waosashley.voicedroid.core

/**
 * Every knob of the voice engine. The order is shared with `Param` in voice_engine.h and with the
 * share-code format, so new ones go at the end.
 */
enum class Param(val min: Float, val max: Float, val neutral: Float) {
    PITCH(-24f, 24f, 0f),
    FORMANT(0.6f, 1.8f, 1f),
    ROBOT_HZ(0f, 400f, 0f),
    AUTOTUNE(0f, 1f, 0f),
    WHISPER(0f, 1f, 0f),
    VIBRATO_DEPTH(0f, 4f, 0f),
    VIBRATO_RATE(0.1f, 12f, 5f),
    LAYER_MIX(0f, 1f, 0f),
    LAYER_PITCH(-24f, 24f, 0f),
    LAYER_FORMANT(0.6f, 1.8f, 1f),
    BASS(-18f, 18f, 0f),
    MID(-18f, 18f, 0f),
    TREBLE(-18f, 18f, 0f),
    LOW_CUT(0f, 2000f, 0f),
    HIGH_CUT(0f, 12000f, 0f),
    DRIVE(0f, 1f, 0f),
    CRUSH(0f, 1f, 0f),
    RING_HZ(0f, 2000f, 0f),
    RING_MIX(0f, 1f, 0f),
    TREMOLO_RATE(0.1f, 20f, 5f),
    TREMOLO_DEPTH(0f, 1f, 0f),
    CHORUS(0f, 1f, 0f),
    ECHO_MS(20f, 800f, 250f),
    ECHO_FEEDBACK(0f, 0.85f, 0.3f),
    ECHO_MIX(0f, 1f, 0f),
    REVERB_SIZE(0f, 1f, 0.5f),
    REVERB_MIX(0f, 1f, 0f),
    NOISE(0f, 1f, 0f),
    GAIN(-24f, 18f, 0f),
    GATE(0f, 1f, 0f);

    fun clamp(v: Float) = if (v.isNaN() || v.isInfinite()) neutral else v.coerceIn(min, max)
}

/** Immutable set of values, one per [Param]. */
class VoiceParams private constructor(private val v: FloatArray) {
    operator fun get(p: Param) = v[p.ordinal]
    fun with(p: Param, value: Float) = VoiceParams(v.copyOf().also { it[p.ordinal] = p.clamp(value) })
    fun toArray(): FloatArray = v.copyOf()
    override fun equals(other: Any?) = other is VoiceParams && v.contentEquals(other.v)
    override fun hashCode() = v.contentHashCode()

    companion object {
        val NEUTRAL = VoiceParams(FloatArray(Param.entries.size) { Param.entries[it].neutral })

        /** Tolerates arrays from older or newer versions: missing values are neutral. */
        fun of(values: List<Float>) = VoiceParams(
            FloatArray(Param.entries.size) { i -> Param.entries[i].let { p -> values.getOrNull(i)?.let(p::clamp) ?: p.neutral } }
        )

        fun of(vararg values: Pair<Param, Number>) =
            values.fold(NEUTRAL) { acc, (p, n) -> acc.with(p, n.toFloat()) }
    }
}
