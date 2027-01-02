package io.github.waosashley.voicedroid.hook

import android.annotation.SuppressLint
import android.app.Application
import android.app.Instrumentation
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import io.github.waosashley.voicedroid.BuildConfig
import io.github.waosashley.voicedroid.audio.NativeDsp
import io.github.waosashley.voicedroid.core.BridgeConfig
import io.github.waosashley.voicedroid.core.VoiceParams
import io.github.waosashley.voicedroid.system.StatusReceiver
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Entry point that LSPosed / Vector runs inside the apps chosen by the user, and only in those.
 *
 * It changes the microphone audio the app receives, in memory and inside the app's own process. It
 * does not read messages, does not touch the network and does not store any audio.
 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName == BuildConfig.APPLICATION_ID) {
            // Our own app: only tell it that the module is active.
            val status = XposedHelpers.findClass("io.github.waosashley.voicedroid.system.ModuleStatus", lpparam.classLoader)
            XposedHelpers.setStaticBooleanField(status, "active", true)
            XposedHelpers.setStaticObjectField(status, "sharedDir", prefs.file.parentFile)
            return
        }
        // A process can host several packages; the first one is the app the user chose.
        if (!lpparam.isFirstApplication || started) return
        started = true
        packageName = lpparam.packageName
        processName = lpparam.processName
        try {
            refresh()
            hookAudioRecord()
            nativeHooks = NativeDsp.installHooks()
            hookApplicationStart()
            watchMediaRecorder()
        } catch (t: Throwable) {
            // Whatever goes wrong, the app must keep working with its normal microphone.
            XposedBridge.log("VoiceDroid: not active in $packageName")
            XposedBridge.log(t)
        }
    }

    /** One per AudioRecord. */
    private class Session(record: AudioRecord) {
        val format = when (record.audioFormat) {
            AudioFormat.ENCODING_PCM_16BIT -> NativeDsp.PCM16
            AudioFormat.ENCODING_PCM_FLOAT -> NativeDsp.FLOAT
            else -> 0
        }
        // Internal audio (screen recorders) and call downlink are not the user's voice.
        private val usable = format != 0 && record.state == AudioRecord.STATE_INITIALIZED &&
            record.audioSource != MediaRecorder.AudioSource.REMOTE_SUBMIX &&
            record.audioSource != MediaRecorder.AudioSource.VOICE_DOWNLINK
        private var handle = if (usable) NativeDsp.streamCreate(record.sampleRate, record.channelCount) else 0L

        @Synchronized fun array(a: Any, bytes: Int, offset: Int, size: Int) {
            if (handle != 0L) NativeDsp.streamProcessArray(handle, a, bytes, offset, size, format)
        }
        @Synchronized fun buffer(b: ByteBuffer, size: Int) {
            if (handle != 0L) NativeDsp.streamProcessBuffer(handle, b, size, format)
        }
        @Synchronized fun close() {
            if (handle != 0L) NativeDsp.streamDestroy(handle)
            handle = 0
        }
        @Suppress("unused") protected fun finalize() = close()
    }

    private fun session(record: Any): Session =
        XposedHelpers.getAdditionalInstanceField(record, FIELD) as? Session
            ?: Session(record as AudioRecord).also { XposedHelpers.setAdditionalInstanceField(record, FIELD, it) }

    private fun hookAudioRecord() {
        val int = Int::class.javaPrimitiveType!!
        // The shorter overloads of read() all end up in one of these four.
        afterRead(ByteArray::class.java, int, int, int) { p, n ->
            val a = p.args[0] as ByteArray
            session(p.thisObject).array(a, a.size, p.args[1] as Int, n)
        }
        afterRead(ShortArray::class.java, int, int, int) { p, n ->
            val a = p.args[0] as ShortArray
            session(p.thisObject).array(a, a.size * 2, (p.args[1] as Int) * 2, n * 2)
        }
        afterRead(FloatArray::class.java, int, int, int) { p, n ->
            val a = p.args[0] as FloatArray
            session(p.thisObject).array(a, a.size * 4, (p.args[1] as Int) * 4, n * 4)
        }
        // AudioRecord always writes from the start of a direct buffer, whatever its position.
        afterRead(ByteBuffer::class.java, int, int) { p, n -> session(p.thisObject).buffer(p.args[0] as ByteBuffer, n) }

        XposedBridge.hookAllMethods(AudioRecord::class.java, "startRecording", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) = refresh()
        })
        XposedBridge.hookAllMethods(AudioRecord::class.java, "release", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                (XposedHelpers.removeAdditionalInstanceField(param.thisObject, FIELD) as? Session)?.close()
            }
        })
    }

    /** Recordings made by Android on the app's behalf never pass through here: at least say so. */
    private fun watchMediaRecorder() = runCatching {
        XposedHelpers.findAndHookMethod(MediaRecorder::class.java, "setAudioSource", Int::class.javaPrimitiveType, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) { if (!param.hasThrowable()) recorders++ }
        })
    }.onFailure(XposedBridge::log)

    private inline fun afterRead(vararg types: Class<*>, crossinline change: (XC_MethodHook.MethodHookParam, Int) -> Unit) {
        XposedHelpers.findAndHookMethod(AudioRecord::class.java, "read", *types, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val n = param.result as? Int ?: return
                if (n > 0 && (active || SystemClock.elapsedRealtime() < soundUntil)) change(param, n)
            }
        })
    }

    /** Listens for "the user picked another voice", so that it changes in the middle of a call. */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")   // the flag only exists from Android 13 on
    private fun hookApplicationStart() {
        XposedHelpers.findAndHookMethod(Instrumentation::class.java, "callApplicationOnCreate", Application::class.java, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val app = param.args[0] as Application
                if (registered) return
                registered = true
                runCatching {
                    val filter = IntentFilter(BridgeConfig.ACTION_SYNC).apply { addAction(BridgeConfig.ACTION_SOUND) }
                    // Only VoiceDroid holds this signature permission, so nobody else can send this.
                    if (Build.VERSION.SDK_INT >= 33)
                        app.registerReceiver(receiver, filter, BridgeConfig.PERMISSION, null, Context.RECEIVER_EXPORTED)
                    else
                        app.registerReceiver(receiver, filter, BridgeConfig.PERMISSION, null)
                }.onFailure(XposedBridge::log)
            }
        })
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BridgeConfig.ACTION_SOUND) return sound(intent)
            refresh()
            @Suppress("DEPRECATION")
            val reply = intent.getParcelableExtra<PendingIntent>(BridgeConfig.EXTRA_REPLY) ?: return
            runCatching {
                reply.send(context, 0, Intent()
                    .putExtra(StatusReceiver.PACKAGE, packageName)
                    .putExtra(StatusReceiver.PROCESS, processName)
                    .putExtra(StatusReceiver.HOOKS, nativeHooks)
                    .putExtra(StatusReceiver.RECORDERS, recorders)
                    .putExtra(StatusReceiver.FRAMES, LongArray(3) { NativeDsp.framesProcessed(it) }))
            }
        }
    }

    companion object {
        private const val FIELD = "voicedroid"
        private var started = false
        private var registered = false
        private var packageName = ""
        private var processName = ""
        private var nativeHooks = 0
        @Volatile private var recorders = 0
        @Volatile private var active = false
        /** Until when the soundboard may have something to say; the exact end is up to the native side. */
        @Volatile private var soundUntil = 0L
        private val loader by lazy { Executors.newSingleThreadExecutor() }

        private fun sound(intent: Intent) {
            val id = intent.getStringExtra(BridgeConfig.EXTRA_SOUND)
            if (id == null) {
                soundUntil = 0
                NativeDsp.stopSound()
            } else if (BridgeConfig.isSoundId(id)) loader.execute {
                runCatching {
                    val file = File(prefs.file.parentFile, BridgeConfig.soundFile(id))
                    if (NativeDsp.playSound(file.path, intent.getFloatExtra(BridgeConfig.EXTRA_GAIN, 1f)))
                        soundUntil = SystemClock.elapsedRealtime() + 65_000
                }.onFailure(XposedBridge::log)
            }
        }

        private val prefs by lazy { XSharedPreferences(BuildConfig.APPLICATION_ID, BridgeConfig.PREFS) }

        private fun refresh() {
            runCatching {
                prefs.reload()
                val params = BridgeConfig.parse(prefs.getString(BridgeConfig.KEY, null)).forPackage(packageName)
                NativeDsp.configure(params != null, (params ?: VoiceParams.NEUTRAL).toArray())
                active = params != null
            }.onFailure(XposedBridge::log)
        }
    }
}
