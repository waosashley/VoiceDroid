package io.github.waosashley.voicedroid.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.waosashley.voicedroid.core.Voice
import io.github.waosashley.voicedroid.core.VoiceParams
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Record a sentence and hear it in any voice, or listen to yourself live. The recording stays in
 * memory and disappears with the app, unless the user shares it.
 */
class AudioLab(private val context: Context) {
    enum class Mode { IDLE, RECORDING, PLAYING, LIVE }

    var mode by mutableStateOf(Mode.IDLE); private set
    var playingId by mutableStateOf<String?>(null); private set
    var hasClip by mutableStateOf(false); private set
    var progress by mutableFloatStateOf(0f); private set
    var level by mutableFloatStateOf(0f); private set
    var failed by mutableStateOf(false)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var clip = ShortArray(0)
    @Volatile private var params = VoiceParams.NEUTRAL
    @Volatile private var job = 0   // a worker stops as soon as this is no longer its own number

    /** Changes the sound of whatever is playing right now. */
    fun update(p: VoiceParams) { params = p }

    fun stop() {
        job++
        mode = Mode.IDLE
        playingId = null
        progress = 0f
        level = 0f
    }

    private fun start(m: Mode, id: String? = null, body: (Int) -> Unit) {
        stop()
        failed = false
        val mine = job
        mode = m
        playingId = id
        thread(name = "VoiceDroid-$m") {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val ok = runCatching { body(mine) }.isSuccess
            main.post { if (job == mine) { stop(); failed = !ok } }
        }
    }

    /** Needs the microphone permission. [done] gets the measured pitch, 0 if there was no voice. */
    fun record(done: (Float) -> Unit) = start(Mode.RECORDING) { mine ->
        val max = RATE * SECONDS
        val data = ShortArray(max)
        var n = 0
        microphone().use2 { mic ->
            val block = ShortArray(BLOCK)
            while (n < max && job == mine) {
                val r = mic.read(block, 0, minOf(BLOCK, max - n))
                check(r > 0)
                block.copyInto(data, n, 0, r)
                n += r
                report(mine, n / max.toFloat(), block, r)
            }
        }
        finishRecording(data, n, done)
    }

    /** Ends the recording early and keeps what there is. */
    fun finishEarly() { if (mode == Mode.RECORDING) stop() }

    private fun finishRecording(data: ShortArray, n: Int, done: (Float) -> Unit) {
        if (n < RATE / 2) return
        val c = data.copyOf(n)
        val pitch = NativeDsp.measurePitch(c, n, RATE)
        clip = c
        main.post { hasClip = true; done(pitch) }
    }

    fun play(id: String?, p: VoiceParams, loop: Boolean = false) {
        params = p
        start(Mode.PLAYING, id) { mine ->
            val source = clip
            val out = speaker(lowLatency = false)
            engine { h, sync ->
                out.play()
                val block = ShortArray(BLOCK)
                val total = source.size + RATE / 2   // leaves room for the tail of echoes
                var pos = 0
                while (job == mine) {
                    if (pos >= total) { if (loop) pos = 0 else break }
                    for (i in block.indices) block[i] = source.getOrElse(pos + i) { 0 }
                    pos += BLOCK
                    sync()
                    NativeDsp.engineProcess(h, block, BLOCK)
                    out.write(block, 0, BLOCK)
                    report(mine, pos / total.toFloat(), block, BLOCK)
                }
                if (job == mine) out.stop() else out.pause()   // stop() plays what is left
            }
            if (job == mine) Thread.sleep(150)
            out.release()
        }
    }

    fun live(p: VoiceParams) {
        params = p
        start(Mode.LIVE) { mine ->
            microphone().use2 { mic ->
                val out = speaker(lowLatency = true)
                try {
                    engine { h, sync ->
                        out.play()
                        val block = ShortArray(BLOCK)
                        while (job == mine) {
                            val r = mic.read(block, 0, BLOCK)
                            check(r > 0)
                            sync()
                            NativeDsp.engineProcess(h, block, r)
                            out.write(block, 0, r)
                            report(mine, 0f, block, r)
                        }
                        out.pause()
                    }
                } finally { out.release() }
            }
        }
    }

    /** Without headphones the speaker would feed back into the microphone. */
    fun hasHeadphones(): Boolean {
        val types = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
        return context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }

    /** Renders the recording to a WAV file in the cache, ready to share. Blocking. */
    fun export(p: VoiceParams, name: String): File {
        val source = clip
        val out = source.copyOf(source.size + RATE / 2)
        val h = NativeDsp.engineCreate(RATE)
        try {
            NativeDsp.engineParams(h, p.toArray())
            NativeDsp.engineProcess(h, out, out.size)
        } finally { NativeDsp.engineDestroy(h) }
        val dir = File(context.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
        val safe = name.filter { it.isLetterOrDigit() || it in " -_" }.trim().ifEmpty { "voice" }
        return File(dir, "VoiceDroid $safe.wav").apply { writeBytes(wav(out)) }
    }

    private fun wav(s: ShortArray): ByteArray {
        val bytes = s.size * 2
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes)
        b.asShortBuffer().put(s)
        return b.array()
    }

    private inline fun engine(use: (Long, () -> Unit) -> Unit) {
        val h = NativeDsp.engineCreate(RATE)
        var applied: VoiceParams? = null
        try {
            use(h) { params.let { if (it !== applied) { NativeDsp.engineParams(h, it.toArray()); applied = it } } }
        } finally { NativeDsp.engineDestroy(h) }
    }

    private fun report(mine: Int, p: Float, block: ShortArray, n: Int) {
        var peak = 0
        for (i in 0 until n) peak = maxOf(peak, abs(block[i].toInt()))
        main.post { if (job == mine) { progress = p; level = peak / 32768f } }
    }

    @SuppressLint("MissingPermission")   // asked for by the screens before calling
    private fun microphone(): AudioRecord {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, BLOCK * 4))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("no microphone") }
        r.startRecording()
        return r
    }

    private inline fun AudioRecord.use2(body: (AudioRecord) -> Unit) = try { body(this) } finally { release() }

    private fun speaker(lowLatency: Boolean): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(min, BLOCK * 4))
            .apply { if (lowLatency) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) }
            .build()
    }

    companion object {
        const val RATE = 44100   // the only rate every Android device must support
        const val SECONDS = 8
        private const val BLOCK = 441
    }
}
