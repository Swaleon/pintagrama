package com.pintagrama.core.audio

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One analysis frame of a pitch track: [hz] is 0 when nothing pitched was heard. */
class PitchFrame(val time: Double, val hz: Double, val rms: Float)

/** A note found in audio, before it is fitted to a rhythmic grid. */
data class DetectedNote(
    val startSec: Double,
    val endSec: Double,
    val midi: Int,
    /** 1..127, from the loudness of the note. */
    val velocity: Int,
) {
    val duration: Double get() = endSec - startSec
}

/**
 * Probabilistic YIN (pYIN) pitch tracker for one voice or instrument. Candidates from YIN at many thresholds
 * are weighted by how plausible each threshold is, then a Viterbi search over pitch bins picks the smoothest
 * track and decides which frames are voiced. Input must be mono at [SAMPLE_RATE].
 */
class Pyin(
    private val tuningHz: Double = 440.0,
    /** Lowest and highest pitch searched. Bass lines need [fminHz] around 35 Hz. */
    private val fminHz: Double = 65.0,
    private val fmaxHz: Double = 1050.0,
) {

    companion object {
        const val SAMPLE_RATE = 22050
        const val HOP = 441                      // 20 ms
        private const val BINS_PER_SEMITONE = 5
        private const val SILENCE_RMS = 0.004f
        private const val LOUD_RMS = 0.02f
        private const val MAX_JUMP_BINS = 24
    }

    private val tauMin = (SAMPLE_RATE / fmaxHz).toInt()
    private val tauMax = (SAMPLE_RATE / fminHz).toInt()

    /** Analysis window: at least two periods of the lowest pitch. */
    private val window = max(768, (tauMax * 2.2).toInt())

    private val lowMidi = floor(69.0 + 12.0 * log2(fminHz / tuningHz)) - 1.0
    private val highMidi = ceil(69.0 + 12.0 * log2(fmaxHz / tuningHz)) + 1.0
    private val nBins = ((highMidi - lowMidi) * BINS_PER_SEMITONE).toInt() + 1
    private val unvoiced = nBins

    // Weights of the YIN thresholds, Beta(2, 8): a little more tolerant than the classic pYIN prior so that
    // a clearly audible but noisy note is not mistaken for silence.
    private val thresholds = DoubleArray(20) { 0.025 + it * 0.025 }
    private val thresholdWeights: DoubleArray = run {
        val w = DoubleArray(thresholds.size) { thresholds[it] * (1 - thresholds[it]).pow(7.0) }
        val s = w.sum()
        DoubleArray(w.size) { w[it] / s }
    }

    private class Candidate(val hz: Double, val probability: Double)

    private fun midiOf(hz: Double) = 69.0 + 12.0 * log2(hz / tuningHz)
    private fun hzOf(midi: Double) = tuningHz * 2.0.pow((midi - 69.0) / 12.0)
    private fun binOf(midi: Double) = if (midi.isNaN()) 0 else ((midi - lowMidi) * BINS_PER_SEMITONE).roundToInt()
    private fun midiOfBin(bin: Int) = lowMidi + bin.toDouble() / BINS_PER_SEMITONE

    /** Tracks the pitch of [x] (mono, [SAMPLE_RATE]) every [HOP] samples. */
    fun track(x: FloatArray, onProgress: (Float) -> Unit = {}): List<PitchFrame> {
        val nFrames = x.size / HOP + 1
        val candidates = ArrayList<List<Candidate>>(nFrames)
        val rms = FloatArray(nFrames)
        val silent = BooleanArray(nFrames)
        val buffer = FloatArray(window + tauMax + 2)
        val diff = DoubleArray(tauMax + 2)
        val cmnd = DoubleArray(tauMax + 2)

        for (f in 0 until nFrames) {
            val start = f * HOP - (window + tauMax) / 2
            for (i in buffer.indices) {
                val idx = start + i
                buffer[i] = if (idx in x.indices) x[idx] else 0f
            }
            var e = 0.0
            val mid = tauMax / 2
            for (j in 0 until window) e += buffer[mid + j] * buffer[mid + j]
            rms[f] = sqrt(e / window).toFloat()
            silent[f] = rms[f] < SILENCE_RMS
            candidates += if (silent[f]) emptyList() else candidatesOf(buffer, diff, cmnd)
            if (f % 200 == 0) onProgress(0.5f * f / nFrames)
        }
        val path = viterbi(candidates, silent, rms) { onProgress(0.5f + 0.5f * it) }

        return List(nFrames) { f ->
            val state = path[f]
            val hz = if (state == unvoiced) 0.0 else {
                val binMidi = midiOfBin(state)
                // Keep the exact YIN estimate when it agrees with the chosen bin; it is finer than the bin grid.
                candidates[f].minByOrNull { abs(midiOf(it.hz) - binMidi) }
                    ?.takeIf { abs(midiOf(it.hz) - binMidi) < 0.5 }?.hz ?: hzOf(binMidi)
            }
            PitchFrame(f * HOP.toDouble() / SAMPLE_RATE, hz, rms[f])
        }
    }

    /** YIN difference function, normalised, and the pitch candidates it offers at every threshold. */
    private fun candidatesOf(buffer: FloatArray, diff: DoubleArray, cmnd: DoubleArray): List<Candidate> {
        for (tau in 1..tauMax) {
            var s = 0.0
            val a = 0
            val b = tau
            for (j in 0 until window) {
                val d = (buffer[a + j] - buffer[b + j]).toDouble()
                s += d * d
            }
            diff[tau] = s
        }
        cmnd[0] = 1.0
        var running = 0.0
        for (tau in 1..tauMax) {
            running += diff[tau]
            cmnd[tau] = if (running > 0) diff[tau] * tau / running else 1.0
        }

        val byTau = HashMap<Int, Double>()
        var globalMin = tauMin
        for (tau in tauMin..tauMax) if (cmnd[tau] < cmnd[globalMin]) globalMin = tau
        for ((k, th) in thresholds.withIndex()) {
            var tau = tauMin
            var found = -1
            while (tau < tauMax) {
                if (cmnd[tau] < th) {
                    while (tau + 1 < tauMax && cmnd[tau + 1] < cmnd[tau]) tau++
                    found = tau
                    break
                }
                tau++
            }
            if (found > 0) byTau.merge(found, thresholdWeights[k]) { a, b -> a + b }
            else byTau.merge(globalMin, thresholdWeights[k] * 0.01) { a, b -> a + b }
        }
        return byTau.map { (tau, p) ->
            val refined = if (tau in 2 until tauMax) {
                val a = cmnd[tau - 1]
                val b = cmnd[tau]
                val c = cmnd[tau + 1]
                val denom = 2.0 * (a - 2.0 * b + c)
                if (abs(denom) > 1e-12) tau + ((a - c) / denom).coerceIn(-1.0, 1.0) else tau.toDouble()
            } else tau.toDouble()
            Candidate(SAMPLE_RATE / refined, p)
        }.filter { it.hz.isFinite() && it.hz > 0.0 }
    }

    private fun viterbi(
        candidates: List<List<Candidate>>,
        silent: BooleanArray,
        rms: FloatArray,
        onProgress: (Float) -> Unit,
    ): IntArray {
        val n = candidates.size
        val states = nBins + 1
        val back = Array(n) { IntArray(states) }
        var prev = DoubleArray(states) { Double.NEGATIVE_INFINITY }
        var cur = DoubleArray(states)
        val eps = 1e-6

        // Transition costs (log domain): voiced neighbours within MAX_JUMP_BINS, plus switching voicing.
        val stay = ln(0.99)
        val toUnvoiced = ln(0.01)
        val fromUnvoiced = ln(0.01 / nBins)
        val triangle = DoubleArray(MAX_JUMP_BINS + 1) { max(0.0, 1.0 - it.toDouble() / MAX_JUMP_BINS) }
        val triangleSum = triangle[0] + 2 * triangle.drop(1).sum()
        val jumpLog = DoubleArray(MAX_JUMP_BINS + 1) { ln(triangle[it] / triangleSum + 1e-12) }

        fun emission(f: Int): DoubleArray {
            val e = DoubleArray(states)
            if (silent[f]) {
                for (b in 0 until nBins) e[b] = eps
                e[unvoiced] = 1.0
                return e
            }
            var voiced = 0.0
            for (b in 0 until nBins) e[b] = eps
            for (c in candidates[f]) {
                val b = binOf(midiOf(c.hz))
                voiced += c.probability
                for (db in -3..3) {
                    val k = b + db
                    if (k in 0 until nBins) e[k] += c.probability * exp(-db * db / 2.0)
                }
            }
            // A frame that is clearly loud is probably a note even if YIN is unsure because of noise.
            e[unvoiced] = max(eps, 1.0 - voiced) * (if (rms[f] > LOUD_RMS) 0.4 else 1.0)
            return e
        }

        run {
            val e = emission(0)
            for (s in 0 until states) prev[s] = ln(1.0 / states) + ln(e[s])
        }
        for (f in 1 until n) {
            val e = emission(f)
            for (s in 0 until nBins) {
                var best = Double.NEGATIVE_INFINITY
                var arg = unvoiced
                for (d in -MAX_JUMP_BINS..MAX_JUMP_BINS) {
                    val p = s + d
                    if (p < 0 || p >= nBins) continue
                    val v = prev[p] + stay + jumpLog[abs(d)]
                    if (v > best) { best = v; arg = p }
                }
                val viaUnvoiced = prev[unvoiced] + fromUnvoiced
                if (viaUnvoiced > best) { best = viaUnvoiced; arg = unvoiced }
                cur[s] = best + ln(e[s])
                back[f][s] = arg
            }
            var best = prev[unvoiced] + stay
            var arg = unvoiced
            for (p in 0 until nBins) {
                val v = prev[p] + toUnvoiced
                if (v > best) { best = v; arg = p }
            }
            cur[unvoiced] = best + ln(e[unvoiced])
            back[f][unvoiced] = arg
            val swap = prev; prev = cur; cur = swap
            if (f % 400 == 0) onProgress(f.toFloat() / n)
        }
        val path = IntArray(n)
        var s = prev.indices.maxByOrNull { prev[it] } ?: unvoiced
        for (f in n - 1 downTo 0) {
            path[f] = s
            if (f > 0) s = back[f][s]
        }
        return path
    }
}

