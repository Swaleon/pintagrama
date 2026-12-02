package com.pintagrama.core.audio

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.Event
import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Part
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.model.Tuplet
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.Instrument
import com.pintagrama.core.music.Instruments
import com.pintagrama.core.music.NoteValues
import com.pintagrama.core.music.Timeline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Finds the tempo from where notes start: the right tempo is the one that puts onsets on a regular grid. */
object TempoEstimator {
    /**
     * Beats per minute (quarter notes) or null when there are too few onsets to tell. A tempo and its double fit
     * the notes equally well, so the search is limited to [minBpm], [maxBpm] and leans towards the usual range:
     * fast music may come out at half its tempo, which the player can correct.
     */
    fun estimate(allOnsets: List<Double>, minBpm: Int = 60, maxBpm: Int = 130): Int? {
        val onsets = allOnsets.filter { it.isFinite() }
        if (onsets.size < 4) return null
        fun coherence(bpm: Double, subdivisions: Int): Double {
            val period = 60.0 / bpm / subdivisions
            var re = 0.0
            var im = 0.0
            for (t in onsets) {
                val a = 2 * PI * t / period
                re += cos(a)
                im += sin(a)
            }
            return sqrt(re * re + im * im) / onsets.size
        }
        // Slight preference for the common range, to choose between a tempo and its double or half.
        fun prior(bpm: Double) = exp(-0.5 * (ln(bpm / 90.0) / ln(2.0) / 0.7).let { it * it })
        fun score(bpm: Double) =
            (0.25 * coherence(bpm, 1) + 0.5 * coherence(bpm, 2) + 0.25 * coherence(bpm, 4)) * (0.5 + 0.5 * prior(bpm))

        var best = minBpm.toDouble()
        var bestScore = -1.0
        var bpm = minBpm.toDouble()
        while (bpm <= maxBpm) {
            val s = score(bpm)
            if (s > bestScore) { bestScore = s; best = bpm }
            bpm += 0.5
        }
        // Refine around the best candidate.
        var refined = best
        var refinedScore = bestScore
        var d = -1.5
        while (d <= 1.5) {
            val s = score(best + d)
            if (s > refinedScore) { refinedScore = s; refined = best + d }
            d += 0.1
        }
        return if (refined.isFinite()) refined.roundToInt() else null
    }
}

/** Guesses the key signature from which notes are used and for how long (Krumhansl-Kessler profiles). */
object KeyEstimator {
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    /** Tonic pitch class (as a major key) to number of sharps (+) or flats (-): C Db D Eb E F F# G Ab A Bb B. */
    private val FIFTHS = intArrayOf(0, -5, 2, -3, 4, -1, 6, 1, -4, 3, -2, 5)

    fun estimate(notes: List<DetectedNote>): Int {
        if (notes.isEmpty()) return 0
        val weights = DoubleArray(12)
        notes.forEach { weights[Math.floorMod(it.midi, 12)] += it.duration.coerceAtLeast(0.05) }
        fun correlation(profile: DoubleArray, tonic: Int): Double {
            val x = DoubleArray(12) { weights[(tonic + it) % 12] }
            val mx = x.average()
            val my = profile.average()
            var sxy = 0.0
            var sxx = 0.0
            var syy = 0.0
            for (i in 0 until 12) {
                sxy += (x[i] - mx) * (profile[i] - my)
                sxx += (x[i] - mx) * (x[i] - mx)
                syy += (profile[i] - my) * (profile[i] - my)
            }
            return if (sxx <= 0.0) 0.0 else sxy / sqrt(sxx * syy)
        }
        var bestScore = Double.NEGATIVE_INFINITY
        var bestMajorTonic = 0
        for (t in 0 until 12) {
            val major = correlation(MAJOR, t)
            if (major > bestScore) { bestScore = major; bestMajorTonic = t }
            val minor = correlation(MINOR, t)
            if (minor > bestScore) { bestScore = minor; bestMajorTonic = (t + 3) % 12 }   // relative major
        }
        return FIFTHS[bestMajorTonic]
    }
}

enum class Grid(val ticks: Int) { EIGHTH(TICKS_PER_QUARTER / 2), SIXTEENTH(TICKS_PER_QUARTER / 4) }

