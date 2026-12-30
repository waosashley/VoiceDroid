package io.github.waosashley.voicedroid.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.waosashley.voicedroid.MainActivity
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.core.Param
import io.github.waosashley.voicedroid.core.Param.*
import io.github.waosashley.voicedroid.core.ShareCode
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.core.VoiceParams
import kotlin.math.roundToInt
import kotlin.random.Random

private class Knob(val p: Param, val label: Int)
private class Group(val title: Int, val knobs: List<Knob>)

private val groups = listOf(
    Group(R.string.g_voice, listOf(Knob(PITCH, R.string.p_pitch), Knob(FORMANT, R.string.p_formant), Knob(GAIN, R.string.p_gain), Knob(GATE, R.string.p_gate))),
    Group(R.string.g_style, listOf(Knob(ROBOT_HZ, R.string.p_robot), Knob(AUTOTUNE, R.string.p_autotune), Knob(WHISPER, R.string.p_whisper), Knob(VIBRATO_DEPTH, R.string.p_vibrato), Knob(VIBRATO_RATE, R.string.p_vibrato_rate))),
    Group(R.string.g_layer, listOf(Knob(LAYER_MIX, R.string.p_layer), Knob(LAYER_PITCH, R.string.p_layer_pitch), Knob(LAYER_FORMANT, R.string.p_formant))),
    Group(R.string.g_eq, listOf(Knob(BASS, R.string.p_bass), Knob(MID, R.string.p_mid), Knob(TREBLE, R.string.p_treble), Knob(LOW_CUT, R.string.p_low_cut), Knob(HIGH_CUT, R.string.p_high_cut))),
    Group(R.string.g_dirt, listOf(Knob(DRIVE, R.string.p_drive), Knob(CRUSH, R.string.p_crush), Knob(RING_MIX, R.string.p_ring), Knob(RING_HZ, R.string.p_ring_hz), Knob(NOISE, R.string.p_noise))),
    Group(R.string.g_space, listOf(Knob(ECHO_MIX, R.string.p_echo), Knob(ECHO_MS, R.string.p_echo_ms), Knob(ECHO_FEEDBACK, R.string.p_echo_fb), Knob(REVERB_MIX, R.string.p_reverb), Knob(REVERB_SIZE, R.string.p_reverb_size), Knob(CHORUS, R.string.p_chorus), Knob(TREMOLO_DEPTH, R.string.p_tremolo), Knob(TREMOLO_RATE, R.string.p_tremolo_rate))),
)

private fun show(p: Param, v: Float, off: String): String = when (p) {
    PITCH, LAYER_PITCH, VIBRATO_DEPTH -> "%+.1f".format(v)
    GAIN, BASS, MID, TREBLE -> "%+.0f dB".format(v)
    ROBOT_HZ -> if (v < 40) off else "${v.roundToInt()} Hz"
    LOW_CUT, HIGH_CUT, RING_HZ -> if (v < 20) off else "${v.roundToInt()} Hz"
    VIBRATO_RATE, TREMOLO_RATE -> "%.1f Hz".format(v)
    ECHO_MS -> "${v.roundToInt()} ms"
    else -> "${(v * 100).roundToInt()} %"
}

/** Mostly gentle changes plus one or two strong effects: random sliders alone just sound broken. */
private fun surprise(): VoiceParams {
    val r = Random
    fun f(a: Double, b: Double) = r.nextDouble(a, b)
    val base = VoiceParams.of(PITCH to f(-9.0, 10.0), FORMANT to f(0.72, 1.4))
    val extras = listOf(
        listOf(ROBOT_HZ to f(70.0, 200.0)), listOf(WHISPER to f(0.3, 1.0)), listOf(VIBRATO_DEPTH to f(0.5, 2.5), VIBRATO_RATE to f(2.0, 9.0)),
        listOf(LAYER_MIX to f(0.3, 0.9), LAYER_PITCH to listOf(-12, -7, -5, 5, 7, 12).random(), LAYER_FORMANT to f(0.75, 1.3)),
        listOf(DRIVE to f(0.2, 0.6)), listOf(CRUSH to f(0.2, 0.7)), listOf(RING_MIX to f(0.2, 0.6), RING_HZ to f(30.0, 300.0)),
        listOf(ECHO_MIX to f(0.2, 0.5), ECHO_MS to f(80.0, 450.0)), listOf(REVERB_MIX to f(0.2, 0.6), REVERB_SIZE to f(0.2, 1.0)),
        listOf(CHORUS to f(0.3, 1.0)), listOf(LOW_CUT to f(300.0, 600.0), HIGH_CUT to f(2500.0, 4000.0)),
    ).shuffled().take(r.nextInt(1, 4)).flatten()
    return extras.fold(base) { p, (k, v) -> p.with(k, (v as Number).toFloat()) }
}

