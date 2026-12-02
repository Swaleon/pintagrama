package com.pintagrama.core.audio

import com.pintagrama.core.model.Clef
import com.pintagrama.core.music.Instrument
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Percussion has rhythm but no pitch, so a drum stem is written as hits: every loud attack becomes a short note
 * on one of three lines (low for a kick, middle for a snare, high for hi-hat and cymbals).
 */
object DrumTranscriber {
    const val KICK = 36      // C2
    const val SNARE = 40     // E2
    const val HAT = 43       // G2

    /** The staff the drums are written on (the sound of the notes is not meant to be realistic). */
    val INSTRUMENT = Instrument("drums", "Batería", 128, Clef.PERCUSSION, 0, 35, 81)

    private const val HOP = 220                         // 10 ms at 22.05 kHz
    private const val FRAME = 512
    private const val MIN_GAP_SECONDS = 0.06
    private const val MIN_JUMP_DB = 7.0

    /** [audio] is mono at [Pyin.SAMPLE_RATE]. The piece of each hit is guessed from how bright its attack is. */
    fun transcribe(audio: FloatArray): List<DetectedNote> = detect(audio) { brightness ->
        when {
            brightness < 0.15 -> KICK
            brightness < 2.6 -> SNARE
            else -> HAT
        }
    }

    /** Hits of a stem that holds a single drum piece (from the separation service): every hit is written as [midi]. */
    fun transcribePiece(audio: FloatArray, midi: Int): List<DetectedNote> = detect(audio) { midi }

    private fun detect(audio: FloatArray, pieceOf: (brightness: Double) -> Int): List<DetectedNote> {
        val frames = (audio.size - FRAME) / HOP
        if (frames < 8) return emptyList()
        val energy = DoubleArray(frames)
        val bright = DoubleArray(frames)                 // energy of the first difference: emphasises high frequencies
        for (f in 0 until frames) {
            var e = 0.0
            var d = 0.0
            val s = f * HOP
            for (i in 1 until FRAME) {
                val x = audio[s + i].toDouble()
                val dx = x - audio[s + i - 1]
                e += x * x
                d += dx * dx
            }
            energy[f] = e / FRAME
            bright[f] = d / FRAME
        }
        val db = DoubleArray(frames) { 10.0 * log10(energy[it] + 1e-10) }
        val loudest = energy.max()
        if (loudest < 1e-6) return emptyList()

        // Onsets: a sudden rise above the recent past, which is also the local maximum of the rise.
        val rise = DoubleArray(frames)
        for (f in 3 until frames) rise[f] = max(0.0, db[f] - max(db[f - 1], max(db[f - 2], db[f - 3])))
        val hits = ArrayList<Int>()
        var lastHit = -1000
        for (f in 3 until frames - 3) {
            val isPeak = (f - 3..f + 3).all { rise[it] <= rise[f] }
            if (isPeak && rise[f] >= MIN_JUMP_DB && energy[f] > loudest * 0.003 && (f - lastHit) * HOP / Pyin.SAMPLE_RATE.toDouble() >= MIN_GAP_SECONDS) {
                hits += f
                lastHit = f
            }
        }

        return hits.mapIndexed { n, f ->
            // Look at the few frames after the attack: that is where the sound of the drum shows.
            val range = f..minOf(frames - 1, f + 3)
            val e = range.sumOf { energy[it] }
            val brightness = if (e > 0) range.sumOf { bright[it] } / e else 0.0
            val midi = pieceOf(brightness)
            val start = f * HOP.toDouble() / Pyin.SAMPLE_RATE
            val nextStart = hits.getOrNull(n + 1)?.let { it * HOP.toDouble() / Pyin.SAMPLE_RATE }
            val end = minOf(start + 0.12, nextStart ?: Double.MAX_VALUE)
            val velocity = (40 + 70 * sqrt(energy[minOf(frames - 1, f + 1)] / loudest)).toInt().coerceIn(1, 127)
            DetectedNote(start, max(end, start + 0.03), midi, velocity)
        }
    }
}
