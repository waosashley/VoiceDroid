package io.github.waosashley.voicedroid.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** The included sounds are computed here from scratch, so nobody else has rights over them. */
object SoundMaker {
    const val RATE = 48000

    private fun make(seconds: Double, f: (Double) -> Double): ShortArray {
        val n = (seconds * RATE).toInt()
        val x = DoubleArray(n) { i ->
            val edge = minOf(1.0, i / 200.0, (n - i) / 400.0)   // no clicks at the ends
            f(i / RATE.toDouble()) * edge
        }
        return normalize(x)
    }

    fun normalize(x: DoubleArray, peak: Double = 0.8): ShortArray {
        val top = x.maxOfOrNull { abs(it) } ?: 0.0
        val g = if (top > 1e-4) peak / top else 0.0
        return ShortArray(x.size) { (x[it] * g * 32767).roundToInt().toShort() }
    }

    private fun tone(hz: Double, t: Double) = sin(2 * PI * hz * t)
    private fun saw(hz: Double, t: Double) = (1..12).sumOf { tone(hz * it, t) / it }
    private fun hit(t: Double, at: Double, decay: Double) = if (t < at) 0.0 else exp(-(t - at) * decay)

    fun bleep() = make(0.9) { tone(1000.0, it) }
    fun horn() = make(1.1) { t -> saw(311.0, t) + saw(392.0, t) + saw(466.0, t) }
    fun laser(): ShortArray {
        var phase = 0.0
        return make(0.45) { t -> phase += (250 + 2600 * exp(-t * 9)) / RATE; sin(2 * PI * phase) * exp(-t * 5) }
    }
    fun error() = make(0.75) { t -> if (t < 0.25) saw(220.0, t) else if (t < 0.32) 0.0 else saw(155.0, t) }

    fun rimshot(): ShortArray {
        val r = Random(1)
        fun drum(t: Double, at: Double, hz: Double) = tone(hz + 90 * hit(t, at, 30.0), t - at) * hit(t, at, 16.0)
        return make(1.6) { t ->
            val noise = r.nextDouble(-1.0, 1.0)
            drum(t, 0.0, 190.0) + drum(t, 0.17, 120.0) + 0.4 * noise * (hit(t, 0.0, 70.0) * 0.6 + hit(t, 0.48, 5.0))
        }
    }

    fun applause(): ShortArray {
        val r = Random(2)
        val x = DoubleArray((3.2 * RATE).toInt())
        repeat(900) {   // each clap is a short burst of filtered noise
            val t = r.nextDouble(0.0, 3.0)
            val loud = r.nextDouble(0.2, 1.0) * minOf(1.0, t * 4) * minOf(1.0, (3.1 - t) * 0.9)
            val tone = r.nextDouble(0.15, 0.5)
            var low = 0.0
            val start = (t * RATE).toInt()
            for (i in 0 until 1100) {
                if (start + i >= x.size) break
                low += tone * (r.nextDouble(-1.0, 1.0) - low)
                x[start + i] += low * loud * exp(-i / 170.0)
            }
        }
        return normalize(x)
    }

    fun crickets() = make(3.0) { t ->
        val chirp = t % 0.75
        val pulses = if (chirp < 0.3) max(0.0, sin(2 * PI * 28 * chirp)).pow(2) else 0.0
        tone(4300.0, t) * pulses + 0.4 * tone(3900.0, t) * (if ((t + 0.4) % 1.1 < 0.25) max(0.0, sin(2 * PI * 24 * t)).pow(2) else 0.0)
    }

    fun tada() = make(1.5) { t ->
        val chord = { at: Double, d: Double -> hit(t, at, d) * (saw(523.25, t) + saw(659.25, t) + saw(783.99, t) + saw(261.63, t)) }
        if (t < 0.16) chord(0.0, 6.0) else chord(0.16, 2.2)
    }

    fun boing(): ShortArray {
        var phase = 0.0
        return make(0.9) { t -> phase += (170 + 130 * t + 75 * sin(2 * PI * 13 * t) * exp(-t * 2)) / RATE; (sin(2 * PI * phase) + 0.4 * sin(4 * PI * phase)) * exp(-t * 3.5) }
    }
}
