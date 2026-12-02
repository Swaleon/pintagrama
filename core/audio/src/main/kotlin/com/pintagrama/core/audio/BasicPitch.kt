package com.pintagrama.core.audio

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Frame-by-frame output of the Basic Pitch network for one window: activations of the 88 piano keys. */
class ModelOutput(val note: Array<FloatArray>, val onset: Array<FloatArray>)

/** Runs the neural network on one window of exactly [BasicPitch.WINDOW_SAMPLES] samples. */
fun interface ActivationModel {
    fun run(window: FloatArray): ModelOutput
}

/**
 * Polyphonic transcription with Spotify's Basic Pitch network. The network itself runs on the device
 * (TensorFlow Lite); everything around it lives here so it can be tested: cutting the audio into the
 * overlapping windows the network expects, stitching its outputs back together with exact times, and
 * turning key activations into notes.
 */
object BasicPitch {
    const val SAMPLE_RATE = 22050
    const val WINDOW_SAMPLES = 43844
    const val FFT_HOP = 256
    const val FRAMES_PER_WINDOW = 172
    const val N_PITCHES = 88
    const val MIDI_OFFSET = 21
    const val FRAME_SECONDS = FFT_HOP.toDouble() / SAMPLE_RATE

    private const val OVERLAP_SAMPLES = 7680
    private const val HOP_SAMPLES = WINDOW_SAMPLES - OVERLAP_SAMPLES
    private const val OVERLAP_FRAMES = OVERLAP_SAMPLES / FFT_HOP         // 30
    private const val TRIM = OVERLAP_FRAMES / 2                         // frames dropped at each side of a window

    class Params(
        val onsetThreshold: Float = 0.5f,
        val frameThreshold: Float = 0.3f,
        /** Notes shorter than this many frames (1 frame = 11.6 ms) are discarded. */
        val minNoteFrames: Int = 8,
        /** Frames the activation may stay below the threshold without ending the note. */
        val energyTolerance: Int = 11,
        /** Also keep notes that never got a clear onset (legato continuations, soft starts). */
        val melodia: Boolean = true,
        /**
         * Drop weak notes that sit on a harmonic (octave, octave+fifth, two octaves...) of a clearly louder
         * note sounding at the same time: they are overtones of that note, not extra notes.
         */
        val suppressHarmonics: Boolean = true,
    )

    /** Distances in semitones of harmonics 2, 3, 4, 5 and 6 above the fundamental. */
    private val HARMONIC_INTERVALS = intArrayOf(12, 19, 24, 28, 31)

    /** Activations of the whole recording with the time of every frame in seconds. */
    class Activations(val frameTimes: DoubleArray, val note: Array<FloatArray>, val onset: Array<FloatArray>) {
        val frames: Int get() = frameTimes.size
    }

    /** Number of times [model] will be called for [audioSamples] samples (for progress bars). */
    fun windowCount(audioSamples: Int): Int =
        max(1, ceil((audioSamples + OVERLAP_SAMPLES / 2).toDouble() / HOP_SAMPLES).toInt())

    /** Runs [model] over [audio] (mono, [SAMPLE_RATE]) and stitches the windows together. */
    fun activations(audio: FloatArray, model: ActivationModel, onProgress: (Float) -> Unit = {}): Activations {
        val padded = FloatArray(OVERLAP_SAMPLES / 2 + audio.size)
        System.arraycopy(audio, 0, padded, OVERLAP_SAMPLES / 2, audio.size)
        val windows = windowCount(audio.size)
        val times = ArrayList<Double>()
        val notes = ArrayList<FloatArray>()
        val onsets = ArrayList<FloatArray>()
        val seconds = audio.size.toDouble() / SAMPLE_RATE
        val window = FloatArray(WINDOW_SAMPLES)
        for (w in 0 until windows) {
            val start = w * HOP_SAMPLES
            window.fill(0f)
            val count = min(WINDOW_SAMPLES, padded.size - start)
            if (count > 0) System.arraycopy(padded, start, window, 0, count)
            val out = model.run(window)
            val last = out.note.size - TRIM
            for (j in TRIM until last) {
                // Frame j of this window starts (start + j*hop) samples into the padded signal.
                val time = (start + j * FFT_HOP - OVERLAP_SAMPLES / 2).toDouble() / SAMPLE_RATE
                if (time >= seconds) break
                times += time
                notes += out.note[j]
                onsets += out.onset[j]
            }
            onProgress((w + 1).toFloat() / windows)
        }
        return Activations(times.toDoubleArray(), notes.toTypedArray(), onsets.toTypedArray())
    }

