package com.pintagrama.core.audio

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Builds test signals so the transcribers can be checked against audio whose notes are known exactly. */
internal object TestAudio {
    const val SR = Pyin.SAMPLE_RATE

    fun hz(midi: Double, tuning: Double = 440.0) = tuning * 2.0.pow((midi - 69.0) / 12.0)

    /** A note-like tone: a few harmonics with a quick attack and a decay that keeps going while held. */
    class Tone(
        val midi: Double,
        val start: Double,
        val duration: Double,
        val amplitude: Double = 0.4,
        val vibratoCents: Double = 0.0,
        val vibratoHz: Double = 5.5,
        val tuning: Double = 440.0,
        /** Fraction of the level left at the end of the note (1 = no decay). */
        val sustain: Double = 0.7,
    )

    fun render(tones: List<Tone>, seconds: Double, noise: Double = 0.0, seed: Long = 7): FloatArray {
        val n = (seconds * SR).toInt()
        val out = DoubleArray(n)
        for (t in tones) {
            val from = (t.start * SR).toInt()
            val count = (t.duration * SR).toInt()
            var phase = 0.0
            for (i in 0 until count) {
                val idx = from + i
                if (idx >= n) break
                val time = i.toDouble() / SR
                val cents = t.vibratoCents * sin(2 * PI * t.vibratoHz * time)
                val f = hz(t.midi + cents / 100.0, t.tuning)
                phase += 2 * PI * f / SR
                val attack = (time / 0.01).coerceAtMost(1.0)
                val release = ((t.duration - time) / 0.02).coerceIn(0.0, 1.0)
                val decay = 1.0 - (1.0 - t.sustain) * (time / t.duration)
                val env = attack * release * decay
                var s = 0.0
                for (h in 1..5) s += sin(h * phase) / h
                out[idx] += t.amplitude * env * s / 1.6
            }
        }
        val rnd = Random(seed)
        return FloatArray(n) { (out[it] + noise * (rnd.nextGaussian())).toFloat() }
    }

    /** Frequency of the median voiced frame in [fromSec, toSec]. */
    fun medianHz(frames: List<PitchFrame>, fromSec: Double, toSec: Double): Double {
        val v = frames.filter { it.time in fromSec..toSec && it.hz > 0 }.map { it.hz }.sorted()
        return if (v.isEmpty()) 0.0 else v[v.size / 2]
    }

    fun centsOff(actual: Double, expected: Double) = 1200.0 * abs(log2(actual / expected))

    fun peak(x: FloatArray) = x.fold(0f) { m, v -> max(m, abs(v)) }
}
