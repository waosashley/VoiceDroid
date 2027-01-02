package io.github.waosashley.voicedroid.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.waosashley.voicedroid.MainActivity
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.audio.AudioLab.Mode
import io.github.waosashley.voicedroid.core.Category
import io.github.waosashley.voicedroid.core.Presets
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.core.VoiceParams
import io.github.waosashley.voicedroid.system.ModuleStatus

@Composable
fun VoicesScreen(a: MainActivity) {
    val s = a.store
    var filter by rememberSaveable { mutableStateOf("all") }
    val filters = listOf(
        "all" to R.string.filter_all, "fav" to R.string.filter_favorites, "mine" to R.string.filter_mine,
        Category.PEOPLE.name to R.string.cat_people, Category.MACHINES.name to R.string.cat_machines,
        Category.CREATURES.name to R.string.cat_creatures, Category.PLACES.name to R.string.cat_places,
    )
    val shown = when (filter) {
        "all" -> s.voices
        "fav" -> s.voices.filter { it.id in s.favorites }
        "mine" -> s.custom
        else -> Presets.all.filter { it.category.name == filter }.mapNotNull { s.find(it.id) }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(100.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
        item("power", full) { PowerCard(a) }
        if (!ModuleStatus.active) item("setup", full) {
            Panel(border = Amber) {
                Title(stringResource(R.string.not_active_title))
                Note(stringResource(R.string.not_active_text))
                Button({ a.go(MainActivity.TAB_HELP) }) { Text(stringResource(R.string.set_up)) }
            }
        }
        item("test", full) { TestCard(a, s.current.id, s.params(s.current), s.current.name) }
        item("filters", full) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { (id, name) -> FilterChip(filter == id, { filter = id }, { Text(stringResource(name)) }) }
            }
        }
        if (shown.isEmpty()) item("empty", full) { Note(stringResource(if (filter == "fav") R.string.empty_favorites else R.string.empty_mine)) }
        items(shown, key = { it.id }) { v ->
            VoiceCard(v, v.id == s.currentId, v.id in s.favorites, a.lab.playingId == v.id) {
                s.select(v.id)
                // With a recording at hand, choosing a voice also lets you hear it.
                when (a.lab.mode) {
                    Mode.LIVE -> a.lab.update(s.params(v))
                    Mode.RECORDING -> {}
                    else -> if (a.lab.hasClip) a.lab.play(v.id, s.params(v))
                }
            }
        }
    }
}

@Composable
private fun PowerCard(a: MainActivity) {
    val s = a.store
    val v = s.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .then(if (s.enabled) Modifier.background(Glow) else Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().toggleableRow(s.enabled) { s.turn(it) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(v.emoji, fontSize = 44.sp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(v.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (s.enabled) R.string.voice_on else R.string.voice_off), color = Color.White.copy(alpha = .85f))
            }
            Switch(s.enabled, null, colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Violet))
        }
        Buttons {
            val chip = AssistChipDefaults.assistChipColors(labelColor = Color.White)
            AssistChip({ s.toggleFavorite(v.id) }, { Text((if (v.id in s.favorites) "★ " else "☆ ") + stringResource(R.string.favorite)) }, colors = chip)
            AssistChip({ a.edit(v) }, { Text(stringResource(if (v.isCustom) R.string.edit else R.string.customize)) }, colors = chip)
        }
    }
}

private fun Modifier.toggleableRow(on: Boolean, change: (Boolean) -> Unit) =
    this.then(Modifier.clip(RoundedCornerShape(12.dp))).clickable(role = Role.Switch) { change(!on) }.semantics { selected = on }

/** Record, listen, go live, share. Used by the voice list and by the studio. */
@Composable
fun TestCard(a: MainActivity, id: String, params: VoiceParams, name: String, loop: Boolean = false) = Panel {
    val lab = a.lab
    Title(stringResource(R.string.try_title))
    Note(
        stringResource(
            when (lab.mode) {
                Mode.RECORDING -> R.string.try_recording
                Mode.LIVE -> R.string.try_live
                else -> if (lab.hasClip) (if (loop) R.string.try_ready_studio else R.string.try_ready) else R.string.try_first
            }
        )
    )
    when (lab.mode) {
        Mode.RECORDING, Mode.PLAYING -> LinearProgressIndicator({ lab.progress }, Modifier.fillMaxWidth())
        Mode.LIVE -> LinearProgressIndicator({ lab.level }, Modifier.fillMaxWidth(), color = Green)
        Mode.IDLE -> {}
    }
    Buttons {
        when (lab.mode) {
            Mode.RECORDING -> Button({ lab.finishEarly() }) { Text("⏹ " + stringResource(R.string.done)) }
            Mode.PLAYING, Mode.LIVE -> Button({ lab.stop() }) { Text("⏹ " + stringResource(R.string.stop)) }
            Mode.IDLE -> if (lab.hasClip) {
                Button({ lab.play(id, params, loop) }) { Text("▶ " + stringResource(R.string.listen)) }
                OutlinedButton({ a.record() }) { Text(stringResource(R.string.record_again)) }
                OutlinedButton({ a.shareAudio(params, name) }) { Text(stringResource(R.string.share_audio)) }
            } else Button({ a.record() }) { Text("🎙 " + stringResource(R.string.record)) }
        }
        if (lab.mode == Mode.IDLE) OutlinedButton({ a.live(params) }) { Text("🎧 " + stringResource(R.string.live)) }
    }
}

@Composable
private fun VoiceCard(v: Voice, selected: Boolean, favorite: Boolean, playing: Boolean, click: () -> Unit) {
    val back by animateColorAsState(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, label = "card")
    Box(
        Modifier.clip(RoundedCornerShape(18.dp)).background(back)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(18.dp))
            .clickable(role = Role.RadioButton, onClick = click).semantics { this.selected = selected },
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(v.emoji, fontSize = 34.sp)
            Spacer(Modifier.height(6.dp))
            Text(v.name, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val mark = (if (favorite) "★" else "") + (if (playing) " ♪" else "")
        if (mark.isNotEmpty()) Text(mark, Modifier.align(Alignment.TopEnd).padding(8.dp), color = Amber, fontSize = 13.sp)
    }
}
