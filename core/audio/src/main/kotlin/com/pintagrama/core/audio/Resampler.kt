package com.pintagrama.core.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Sample rate conversion with a windowed-sinc low-pass filter, so downsampling does not alias. */
object Resampler {
    /** Half-width of the filter in output-rate samples; more means sharper but slower. */
    private const val LOBES = 12

    fun resample(input: FloatArray, from: Int, to: Int): FloatArray {
        require(from > 0 && to > 0) { "Frecuencia de muestreo no válida" }
        if (from == to || input.isEmpty()) return input.copyOf()
        val ratio = from.toDouble() / to                    // input samples per output sample
        val outLength = (input.size / ratio).toInt()
        val cutoff = min(1.0, 1.0 / ratio) * 0.96          // fraction of the input Nyquist that is kept
        val half = ceil(LOBES / cutoff).toInt()
        val out = FloatArray(outLength)
        for (i in 0 until outLength) {
            val center = i * ratio
            val first = max(0, floor(center).toInt() - half + 1)
            val last = min(input.size - 1, floor(center).toInt() + half)
            var acc = 0.0
            var norm = 0.0
            for (k in first..last) {
                val d = k - center
                val x = d * cutoff
                val sinc = if (abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
                val window = 0.5 + 0.5 * cos(PI * d / half)          // Hann
                val w = sinc * window
                acc += input[k] * w
                norm += w
            }
            out[i] = if (norm > 1e-9) (acc / norm).toFloat() else 0f
        }
        return out
    }

    private fun abs(v: Double) = if (v < 0) -v else v

    /**
     * Brings a quiet recording up to a usable level (peak 0.9, never more than [maxGain] times) so the detectors'
     * thresholds make sense. Silence is returned unchanged.
     */
    fun normalise(x: FloatArray, maxGain: Float = 30f): FloatArray {
        var peak = 0f
        for (v in x) peak = max(peak, kotlin.math.abs(v))
        if (peak < 1e-4f) return x
        val gain = min(maxGain, 0.9f / peak)
        return FloatArray(x.size) { x[it] * gain }
    }

    /** Averages interleaved [channels] into one mono signal. */
    fun toMono(interleaved: FloatArray, channels: Int): FloatArray {
        if (channels <= 1) return interleaved
        val frames = interleaved.size / channels
        return FloatArray(frames) { f ->
            var s = 0f
            for (c in 0 until channels) s += interleaved[f * channels + c]
            s / channels
        }
    }
}
