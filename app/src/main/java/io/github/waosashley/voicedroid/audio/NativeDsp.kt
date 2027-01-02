package io.github.waosashley.voicedroid.audio

import java.nio.ByteBuffer

/** Bridge to libvoicedroid.so (see jni.cpp). */
object NativeDsp {
    const val PCM16 = 2
    const val FLOAT = 4

    const val HOOK_FRAMEWORK = 1
    const val HOOK_AAUDIO_CALLBACK = 2
    const val HOOK_AAUDIO_READ = 4
    const val HOOK_OPENSL = 8

    init { System.loadLibrary("voicedroid") }

    // Inside hooked apps
    @JvmStatic external fun installHooks(): Int
    @JvmStatic external fun configure(enabled: Boolean, params: FloatArray)
    /** [path]: raw 16-bit mono 48 kHz. Loads the whole file, so not on the main thread. */
    @JvmStatic external fun playSound(path: String, gain: Float): Boolean
    @JvmStatic external fun stopSound()
    @JvmStatic external fun framesProcessed(path: Int): Long
    @JvmStatic external fun streamCreate(sampleRate: Int, channels: Int): Long
    @JvmStatic external fun streamDestroy(handle: Long)
    @JvmStatic external fun streamProcessArray(handle: Long, array: Any, arrayBytes: Int, offset: Int, size: Int, format: Int)
    @JvmStatic external fun streamProcessBuffer(handle: Long, buffer: ByteBuffer, size: Int, format: Int)

    // Inside the VoiceDroid app
    @JvmStatic external fun engineCreate(sampleRate: Int): Long
    @JvmStatic external fun engineDestroy(handle: Long)
    @JvmStatic external fun engineParams(handle: Long, params: FloatArray)
    @JvmStatic external fun engineProcess(handle: Long, data: ShortArray, frames: Int)
    @JvmStatic external fun measurePitch(data: ShortArray, frames: Int, sampleRate: Int): Float
}
