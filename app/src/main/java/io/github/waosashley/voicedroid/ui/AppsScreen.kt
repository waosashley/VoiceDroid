package io.github.waosashley.voicedroid.ui

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.waosashley.voicedroid.MainActivity
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.data.Store
import io.github.waosashley.voicedroid.system.ModuleStatus
import io.github.waosashley.voicedroid.system.Root
import io.github.waosashley.voicedroid.system.StatusReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class AppRow(val pkg: String, val name: String, val icon: ImageBitmap?, val system: Boolean, val suggested: Boolean)

private fun load(c: Context): List<AppRow> {
    val pm = c.packageManager
    val suggested = c.resources.getStringArray(R.array.suggested_apps)
    val all: List<PackageInfo> =
        if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        else pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
    return all.filter { it.packageName != c.packageName && it.requestedPermissions?.contains(Manifest.permission.RECORD_AUDIO) == true }
        .mapNotNull { it.applicationInfo }
        .map { i ->
            AppRow(
                i.packageName, i.loadLabel(pm).toString(), runCatching { i.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull(),
                i.flags and ApplicationInfo.FLAG_SYSTEM != 0 && i.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0, i.packageName in suggested,
            )
        }
        .sortedWith(compareBy({ !it.suggested }, { it.name.lowercase() }))
}

@Composable
fun AppsScreen(a: MainActivity) {
    val s = a.store
    val work = rememberCoroutineScope()
    val apps by produceState<List<AppRow>?>(null) { value = withContext(Dispatchers.IO) { load(a) } }
    var query by rememberSaveable { mutableStateOf("") }
    var system by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    val canSwitch = a.root?.granted == true && a.scope != null

    // Ask the hooked apps how they are doing while this screen is visible.
    LaunchedEffect(Unit) { while (true) { StatusReceiver.sync(a); delay(4000) } }

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("intro") {
            Panel {
                Title(stringResource(R.string.apps_title))
                Note(stringResource(if (canSwitch) R.string.apps_text_root else R.string.apps_text_manual))
                if (!canSwitch) Button({ a.checkRoot() }, enabled = !a.checkingRoot) { Text(stringResource(if (a.checkingRoot) R.string.checking else R.string.connect_root)) }
                a.root?.let { r ->
                    if (!r.granted) Note(stringResource(R.string.root_denied), Amber)
                    else if (a.scope == null) Note(stringResource(R.string.no_cli), Amber)
                }
            }
        }
        if (a.needsRestart) item("restart") {
            Panel(border = Amber) {
                Title(stringResource(R.string.restart_title))
                Note(stringResource(R.string.restart_text))
                Button({ a.restart() }) { Text(stringResource(R.string.restart)) }
            }
        }
        item("search") {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.search)) })
            FilterChip(system, { system = !system }, { Text(stringResource(R.string.show_system)) })
        }
        val list = apps
        if (list == null) item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else items(list.filter { (system || !it.system || it.pkg == open) && (query.isBlank() || it.name.contains(query, true) || it.pkg.contains(query, true)) }, key = { it.pkg }) { app ->
            val status = s.statusOf(app.pkg)
            val inScope = a.scope?.contains(app.pkg)
            val alive = status != null && System.currentTimeMillis() - status.seenAt < 12_000
            Panel {
                Row(Modifier.fillMaxWidth().clickable { open = if (open == app.pkg) "" else app.pkg }, verticalAlignment = Alignment.CenterVertically) {
                    app.icon?.let { Image(it, null, Modifier.size(42.dp)) }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(app.name)
                        val (text, color) = when {
                            busy == app.pkg -> stringResource(R.string.working) to Cyan
                            alive && status!!.frames > 0 -> stringResource(R.string.st_used) to Green
                            alive -> stringResource(R.string.st_ready) to Green
                            inScope == true -> stringResource(R.string.st_waiting) to Amber
                            else -> stringResource(R.string.st_off) to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
                        if (alive && status!!.recorders > 0) Text(stringResource(R.string.st_recorder), style = MaterialTheme.typography.bodySmall, color = Amber)
                        s.appVoices[app.pkg]?.let { id ->
                            Text(if (id == Store.ORIGINAL) stringResource(R.string.my_real_voice) else s.find(id)?.let { "${it.emoji} ${it.name}" }.orEmpty(), style = MaterialTheme.typography.bodySmall, color = Cyan)
                        }
                    }
                    if (canSwitch) Switch(inScope == true, { on ->
                        busy = app.pkg
                        work.launch {
                            val r = withContext(Dispatchers.IO) { Root.setInScope(app.pkg, on) }
                            val now = withContext(Dispatchers.IO) { Root.scope() }
                            if (now != null) a.scope = now
                            s.status.keys.filter { it.substringBefore('|') == app.pkg }.forEach { s.status.remove(it) }
                            busy = ""
                            if (r.ok && on && !ModuleStatus.active) a.needsRestart = true
                            a.toast(if (r.ok) a.getString(if (on) R.string.app_added else R.string.app_removed, app.name) else a.getString(R.string.app_failed, r.output.lines().firstOrNull { it.isNotBlank() }.orEmpty().take(120)))
                        }
                    }, enabled = busy.isEmpty())
                }
                if (open == app.pkg) {
                    Note(stringResource(R.string.voice_for_app))
                    Buttons {
                        val chosen = s.appVoices[app.pkg]
                        FilterChip(chosen == null, { s.setAppVoice(app.pkg, null) }, { Text(stringResource(R.string.same_as_all)) })
                        FilterChip(chosen == Store.ORIGINAL, { s.setAppVoice(app.pkg, Store.ORIGINAL) }, { Text(stringResource(R.string.my_real_voice)) })
                        s.voices.forEach { v -> FilterChip(chosen == v.id, { s.setAppVoice(app.pkg, v.id) }, { Text("${v.emoji} ${v.name}") }) }
                    }
                    Buttons {
                        a.packageManager.getLaunchIntentForPackage(app.pkg)?.let { i -> OutlinedButton({ a.startActivity(i) }) { Text(stringResource(R.string.open)) } }
                        if (a.root?.granted == true) OutlinedButton({
                            work.launch { if (withContext(Dispatchers.IO) { Root.restart(app.pkg) }.ok) a.toast(a.getString(R.string.app_closed, app.name)) }
                        }) { Text(stringResource(R.string.force_close)) }
                    }
                }
            }
        }
    }
}