class QuantizeOptions(
    /** Tempo in quarter notes per minute, or null to estimate it from the notes. */
    val bpm: Int? = null,
    val grid: Grid = Grid.SIXTEENTH,
    /** Allow beats to be written as eighth-note triplets when the notes fit them better. */
    val triplets: Boolean = false,
    /** Close a small gap between a note and the next one, as a human transcriber would (legato reading). */
    val joinGaps: Boolean = true,
    val time: TimeSignature = TimeSignature(4, 4),
    /**
     * The beats a beat tracker heard. When present the notes are placed against those beats (so a performer who
     * speeds up and slows down is followed), bar lines come from its downbeats, a pick-up bar is left as leading
     * rests, and its meter replaces [time] when it is 2, 3 or 4 beats per bar.
     */
    val beats: BeatGrid? = null,
    val title: String = "Transcripción",
    val instrument: Instrument = Instruments.byId("piano")!!,
)

/** The notes found in one stem (or in the only recording) and the instrument that will play them. */
class StemNotes(
    val instrument: Instrument,
    val notes: List<DetectedNote>,
    /** False for percussion: its notes carry rhythm, not pitch, so they do not affect the key. */
    val pitched: Boolean = true,
)

/** Fits detected notes to a rhythmic grid and builds an editable score from them. */
object Quantizer {
    private const val Q = TICKS_PER_QUARTER

    private class N(val start: Int, var end: Int, val midi: Int)

    private class Segment(val from: Int, val to: Int, val pitches: List<Int>, val attacks: Set<Int>, val tripletBeat: Boolean)

    /** The pulse every stem of a song is measured against. */
    private class Pulse(
        val beatSec: Double,
        /** Position in beats of time t, counted from the start of the first measure. */
        val beatsOf: (Double) -> Double,
        /** Inverse of [beatsOf]. */
        val timeOf: (Double) -> Double,
        val triplet: BooleanArray, val grid: Grid, val cap: Int, val joinGaps: Boolean,
    ) {

        fun tripletBeat(beat: Int) = beat >= 0 && beat < triplet.size && triplet[beat]

        fun tickOf(t: Double): Int {
            val b = beatsOf(t).coerceAtLeast(0.0)
            val beat = floor(b).toInt()
            val f = b - beat
            return if (tripletBeat(beat)) beat * Q + (f * 3).roundToInt() * (Q / 3)
            else beat * Q + (f * Q / grid.ticks).roundToInt() * grid.ticks
        }
    }

    /** One instrument. */
    fun toScore(detected: List<DetectedNote>, o: QuantizeOptions = QuantizeOptions()): Score =
        fromStems(listOf(StemNotes(o.instrument, detected)), o)

    /** The tempo of the score and the mapping between its beats and the seconds of the recording. */
    class Timing(val bpm: Int, val beatsOf: (Double) -> Double, val timeOf: (Double) -> Double) {
        val beatSec: Double get() = 60.0 / bpm

        /** Seconds in the recording of a position in the score, in ticks from the start of the first measure. */
        fun secondsOfTick(tick: Int): Double = timeOf(tick.toDouble() / Q)
    }

    /** How [fromStems] places beats in time for these notes; null when there are no notes to place. */
    fun timing(stems: List<StemNotes>, o: QuantizeOptions = QuantizeOptions()): Timing? {
        val everything = stems.flatMap { it.notes }.filter { it.duration > 0.0 }.sortedBy { it.startSec }
        if (everything.isEmpty()) return null
        return timingOf(everything, o)
    }

    private fun timingOf(everything: List<DetectedNote>, o: QuantizeOptions): Timing {
        val tracked = o.beats
        val bpm = (o.bpm ?: tracked?.bpm?.roundToInt() ?: TempoEstimator.estimate(everything.map { it.startSec }) ?: 100).coerceIn(30, 260)
        val beatSec = 60.0 / bpm
        if (tracked != null) {
            // Measures start at the bar line at or before the first note; a pick-up shows as rests before it.
            val start = tracked.barStartBefore(everything.first().startSec)
            return Timing(bpm, { t -> tracked.beatAt(t) - start }, { b -> tracked.timeAt(b + start) })
        }
        val origin = everything.first().startSec
        return Timing(bpm, { t -> (t - origin) / beatSec }, { b -> origin + b * beatSec })
    }

