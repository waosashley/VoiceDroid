package io.github.waosashley.voicedroid.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.waosashley.voicedroid.R
import io.github.waosashley.voicedroid.core.BridgeConfig
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.system.ModuleStatus
import io.github.waosashley.voicedroid.system.Root
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

data class Sound(val id: String, val name: String, val emoji: String, val gain: Float, /** File it came from, to avoid adding it twice. */ val source: String = "")

/**
 * The soundboard. Clips are stored decoded (16-bit mono 48 kHz) in the app's private folder, and
 * copied to the folder the framework shares with the hooked apps, which mix them into the microphone.
 */
class SoundBoard private constructor(private val context: Context) {
    private val dir = File(context.filesDir, "sounds").apply { mkdirs() }
    private val index = File(dir, "index.json")
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    var list by mutableStateOf(read()); private set
    var busy by mutableStateOf(false); private set
    /** Also play on this phone's speaker or headphones. */
    var listen by mutableStateOf(true)
    var playing by mutableStateOf<String?>(null); private set
    @Volatile private var job = 0

    init { if (!index.exists()) createIncluded() else io.execute { share() } }

    fun play(s: Sound) {
        send(Intent(BridgeConfig.ACTION_SOUND).putExtra(BridgeConfig.EXTRA_SOUND, s.id).putExtra(BridgeConfig.EXTRA_GAIN, s.gain))
        if (listen) playLocal(s)
    }

    fun stop() { send(Intent(BridgeConfig.ACTION_SOUND)); stopLocal() }
    fun stopLocal() { job++; playing = null }

    fun update(s: Sound) { list = list.map { if (it.id == s.id) s else it }; write() }

    fun delete(s: Sound) {
        list = list - s
        write()
        io.execute { file(s.id).delete(); share() }
    }

    /** [done] gets how many were added and how many could not be read. */
    fun import(uris: List<Uri>, done: (Int, Int) -> Unit) =
        add(uris.size, done) { uris.take(MAX_AT_ONCE).map { Clip(it, displayName(it)) } }

    private data class Clip(val uri: Uri, val fileName: String, val source: String = "")

    fun isNew(f: Root.AudioFile) = list.none { it.source == key(f) }
    private fun key(f: Root.AudioFile) = "${f.name}|${f.size}"

    /** Reads [files] with root into the cache, adds them and cleans up. */
    fun importDownloads(files: List<Root.AudioFile>, done: (Int, Int) -> Unit) {
        val temp = File(context.cacheDir, "downloads")
        add(files.size, { a, f -> io.execute { temp.deleteRecursively() }; done(a, f) }) {
            temp.deleteRecursively()
            temp.mkdirs()
            val pairs = files.take(MAX_AT_ONCE).mapIndexed { i, f -> f to File(temp, "$i").apply { createNewFile() } }
            // In groups, so that a big folder does not run into the time limit.
            pairs.chunked(10).forEach { Root.read(it) }
            pairs.map { (f, copy) -> Clip(Uri.fromFile(copy), f.name, key(f)) }
        }
    }

    private fun add(total: Int, done: (Int, Int) -> Unit, clips: () -> List<Clip>) {
        busy = true
        io.execute {
            val added = runCatching(clips).getOrDefault(emptyList()).mapNotNull { (uri, fileName, source) ->
                runCatching {
                    val s = Sound(newId(), title(fileName), "🔊", 1f, source)
                    save(s.id, decode(uri))
                    s
                }.getOrNull()
            }
            share(added.map { it.id })
            main.post { list = added + list; write(); busy = false; done(added.size, total - added.size) }
        }
    }

    private fun createIncluded() {
        busy = true
        io.execute {
            val made = listOf<Triple<Int, String, () -> ShortArray>>(
                Triple(R.string.snd_bleep, "🤬", SoundMaker::bleep), Triple(R.string.snd_horn, "📯", SoundMaker::horn),
                Triple(R.string.snd_rimshot, "🥁", SoundMaker::rimshot), Triple(R.string.snd_applause, "👏", SoundMaker::applause),
                Triple(R.string.snd_tada, "🎉", SoundMaker::tada), Triple(R.string.snd_error, "❌", SoundMaker::error),
                Triple(R.string.snd_laser, "🔫", SoundMaker::laser), Triple(R.string.snd_crickets, "🦗", SoundMaker::crickets),
                Triple(R.string.snd_boing, "🪀", SoundMaker::boing),
            ).mapNotNull { (name, emoji, make) ->
                runCatching { Sound(newId(), context.getString(name), emoji, 0.7f).also { save(it.id, make()) } }.getOrNull()   // storage full
            }
            share(made.map { it.id })
            main.post { list = list + made; write(); busy = false }
        }
    }

