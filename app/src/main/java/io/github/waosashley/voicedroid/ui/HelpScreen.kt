package io.github.waosashley.voicedroid.ui

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import io.github.waosashley.voicedroid.BuildConfig
import io.github.waosashley.voicedroid.MainActivity
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.audio.AudioLab.Mode
import io.github.waosashley.voicedroid.system.ModuleStatus

private const val SOURCE = "https://github.com/waosashley/VoiceDroid"

@Composable
fun HelpScreen(a: MainActivity) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    val r = a.root
    Panel {
        Title(stringResource(R.string.setup_title))
        Step(r?.granted, stringResource(R.string.step_root), r?.manager)
        // Vector running proves that Zygisk is there, whatever the module is called.
        Step(if (ModuleStatus.active || !r?.zygisk.isNullOrEmpty()) true else null, stringResource(R.string.step_zygisk), r?.zygisk)
        Step(if (ModuleStatus.active || !r?.framework.isNullOrEmpty()) true else if (r?.granted == true) false else null, stringResource(R.string.step_vector), r?.framework)
        Step(ModuleStatus.active, stringResource(R.string.step_module), null)
        if (!ModuleStatus.active) Note(stringResource(R.string.step_module_help))
        Buttons {
            Button({ a.checkRoot() }, enabled = !a.checkingRoot) { Text(stringResource(if (a.checkingRoot) R.string.checking else R.string.connect_root)) }
            OutlinedButton({ a.go(MainActivity.TAB_APPS) }) { Text(stringResource(R.string.choose_apps)) }
            if (!ModuleStatus.active) OutlinedButton({ a.restart() }) { Text(stringResource(R.string.restart)) }
        }
        if (r?.granted == false) Note(stringResource(R.string.root_denied), Amber)
    }
    Panel {
        Title(stringResource(R.string.calibrate_title))
        Note(stringResource(R.string.calibrate_text))
        a.store.speaker?.let { Text(stringResource(R.string.calibrated, it.pitchHz.toInt()), color = Green) }
        if (a.lab.mode == Mode.RECORDING) {
            LinearProgressIndicator({ a.lab.progress }, Modifier.fillMaxWidth())
            Button({ a.lab.finishEarly() }) { Text("⏹ " + stringResource(R.string.done)) }
        } else OutlinedButton({ a.record(recalibrate = true) }) { Text("🎙 " + stringResource(R.string.calibrate)) }
    }
    listOf(
        R.string.faq_tile to R.string.faq_tile_text, R.string.faq_not_working to R.string.faq_not_working_text,
        R.string.faq_limits to R.string.faq_limits_text, R.string.faq_games to R.string.faq_games_text,
    ).forEach { (q, t) -> Panel { Title(stringResource(q)); Note(stringResource(t)) } }
    Panel {
        Title(stringResource(R.string.privacy_title))
        Note(stringResource(R.string.privacy_text))
        Buttons {
            OutlinedButton({ runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, SOURCE.toUri())) } }) { Text(stringResource(R.string.source_code)) }
            OutlinedButton({ a.shareText(report(a)) }) { Text(stringResource(R.string.share_report)) }
        }
        Text("VoiceDroid ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Step(ok: Boolean?, text: String, detail: String?) = Text(
    (when (ok) { true -> "✅  "; false -> "❌  "; null -> "▫️  " }) + text + if (detail.isNullOrBlank()) "" else " · $detail",
)

/** Technical details for a bug report. No account, file or message data. */
private fun report(a: MainActivity) = buildString {
    appendLine("VoiceDroid ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.joinToString()}")
    appendLine("Module active: ${ModuleStatus.active}, voice on: ${a.store.enabled}, voice: ${a.store.currentId}")
    a.root?.let { appendLine("Root: ${it.granted} ${it.manager} | Zygisk: ${it.zygisk} | Framework: ${it.framework} | CLI: ${it.hasCli}") }
    a.store.status.forEach { (k, v) -> appendLine("$k hooks=${v.hooks} frames=${v.frames} mediaRecorder=${v.recorders}") }
}