    /** Several instruments sharing one tempo, one grid and the same measures. */
    fun fromStems(stems: List<StemNotes>, o: QuantizeOptions = QuantizeOptions()): Score {
        val time = o.beats?.beatsPerBar?.takeIf { it in 2..4 }?.let { TimeSignature(it, 4) } ?: o.time
        val cap = time.measureTicks
        val everything = stems.flatMap { it.notes }.filter { it.duration > 0.0 && it.startSec.isFinite() && it.endSec.isFinite() }.sortedBy { it.startSec }
        val key = KeyEstimator.estimate(stems.filter { it.pitched }.flatMap { it.notes })
        if (everything.isEmpty()) {
            return Editing.newScore(title = o.title, instruments = stems.map { it.instrument }.ifEmpty { listOf(o.instrument) },
                measures = 4, time = time, fifths = key)
        }
        val timing = timingOf(everything, o)
        val bpm = timing.bpm
        val beatSec = timing.beatSec
        val beatsOf = timing.beatsOf
        val timeOf = timing.timeOf
        val lastBeat = floor(beatsOf(everything.maxOf { it.endSec })).toInt() + 1

        // Which beats are written as triplets, decided on all the stems together.
        val triplet = BooleanArray(lastBeat + 2)
        if (o.triplets) {
            val step = o.grid.ticks.toDouble() / Q
            val fractions = Array(lastBeat + 2) { ArrayList<Double>() }
            everything.forEach { n ->
                val b = beatsOf(n.startSec)
                fractions[floor(b).toInt().coerceIn(0, lastBeat)] += b - floor(b)
            }
            for (beat in 0..lastBeat) {
                val f = fractions[beat]
                if (f.size < 2) continue
                val binary = f.sumOf { x -> (0..(1.0 / step).roundToInt()).minOf { abs(x - it * step) } }
                val three = f.sumOf { x -> (0..3).minOf { abs(x - it / 3.0) } }
                triplet[beat] = three < 0.6 * binary && three / f.size < 0.08
            }
        }
        val pulse = Pulse(beatSec, beatsOf, timeOf, triplet, o.grid, cap, o.joinGaps)

        val perStem = stems.map { stem -> quantizeStem(stem.notes.filter { it.duration > 0.0 }.sortedBy { it.startSec }, pulse) }
        val count = max(1, perStem.maxOf { it.size })
        val parts = stems.mapIndexed { i, stem ->
            val measures = List(count) { m -> Timeline.normalize(fill(perStem[i].getOrNull(m).orEmpty(), cap), cap) }
            val midis = stem.notes.map { it.midi }.sorted()
            val clef = if (!stem.pitched || midis.isEmpty()) stem.instrument.clef
            else if (midis[midis.size / 2] < 55) Clef.BASS else Clef.TREBLE
            stem.instrument.toPart().copy(clef = clef, measures = measures)
        }
        return Editing.repair(
            Score(
                title = o.title, fifths = key, time = time, tempo = bpm,
                parts = parts, marks = List(count) { MeasureMark() },
            ),
        )
    }

    /** The events of every measure for the notes of one stem. */
    private fun quantizeStem(notes: List<DetectedNote>, p: Pulse): List<List<Event>> {
        if (notes.isEmpty()) return emptyList()
        val cap = p.cap

        // A note that stops a little before the next one starts is read as running into it.
        val ends = DoubleArray(notes.size) { notes[it].endSec }
        if (p.joinGaps) {
            for (i in notes.indices) {
                // The next onset; for the last notes, the next beat counts as one.
                val next = notes.drop(i + 1).firstOrNull { it.startSec > notes[i].startSec + 0.02 }?.startSec
                    ?: p.timeOf(ceil(p.beatsOf(ends[i])))
                val gap = next - ends[i]
                if (gap > 0.0 && gap <= 0.3 * p.beatSec) ends[i] = next
            }
        }

        val quantized = ArrayList<N>()
        for ((index, n) in notes.withIndex()) {
            val s = p.tickOf(n.startSec)
            var e = p.tickOf(ends[index])
            if (e <= s) e = s + if (p.tripletBeat(s / Q)) Q / 3 else p.grid.ticks
            quantized += N(s, e, n.midi)
        }
        // The same pitch starting twice in the same place is one note: keep the longer.
        val unique = quantized.groupBy { it.start to it.midi }.map { (_, v) -> v.maxBy { it.end - it.start } }

        // Cut the timeline wherever anything starts or ends, and at every beat.
        val total = unique.maxOf { it.end }
        val cuts = sortedSetOf<Int>()
        for (b in 0..(total + Q - 1) / Q) cuts += b * Q
        unique.forEach { cuts += it.start; cuts += it.end }
        val points = cuts.filter { it <= total }
        val segments = ArrayList<Segment>()
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val active = unique.filter { it.start <= a && it.end >= b }
            segments += Segment(
                a, b, active.map { it.midi }.sorted(), unique.filter { it.start == a }.map { it.midi }.toSet(),
                p.tripletBeat(a / Q),
            )
        }

