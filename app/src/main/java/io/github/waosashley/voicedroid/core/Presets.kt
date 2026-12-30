package io.github.waosashley.voicedroid.core

import android.content.Context
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.core.Param.*

enum class Category { PEOPLE, MACHINES, CREATURES, PLACES }

/** Built-in voices. To add one: a line here and its name in both strings.xml files. */
class Preset(
    val id: String,
    val nameRes: Int,
    val emoji: String,
    val category: Category,
    val target: Target? = null,
    vararg val values: Pair<Param, Number>,
) {
    fun toVoice(context: Context) = Voice(id, context.getString(nameRes), emoji, VoiceParams.of(*values), target)
}

object Presets {
    val all = listOf(
        // People: adapted to the pitch of whoever is talking.
        Preset("man", R.string.voice_man, "👨", Category.PEOPLE, Target(108f, 0.97f), BASS to 2),
        Preset("woman", R.string.voice_woman, "👩", Category.PEOPLE, Target(212f, 1.17f), BASS to -2, TREBLE to 1.5),
        Preset("boy", R.string.voice_boy, "👦", Category.PEOPLE, Target(262f, 1.30f), BASS to -3),
        Preset("girl", R.string.voice_girl, "👧", Category.PEOPLE, Target(305f, 1.37f), BASS to -5, TREBLE to 2),
        Preset("baby", R.string.voice_baby, "👶", Category.PEOPLE, Target(400f, 1.55f), BASS to -6),
        Preset("deep", R.string.voice_deep, "🎙️", Category.PEOPLE, Target(82f, 0.88f), BASS to 5, TREBLE to 1),
        Preset("elder", R.string.voice_elder, "👴", Category.PEOPLE, Target(135f, 0.98f), VIBRATO_DEPTH to 0.7, VIBRATO_RATE to 5.5, WHISPER to 0.18, BASS to -3),
        Preset("singer", R.string.voice_singer, "🎵", Category.PEOPLE, null, AUTOTUNE to 1, CHORUS to 0.25, REVERB_MIX to 0.18, TREBLE to 3),
        Preset("whisper", R.string.voice_whisper, "🤫", Category.PEOPLE, null, WHISPER to 1, TREBLE to 3),

        Preset("robot", R.string.voice_robot, "🤖", Category.MACHINES, null, ROBOT_HZ to 110, CHORUS to 0.35, TREBLE to 3),
        Preset("hacker", R.string.voice_hacker, "🕵️", Category.MACHINES, null, PITCH to -6, FORMANT to 0.84, LAYER_MIX to 0.55, LAYER_PITCH to -5, LAYER_FORMANT to 0.8, DRIVE to 0.25, CRUSH to 0.2, BASS to 3),
        Preset("cyborg", R.string.voice_cyborg, "🦾", Category.MACHINES, null, PITCH to -3, RING_HZ to 55, RING_MIX to 0.45, CRUSH to 0.25, LAYER_MIX to 0.4, LAYER_PITCH to -12),
        Preset("glitch", R.string.voice_glitch, "👾", Category.MACHINES, null, CRUSH to 0.75, TREMOLO_RATE to 13, TREMOLO_DEPTH to 0.55, PITCH to 2),
        Preset("radio", R.string.voice_radio, "📻", Category.MACHINES, null, LOW_CUT to 450, HIGH_CUT to 2900, DRIVE to 0.4, NOISE to 0.4, MID to 4),
        Preset("phone", R.string.voice_phone, "☎️", Category.MACHINES, null, LOW_CUT to 320, HIGH_CUT to 3300, DRIVE to 0.15),
        Preset("megaphone", R.string.voice_megaphone, "📢", Category.MACHINES, null, LOW_CUT to 550, HIGH_CUT to 4200, DRIVE to 0.65, MID to 6, ECHO_MS to 95, ECHO_MIX to 0.22),

        Preset("squirrel", R.string.voice_squirrel, "🐿️", Category.CREATURES, null, PITCH to 11, FORMANT to 1.5),
        Preset("monster", R.string.voice_monster, "👹", Category.CREATURES, null, PITCH to -9, FORMANT to 0.72, DRIVE to 0.3, BASS to 4),
        Preset("demon", R.string.voice_demon, "😈", Category.CREATURES, null, PITCH to -7, FORMANT to 0.78, LAYER_MIX to 0.8, LAYER_PITCH to -5, LAYER_FORMANT to 0.68, DRIVE to 0.35, REVERB_MIX to 0.25, REVERB_SIZE to 0.7),
        Preset("alien", R.string.voice_alien, "👽", Category.CREATURES, null, PITCH to 5, FORMANT to 1.25, RING_HZ to 90, RING_MIX to 0.4, VIBRATO_DEPTH to 1.2, VIBRATO_RATE to 7, CHORUS to 0.5),
        Preset("ghost", R.string.voice_ghost, "👻", Category.CREATURES, null, PITCH to 2, WHISPER to 0.55, VIBRATO_DEPTH to 0.9, VIBRATO_RATE to 3.5, REVERB_MIX to 0.6, REVERB_SIZE to 0.9, ECHO_MIX to 0.25),
        Preset("giant", R.string.voice_giant, "🗿", Category.CREATURES, null, PITCH to -8, FORMANT to 0.65, BASS to 6, REVERB_MIX to 0.15),

        Preset("cave", R.string.voice_cave, "🦇", Category.PLACES, null, REVERB_MIX to 0.55, REVERB_SIZE to 0.95, ECHO_MS to 330, ECHO_FEEDBACK to 0.4, ECHO_MIX to 0.35),
        Preset("stadium", R.string.voice_stadium, "🏟️", Category.PLACES, null, ECHO_MS to 420, ECHO_FEEDBACK to 0.45, ECHO_MIX to 0.4, REVERB_MIX to 0.25, REVERB_SIZE to 0.8, MID to 3, LOW_CUT to 150),
        Preset("underwater", R.string.voice_underwater, "🐠", Category.PLACES, null, HIGH_CUT to 700, CHORUS to 0.8, VIBRATO_DEPTH to 0.5, VIBRATO_RATE to 2.5, BASS to 4, GAIN to 4),
        Preset("bathroom", R.string.voice_bathroom, "🚿", Category.PLACES, null, REVERB_MIX to 0.4, REVERB_SIZE to 0.2, TREBLE to 3),
    )
}