    private fun send(i: Intent) = context.sendBroadcast(i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND))

    private fun newId() = UUID.randomUUID().toString().replace("-", "").take(16)
    private fun file(id: String) = File(dir, "$id.pcm")

    private fun save(id: String, pcm: ShortArray) {
        require(pcm.isNotEmpty())
        val b = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.asShortBuffer().put(pcm)
        file(id).writeBytes(b.array())
    }

    /** Mirrors the clips to the shared folder. [extra]: saved, but not in the list yet. */
    private fun share(extra: List<String> = emptyList()) = runCatching {
        val to = ModuleStatus.sharedDir ?: return@runCatching
        val wanted = (list.map { it.id } + extra).associateBy { BridgeConfig.soundFile(it) }
        to.listFiles { f -> f.name.startsWith("sound_") && f.name !in wanted }?.forEach { it.delete() }
        for ((name, id) in wanted) {
            val from = file(id)
            val target = File(to, name)
            if (from.exists() && target.length() != from.length()) from.copyTo(target, overwrite = true)
            target.setReadable(true, false)
        }
    }

    private fun playLocal(s: Sound) {
        val mine = ++job
        playing = s.id
        thread(name = "VoiceDroid-sound") {
            runCatching {
                val bytes = file(s.id).readBytes()
                val format = AudioFormat.Builder().setSampleRate(SoundMaker.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                val min = AudioTrack.getMinBufferSize(SoundMaker.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val t = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(min, 9600))
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).build()
                try {
                    t.setVolume(s.gain.coerceAtMost(1f))
                    t.play()
                    var p = 0
                    while (p < bytes.size && job == mine) {
                        val n = t.write(bytes, p, minOf(4800, bytes.size - p))
                        if (n <= 0) break
                        p += n
                    }
                    if (job == mine) { t.stop(); Thread.sleep(200) } else t.pause()
                } finally { t.release() }
            }
            main.post { if (job == mine) playing = null }
        }
    }

    private fun displayName(uri: Uri): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun title(fileName: String) = Voice.cleanName(fileName.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ').replace('-', ' ')).ifEmpty { "♪" }

    /** Anything Android can play (MP3, M4A, OGG, WAV...) to mono 48 kHz, up to [MAX_SECONDS]. */
    private fun decode(uri: Uri): ShortArray {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            ex.selectTrack(track)
            val input = ex.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(input, null, null, 0)
                codec.start()
                return drain(codec, ex, input)
            } finally { codec.release() }
        } finally { ex.release() }
    }

    private fun drain(codec: MediaCodec, ex: MediaExtractor, input: MediaFormat): ShortArray {
        var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var float = false
        var mono = FloatArray(rate * 10)
        var n = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idle = 0
        while (idle < 500) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(5000)
                if (i >= 0) {
                    val size = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (size < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                    else { codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0); ex.advance() }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 5000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val f = codec.outputFormat
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            }
            if (o < 0) { idle++; continue }
            idle = 0
            val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
            b.position(info.offset).limit(info.offset + info.size)
            val frames = info.size / (channels * if (float) 4 else 2)
            if (n + frames > mono.size) mono = mono.copyOf(maxOf(mono.size * 2, n + frames))
            repeat(frames) {
                var sum = 0f
                repeat(channels) { sum += if (float) b.float else b.short / 32768f }
                mono[n++] = sum / channels
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || n >= rate * MAX_SECONDS) break
        }
        return convert(mono, n, rate)
    }

    private fun read(): List<Sound> = runCatching {
        val a = JSONArray(index.readText())
        List(a.length()) { a.getJSONObject(it) }.map { Sound(it.getString("id"), it.getString("n"), it.getString("e"), it.getDouble("g").toFloat(), it.optString("s")) }
            .filter { BridgeConfig.isSoundId(it.id) }
    }.getOrDefault(emptyList())

    private fun write() {
        val json = JSONArray().also { a -> list.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("e", it.emoji).put("g", it.gain.toDouble()).put("s", it.source)) } }.toString()
        io.execute { runCatching { index.writeText(json) } }
    }

    companion object {
        const val MAX_SECONDS = 60
        const val MAX_AT_ONCE = 100

        internal fun convert(mono: FloatArray, n: Int, rate: Int): ShortArray {
            val count = (minOf(n.toLong(), rate.toLong() * MAX_SECONDS) * SoundMaker.RATE / rate).toInt()
            val step = rate.toDouble() / SoundMaker.RATE
            return SoundMaker.normalize(DoubleArray(count) {
                val p = it * step
                val i = p.toInt()
                val a = mono[minOf(i, n - 1)]
                a + (p - i) * (mono[minOf(i + 1, n - 1)] - a)
            })
        }

        @SuppressLint("StaticFieldLeak")   // application context
        private var instance: SoundBoard? = null
        fun get(context: Context): SoundBoard = context.applicationContext.let { app ->
            instance?.takeIf { it.context === app } ?: SoundBoard(app).also { instance = it }
        }
    }
}