    /** Port of Basic Pitch's note creation: onset peaks start notes that last while the key stays active. */
    fun notes(a: Activations, p: Params = Params()): List<DetectedNote> {
        val frames = a.frames
        if (frames < 3) return emptyList()
        val remaining = Array(frames) { a.note[it].copyOf() }
        val original = a.note
        val found = ArrayList<Triple<Int, Int, Int>>()          // start frame, end frame (exclusive), pitch index
        val amplitudes = ArrayList<Float>()

        // Onset peaks, latest first so a note claims its frames before an earlier one could reach them.
        val peaks = ArrayList<Pair<Int, Int>>()
        for (pitch in 0 until N_PITCHES) {
            for (t in 1 until frames - 1) {
                val o = a.onset[t][pitch]
                if (o >= p.onsetThreshold && o > a.onset[t - 1][pitch] && o > a.onset[t + 1][pitch]) peaks += t to pitch
            }
        }
        peaks.sortByDescending { it.first }
        for ((t, pitch) in peaks) {
            if (t >= frames - 1) continue
            var i = t + 1
            var k = 0
            while (i < frames - 1 && k < p.energyTolerance) {
                if (remaining[i][pitch] < p.frameThreshold) k++ else k = 0
                i++
            }
            i -= k
            if (i - t <= p.minNoteFrames) continue
            claim(remaining, t, i, pitch)
            found += Triple(t, i, pitch)
            amplitudes += mean(original, t, i, pitch)
        }

        if (p.melodia) {
            while (true) {
                var best = 0f
                var bt = -1
                var bp = -1
                for (t in 0 until frames) for (pitch in 0 until N_PITCHES) {
                    if (remaining[t][pitch] > best) { best = remaining[t][pitch]; bt = t; bp = pitch }
                }
                if (best <= p.frameThreshold) break
                remaining[bt][bp] = 0f
                // Forward.
                var i = bt + 1
                var k = 0
                while (i < frames - 1 && k < p.energyTolerance) {
                    if (remaining[i][bp] < p.frameThreshold) k++ else k = 0
                    claimOne(remaining, i, bp)
                    i++
                }
                val end = i - 1 - k
                // Backward.
                i = bt - 1
                k = 0
                while (i > 0 && k < p.energyTolerance) {
                    if (remaining[i][bp] < p.frameThreshold) k++ else k = 0
                    claimOne(remaining, i, bp)
                    i--
                }
                val start = i + 1 + k
                if (end - start <= p.minNoteFrames) continue
                found += Triple(start, end, bp)
                amplitudes += mean(original, start, end, bp)
            }
        }

        val notes = found.indices.map { n ->
            val (s, e, pitch) = found[n]
            val endTime = if (e < frames) a.frameTimes[e] else a.frameTimes[frames - 1] + FRAME_SECONDS
            DetectedNote(
                startSec = a.frameTimes[s],
                endSec = endTime,
                midi = pitch + MIDI_OFFSET,
                velocity = (amplitudes[n] * 127f).toInt().coerceIn(1, 127),
            )
        }.sortedWith(compareBy({ it.startSec }, { it.midi }))
        return if (p.suppressHarmonics) removeOvertones(notes) else notes
    }

    /** Removes notes that are weak overtones of a louder lower note sounding during most of their length. */
    fun removeOvertones(notes: List<DetectedNote>): List<DetectedNote> = notes.filter { n ->
        notes.none { low ->
            low !== n && n.midi - low.midi in HARMONIC_INTERVALS.toList() &&
                n.velocity < low.velocity * 0.75 &&
                overlap(n, low) >= 0.6 * n.duration
        }
    }

    private fun overlap(a: DetectedNote, b: DetectedNote): Double =
        max(0.0, min(a.endSec, b.endSec) - max(a.startSec, b.startSec))

    /** Silences the key (and its neighbours, which share most of its energy) for the frames of a note. */
    private fun claim(frames: Array<FloatArray>, from: Int, to: Int, pitch: Int) {
        for (t in from until to) claimOne(frames, t, pitch)
    }

    private fun claimOne(frames: Array<FloatArray>, t: Int, pitch: Int) {
        frames[t][pitch] = 0f
        if (pitch < N_PITCHES - 1) frames[t][pitch + 1] = 0f
        if (pitch > 0) frames[t][pitch - 1] = 0f
    }

    private fun mean(frames: Array<FloatArray>, from: Int, to: Int, pitch: Int): Float {
        var s = 0f
        for (t in from until to) s += frames[t][pitch]
        return if (to > from) s / (to - from) else 0f
    }

    fun transcribe(audio: FloatArray, model: ActivationModel, params: Params = Params(), onProgress: (Float) -> Unit = {}): List<DetectedNote> =
        notes(activations(audio, model, onProgress), params)
}