        // Merge neighbouring segments that are the same sound (a sustained note or a rest) in binary beats.
        val runs = ArrayList<Pair<Segment, Int>>()
        var i = 0
        while (i < segments.size) {
            val s = segments[i]
            var end = s.to
            var j = i + 1
            if (!s.tripletBeat) {
                while (j < segments.size && !segments[j].tripletBeat && segments[j].pitches == s.pitches && segments[j].attacks.isEmpty()) {
                    end = segments[j].to
                    j++
                }
            }
            runs += s to end
            i = j
        }

        // Write the runs into measures.
        val measures = ArrayList<MutableList<Event>>()
        fun measureAt(index: Int): MutableList<Event> {
            while (measures.size <= index) measures.add(mutableListOf())
            return measures[index]
        }
        runs.forEachIndexed { ri, (seg, end) ->
            val next = runs.getOrNull(ri + 1)?.first
            val continues = seg.pitches.filter { pitch -> next != null && pitch in next.pitches && pitch !in next.attacks }.toSet()
            var pos = seg.from
            if (seg.tripletBeat) {
                val m = pos / cap
                val inMeasure = pos % cap
                val group = inMeasure - (inMeasure % Q)
                measureAt(m) += Event(
                    type = NoteType.EIGHTH,
                    tuplet = Tuplet(3, 2, group),
                    notes = seg.pitches.map { NoteHead(it, tieToNext = it in continues) },
                )
                return@forEachIndexed
            }
            var left = end - seg.from
            while (left > 0) {
                val m = pos / cap
                val inMeasure = pos % cap
                val take = min(left, cap - inMeasure)
                val last = take == left
                if (seg.pitches.isEmpty()) {
                    measureAt(m).addAll(NoteValues.rests(inMeasure, take, cap))
                } else {
                    val pieces = splitAligned(inMeasure, take, cap)
                    pieces.forEachIndexed { k, v ->
                        // Every piece but the very last of the run is tied on; the last one only if the sound goes on.
                        val lastPiece = last && k == pieces.lastIndex
                        measureAt(m) += Event(
                            type = v.type, dots = v.dots,
                            notes = seg.pitches.map { pitch -> NoteHead(pitch, tieToNext = !lastPiece || pitch in continues) },
                        )
                    }
                }
                pos += take
                left -= take
            }
        }
        return measures
    }

    /** Pads a measure with rests up to its length. */
    private fun fill(events: List<Event>, cap: Int): List<Event> {
        val used = events.sumOf { it.ticks }
        return if (used >= cap) events else events + NoteValues.rests(used, cap - used, cap)
    }

    /**
     * Breaks a duration into written values that respect the beat: a value may only start where its own size
     * divides the position, so a syncopation shows up as a tie rather than as one confusing long note.
     */
    internal fun splitAligned(position: Int, length: Int, cap: Int): List<NoteValues.Value> {
        val out = ArrayList<NoteValues.Value>()
        var p = position
        var left = length
        while (left > 0) {
            fun fits(v: NoteValues.Value) = p % v.type.ticks == 0 && (p % cap) + v.ticks <= cap
            // A dotted value only when it is exactly what is left; otherwise plain values that start on their own grid.
            val v = NoteValues.ALL.firstOrNull { it.dots == 1 && it.ticks == left && fits(it) }
                ?: NoteValues.ALL.firstOrNull { it.dots == 0 && it.ticks <= left && fits(it) }
                ?: NoteValues.largestWithin(left) ?: break
            out += v
            p += v.ticks
            left -= v.ticks
        }
        return out
    }
}

/** The whole path from audio to notes. */
object Transcription {
    /** One voice or instrument: pYIN pitch track cut into notes. [audio] is mono at [Pyin.SAMPLE_RATE]. */
    fun monophonic(
        audio: FloatArray,
        tuningHz: Double = 440.0,
        onProgress: (Float) -> Unit = {},
        lowestHz: Double = 65.0,
        highestHz: Double = 1050.0,
    ): List<DetectedNote> =
        NoteSegmenter.segment(Pyin(tuningHz, lowestHz, highestHz).track(audio, onProgress), tuningHz)

    /** Several notes at once: Basic Pitch. [audio] is mono at [BasicPitch.SAMPLE_RATE]. */
    fun polyphonic(audio: FloatArray, model: ActivationModel, onProgress: (Float) -> Unit = {}): List<DetectedNote> =
        BasicPitch.transcribe(audio, model, onProgress = onProgress)
}