@Composable
fun StudioScreen(a: MainActivity) {
    val s = a.store
    val defaultName = stringResource(R.string.new_voice)
    fun blank() = Voice(s.newId(), defaultName, "🎤", VoiceParams.NEUTRAL)
    val v = a.draft ?: blank().also { fresh -> SideEffect { if (a.draft == null) a.draft = fresh } }
    val open = rememberSaveable { mutableStateOf(R.string.g_voice) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Voice?>(null) }
    fun change(n: Voice) { a.draft = n; a.lab.update(n.params) }
    val off = stringResource(R.string.off)

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("name") {
            Panel {
                Title(stringResource(R.string.studio_title))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(v.emoji, { a.draft = v.copy(emoji = it.take(12)) }, Modifier.width(84.dp), singleLine = true, label = { Text(stringResource(R.string.icon)) })
                    OutlinedTextField(
                        v.name, { a.draft = v.copy(name = it.take(Voice.MAX_NAME)) }, Modifier.weight(1f), singleLine = true,
                        label = { Text(stringResource(R.string.name)) }, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                }
                Buttons {
                    Button({
                        val clean = v.copy(name = Voice.cleanName(v.name).ifEmpty { defaultName }, emoji = Voice.cleanEmoji(v.emoji))
                        change(clean); s.saveVoice(clean); s.select(clean.id)
                        a.toast(a.getString(R.string.saved, clean.name))
                    }) { Text(stringResource(R.string.save_use)) }
                    OutlinedButton({ change(v.copy(params = surprise())) }) { Text("🎲 " + stringResource(R.string.surprise)) }
                    OutlinedButton({ a.shareText(ShareCode.encode(v)) }) { Text(stringResource(R.string.share_voice)) }
                    OutlinedButton({ importing = true }) { Text(stringResource(R.string.import_voice)) }
                    TextButton({ change(blank()) }) { Text(stringResource(R.string.start_over)) }
                }
            }
        }
        item("test") { TestCard(a, v.id, v.params, v.name, loop = true) }
        items(groups, key = { it.title }) { g ->
            Panel {
                val isOpen = open.value == g.title
                Row(Modifier.fillMaxWidth().clickable { open.value = if (isOpen) 0 else g.title }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Title(stringResource(g.title)) }
                    if (g.knobs.any { v.params[it.p] != it.p.neutral }) Text("●  ", color = Cyan)
                    Text(if (isOpen) "▲" else "▼", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (isOpen) g.knobs.forEach { k ->
                    val label = stringResource(k.label)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text(show(k.p, v.params[k.p], off), color = Cyan, style = MaterialTheme.typography.labelLarge)
                            TextButton({ change(v.copy(params = v.params.with(k.p, k.p.neutral))) }, enabled = v.params[k.p] != k.p.neutral) { Text("↺", fontSize = 18.sp) }
                        }
                        Slider(
                            v.params[k.p], { change(v.copy(params = v.params.with(k.p, it))) },
                            Modifier.semantics { contentDescription = label }, valueRange = k.p.min..k.p.max,
                        )
                    }
                }
            }
        }
        if (s.custom.isNotEmpty()) item("mine") {
            Panel {
                Title(stringResource(R.string.my_voices))
                s.custom.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${c.emoji}  ${c.name}", Modifier.weight(1f))
                        TextButton({ change(c) }) { Text(stringResource(R.string.edit)) }
                        TextButton({ deleting = c }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    deleting?.let { d ->
        AlertDialog(
            { deleting = null },
            { TextButton({ s.deleteVoice(d.id); if (a.draft?.id == d.id) change(blank()); deleting = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
            text = { Text(stringResource(R.string.delete_question, d.name)) },
        )
    }
    if (importing) {
        var text by remember { mutableStateOf("") }
        val found = remember(text) { ShareCode.decode(text, s.newId()) }
        AlertDialog(
            { importing = false },
            { TextButton({ found?.let { change(it) }; importing = false }, enabled = found != null) { Text(stringResource(R.string.open)) } },
            dismissButton = { TextButton({ importing = false }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.import_voice)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.paste_code)) }, maxLines = 4)
                    if (found != null) Text("${found.emoji}  ${found.name}", color = Green)
                    else if (text.isNotBlank()) Note(stringResource(R.string.bad_code), MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}
