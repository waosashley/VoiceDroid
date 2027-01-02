package io.github.waosashley.voicedroid.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.waosashley.voicedroid.MainActivity
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.audio.Sound
import io.github.waosashley.voicedroid.audio.SoundBoard
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.system.FloatingButton

/** The system file picker, with multiple selection and starting in Downloads. */
private class PickSounds : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildRootUri("com.android.providers.downloads.documents", "downloads"))
}

@Composable
fun SoundsScreen(a: MainActivity) {
    val board = a.sounds
    val pick = rememberLauncherForActivityResult(PickSounds()) { uris: List<Uri> -> a.importSounds(uris) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var change by remember { mutableStateOf<Sound?>(null) }

    LazyVerticalGrid(
        GridCells.Adaptive(100.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("head", { GridItemSpan(maxLineSpan) }) {
            Panel {
                Title(stringResource(R.string.sounds_title))
                Note(stringResource(R.string.sounds_text))
                Buttons {
                    Button({ a.scanDownloads() }, enabled = !board.busy && !a.scanning) { Text("⚡ " + stringResource(if (a.scanning) R.string.checking else R.string.downloads_add)) }
                    OutlinedButton({ pick.launch(arrayOf("audio/*", "application/ogg")) }, enabled = !board.busy) { Text("📂 " + stringResource(R.string.sounds_import)) }
                    OutlinedButton({ board.stop() }) { Text("⏹ " + stringResource(R.string.stop_all)) }
                    FilterChip(FloatingButton.running, { a.toggleFloating() }, { Text("🔘 " + stringResource(R.string.floating)) })
                    FilterChip(board.listen, { board.listen = !board.listen }, { Text("🎧 " + stringResource(R.string.sounds_listen)) })
                    FilterChip(editing, { editing = !editing }, { Text("✏️ " + stringResource(R.string.sounds_edit)) })
                }
                if (board.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Note(stringResource(R.string.sounds_importing)) }
                else Note(stringResource(if (editing) R.string.sounds_edit_hint else R.string.sounds_import_hint), if (editing) Amber else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(board.list, key = { it.id }) { s ->
            val shape = RoundedCornerShape(18.dp)
            Column(
                Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(2.dp, if (board.playing == s.id) Cyan else if (editing) Amber.copy(alpha = .5f) else Color.Transparent, shape)
                    .clickable { if (editing) change = s else board.play(s) }.padding(vertical = 14.dp, horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(s.emoji, fontSize = 30.sp)
                Spacer(Modifier.height(6.dp))
                Text(s.name, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    a.downloads?.let { files ->
        // Short clips come ticked; long files are most likely songs or recordings.
        var chosen by remember(files) { mutableStateOf(files.filter { it.size < 2_000_000 }.take(SoundBoard.MAX_AT_ONCE).toSet()) }
        AlertDialog(
            { a.downloads = null },
            { Button({ a.addDownloads(files.filter { it in chosen }) }, enabled = chosen.isNotEmpty()) { Text(stringResource(R.string.downloads_confirm, chosen.size)) } },
            dismissButton = { TextButton({ a.downloads = null }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.downloads_title)) },
            text = {
                Column {
                    TextButton({ chosen = if (chosen.isEmpty()) files.take(SoundBoard.MAX_AT_ONCE).toSet() else emptySet() }) {
                        Text(stringResource(if (chosen.isEmpty()) R.string.select_all else R.string.select_none))
                    }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(files) { f ->
                            val on = f in chosen
                            Row(
                                Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { chosen = if (it) (if (chosen.size < SoundBoard.MAX_AT_ONCE) chosen + f else chosen) else chosen - f }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(on, null)
                                Text(f.name, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(if (f.size < 1_000_000) "${maxOf(1, f.size / 1000)} KB" else "%.1f MB".format(f.size / 1e6), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
        )
    }

    change?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.name) }
        var emoji by remember(s.id) { mutableStateOf(s.emoji) }
        var gain by remember(s.id) { mutableFloatStateOf(s.gain) }
        AlertDialog(
            { change = null },
            { TextButton({ board.update(s.copy(name = Voice.cleanName(name).ifEmpty { s.name }, emoji = Voice.cleanEmoji(emoji), gain = gain)); change = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ board.delete(s); change = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(emoji, { emoji = it.take(12) }, Modifier.width(80.dp), singleLine = true, label = { Text(stringResource(R.string.icon)) })
                        OutlinedTextField(name, { name = it.take(Voice.MAX_NAME) }, singleLine = true, label = { Text(stringResource(R.string.name)) })
                    }
                    Text("${stringResource(R.string.volume)}: ${(gain * 100).toInt()} %")
                    Slider(gain, { gain = it }, valueRange = 0.1f..1.5f)
                }
            },
        )
    }
}