/** Turns a pitch track into separate notes: splits on pitch changes, silences and fresh attacks. */
object NoteSegmenter {
    private const val MIN_FRAMES = 4              // shortest note kept: 80 ms
    private const val SWITCH_FRAMES = 3           // frames on a new pitch before we believe it
    private const val GAP_FRAMES = 3              // silence that ends a note
    private const val HYSTERESIS = 0.7            // semitones a pitch must stray before a change is considered

    fun segment(frames: List<PitchFrame>, tuningHz: Double = 440.0): List<DetectedNote> {
        if (frames.isEmpty()) return emptyList()
        val hopSec = if (frames.size > 1) frames[1].time - frames[0].time else 0.02
        val midi = DoubleArray(frames.size) { i ->
            if (frames[i].hz <= 0) Double.NaN else 69.0 + 12.0 * log2(frames[i].hz / tuningHz)
        }
        val smooth = medianFilter(midi, 2)
        val db = DoubleArray(frames.size) { 20.0 * log10(max(frames[it].rms.toDouble(), 1e-5)) }

        class Run(var start: Int, var end: Int, var note: Int)
        val runs = ArrayList<Run>()
        var current: Run? = null
        var pendingNote = Int.MIN_VALUE
        var pendingStart = -1
        var gap = 0
        for (i in frames.indices) {
            val m = smooth[i]
            if (m.isNaN()) {
                gap++
                if (gap >= GAP_FRAMES && current != null) { runs += current; current = null }
                pendingNote = Int.MIN_VALUE
                continue
            }
            val r = m.roundToInt()
            val cur = current
            if (cur == null) {
                current = Run(i, i, r)
                gap = 0
                continue
            }
            gap = 0
            if (r == cur.note || abs(m - cur.note) < HYSTERESIS) {
                cur.end = i
                pendingNote = Int.MIN_VALUE
            } else {
                if (pendingNote != r) { pendingNote = r; pendingStart = i }
                if (i - pendingStart + 1 >= SWITCH_FRAMES) {
                    cur.end = pendingStart - 1
                    runs += cur
                    current = Run(pendingStart, i, r)
                    pendingNote = Int.MIN_VALUE
                } else {
                    cur.end = i
                }
            }
        }
        current?.let { runs += it }

        // A new attack inside a run (a loudness jump after a dip) starts a repeated note.
        val split = ArrayList<Run>()
        for (run in runs) {
            var start = run.start
            for (i in run.start + 3..run.end - 2) {
                val dip = min(db[i - 1], db[i - 2])
                if (db[i] - dip > 5.0 && db[i] >= db[i + 1] - 1.0 && i - start >= MIN_FRAMES) {
                    split += Run(start, i - 1, run.note)
                    start = i
                }
            }
            split += Run(start, run.end, run.note)
        }

        val loudest = frames.maxOf { it.rms.toDouble() }.coerceAtLeast(1e-5)
        return split.filter { it.end - it.start + 1 >= MIN_FRAMES }.map { run ->
            val meanRms = (run.start..run.end).map { frames[it].rms.toDouble() }.average()
            val rel = (meanRms / loudest).coerceIn(0.05, 1.0)
            DetectedNote(
                startSec = frames[run.start].time,
                endSec = frames[run.end].time + hopSec,
                midi = run.note,
                velocity = (40 + 70 * rel).toInt().coerceIn(1, 127),
            )
        }
    }

    private fun log10(v: Double) = kotlin.math.log10(v)

    private fun medianFilter(values: DoubleArray, radius: Int): DoubleArray = DoubleArray(values.size) { i ->
        val window = (max(0, i - radius)..min(values.lastIndex, i + radius)).map { values[it] }.filter { !it.isNaN() }
        if (values[i].isNaN() || window.size < radius + 1) Double.NaN else window.sorted()[window.size / 2]
    }
}
