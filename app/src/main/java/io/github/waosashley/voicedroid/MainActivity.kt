package io.github.waosashley.voicedroid

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import io.github.waosashley.voicedroid.audio.AudioLab
import io.github.waosashley.voicedroid.audio.SoundBoard
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.core.VoiceParams
import io.github.waosashley.voicedroid.data.Store
import io.github.waosashley.voicedroid.system.FloatingButton
import io.github.waosashley.voicedroid.system.Root
import io.github.waosashley.voicedroid.ui.*
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    val store by lazy { Store.get(this) }
    val lab by lazy { AudioLab(applicationContext) }
    val sounds by lazy { SoundBoard.get(this) }

    var root by mutableStateOf<Root.Info?>(null); private set
    /** Apps in Vector's list for this module; null while unknown. */
    var scope by mutableStateOf<Set<String>?>(null)
    var checkingRoot by mutableStateOf(false); private set
    var draft by mutableStateOf<Voice?>(null)
    var tab by mutableIntStateOf(0)
    /** An app was switched on, but this process started before the module was active. */
    var needsRestart by mutableStateOf(false)

    private var afterMic: (() -> Unit)? = null
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) afterMic?.invoke() else toast(getString(R.string.mic_denied))
        afterMic = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        tab = savedInstanceState?.getInt("tab") ?: 0
        if (store.rootAllowed) checkRoot()
        if (savedInstanceState == null) receive(intent)
        setContent { VoiceDroidTheme { Main() } }
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("tab", tab) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }

    /** "Share → VoiceDroid" from a file manager or a browser. */
    private fun receive(i: Intent) {
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        tab = 2
        importSounds(uris)
    }

    fun importSounds(uris: List<Uri>) {
        if (uris.isNotEmpty()) sounds.import(uris, ::reportImport)
    }

    private fun reportImport(added: Int, failed: Int) =
        toast(getString(R.string.sounds_added, added) + if (failed > 0) " " + getString(R.string.sounds_failed, failed) else "")

    /** New audio files found in Downloads, waiting for the user to confirm. */
    var downloads by mutableStateOf<List<Root.AudioFile>?>(null)
    var scanning by mutableStateOf(false); private set

    fun scanDownloads() {
        if (scanning) return
        scanning = true
        thread {
            val found = Root.downloads()
            runOnUiThread {
                scanning = false
                if (found != null) store.rememberRoot(true)
                val fresh = found?.filter(sounds::isNew)
                when {
                    fresh == null -> toast(getString(R.string.root_denied))
                    fresh.isEmpty() -> toast(getString(if (found.isEmpty()) R.string.downloads_empty else R.string.downloads_nothing_new))
                    else -> downloads = fresh
                }
            }
        }
    }

    private var wantsFloating = false

    fun toggleFloating() {
        if (FloatingButton.running) return FloatingButton.stop(this)
        if (Settings.canDrawOverlays(this)) return FloatingButton.start(this)
        // Android 15 makes this permission hard to reach for apps from outside Google Play.
        thread {
            if (store.rootAllowed) Root.allowOverlay()
            runOnUiThread {
                if (Settings.canDrawOverlays(this)) FloatingButton.start(this)
                else {
                    wantsFloating = true
                    toast(getString(R.string.floating_permission))
                    runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", packageName, null))) }
                }
            }
        }
    }

    fun addDownloads(files: List<Root.AudioFile>) {
        downloads = null
        if (files.isNotEmpty()) sounds.importDownloads(files, ::reportImport)
    }

    override fun onStart() { super.onStart(); store.publish() }
    override fun onResume() {
        super.onResume()
        if (wantsFloating && Settings.canDrawOverlays(this)) FloatingButton.start(this)
        wantsFloating = false
    }
    override fun onStop() { super.onStop(); lab.stop(); sounds.stopLocal() }

    @Composable
    private fun Main() {
        val tabs = listOf(
            R.string.tab_voices to R.drawable.ic_voice, R.string.tab_studio to R.drawable.ic_studio,
            R.string.tab_sounds to R.drawable.ic_sounds,
            R.string.tab_apps to R.drawable.ic_apps, R.string.tab_help to R.drawable.ic_help,
        )
        BackHandler(tab != 0) { go(0) }
        if (lab.failed) LaunchedEffect(Unit) { toast(getString(R.string.audio_failed)); lab.failed = false }
        Scaffold(bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                tabs.forEachIndexed { i, (name, icon) ->
                    NavigationBarItem(tab == i, { go(i) }, { Icon(painterResource(icon), null) }, label = { Text(stringResource(name)) })
                }
            }
        }) { pad ->
            Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
                when (tab) {
                    0 -> VoicesScreen(this@MainActivity)
                    1 -> StudioScreen(this@MainActivity)
                    2 -> SoundsScreen(this@MainActivity)
                    TAB_APPS -> AppsScreen(this@MainActivity)
                    else -> HelpScreen(this@MainActivity)
                }
            }
        }
    }

    fun go(i: Int) { if (tab != i) lab.stop(); tab = i }

    fun edit(v: Voice) {
        draft = if (v.isCustom) v else v.copy(id = store.newId(), params = store.params(v), target = null)
        go(1)
    }

    fun withMic(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { afterMic = action; askMic.launch(Manifest.permission.RECORD_AUDIO) }
    }

    fun record(recalibrate: Boolean = false) = withMic {
        lab.record { hz ->
            if (hz <= 0) toast(getString(R.string.no_voice_heard))
            else if (recalibrate || store.speaker == null) {
                store.setSpeaker(hz)
                toast(getString(R.string.calibrated, hz.toInt()))
            }
        }
    }

    fun live(p: VoiceParams) = withMic {
        if (lab.hasHeadphones()) lab.live(p) else toast(getString(R.string.need_headphones))
    }

    fun shareAudio(p: VoiceParams, name: String) {
        thread {
            val file = runCatching { lab.export(p, name) }.getOrNull()
            runOnUiThread {
                if (file == null) return@runOnUiThread toast(getString(R.string.audio_failed))
                val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
                val send = Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(null, uri)
                startActivity(Intent.createChooser(send, null))
            }
        }
    }

    fun shareText(text: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

    /** Asks the root manager for permission the first time, so it only runs when the user wants it. */
    fun checkRoot() {
        if (checkingRoot) return
        checkingRoot = true
        thread {
            val info = Root.inspect()
            val apps = if (info.granted && info.hasCli) Root.scope() else null
            runOnUiThread {
                root = info; scope = apps; checkingRoot = false
                if (info.granted != store.rootAllowed) store.rememberRoot(info.granted)
            }
        }
    }

    /** The framework only gives us the shared settings file in a process started after activation. */
    fun restart() {
        startActivity(Intent.makeRestartActivityTask(componentName))
        Runtime.getRuntime().exit(0)
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        const val TAB_APPS = 3
        const val TAB_HELP = 4
    }
}
