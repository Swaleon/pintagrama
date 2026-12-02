package com.pintagrama.core.music

import com.pintagrama.core.model.Anchor
import com.pintagrama.core.model.Jump
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.TICKS_PER_QUARTER
import kotlin.math.max
import kotlin.math.min

/** One sounding note on the timeline. [measure] and [event] point back into the score for highlighting. */
data class PlayNote(
    val part: Int,
    val midi: Int,
    val startSec: Double,
    val durationSec: Double,
    val velocity: Int,
    val measure: Int,
    val event: Int,
    /** Position and length on the unrolled (repeats played out) tick timeline, for MIDI export. */
    val startTick: Int = 0,
    val durationTicks: Int = 0,
)

/** Tempo in quarter notes per minute from [tick] on. */
data class TempoChange(val tick: Int, val bpm: Int)

/** The score event that is sounding during [startSec, endSec). */
data class EventSpan(val part: Int, val measure: Int, val event: Int, val startSec: Double, val endSec: Double)

class PlayPlan(
    val notes: List<PlayNote>,
    val spans: List<EventSpan>,
    val order: List<Int>,
    val totalSeconds: Double,
    val tempoChanges: List<TempoChange> = emptyList(),
    /** Second at which each entry of [order] starts. */
    val orderStartSec: List<Double> = emptyList(),
) {
    /**
     * Second at which playback should begin to hear [measure]: the first time it is played, or the next measure that is
     * played when repeats skip it. Past the end it is the end of the piece.
     */
    fun startOfMeasure(measure: Int): Double {
        val k = order.indexOfFirst { it >= measure }
        return if (k < 0) totalSeconds else orderStartSec.getOrElse(k) { 0.0 }
    }

    /** Events sounding at [seconds]. */
    fun activeAt(seconds: Double): List<EventSpan> =
        if (seconds < 0) emptyList() else spans.filter { it.startSec <= seconds && seconds < it.endSec }
}

object Playback {
    private val DYNAMICS = mapOf(
        "ppp" to 30, "pp" to 42, "p" to 56, "mp" to 70, "mf" to 84, "f" to 98, "ff" to 112, "fff" to 124,
    )
    private const val DEFAULT_VELOCITY = 84

    fun velocityOf(dynamic: String?): Int? = dynamic?.let { DYNAMICS[it] }

    /**
     * The order in which measures are played, following repeat signs (with 2 or 3 passes), first/second
     * endings, D.C./D.S. jumps, "al Fine" and "al Coda".
     */
    fun playOrder(score: Score): List<Int> {
        val n = score.measureCount
        if (n == 0) return emptyList()
        val marks = score.marks
        val maxVolta = marks.maxOf { it.volta }
        val passOf = HashMap<Int, Int>()
        fun sectionStart(i: Int): Int {
            for (k in i downTo 0) if (marks[k].repeatStart) return k
            return 0
        }
        val order = mutableListOf<Int>()
        var i = 0
        var jumped = false
        var stopAtFine = false
        var toCoda = false
        var guard = 0
        while (i in 0 until n && guard++ < 30 * n + 300) {
            val mk = marks[i]
            if (mk.volta != 0) {
                val pass = if (jumped) maxVolta else passOf[sectionStart(i)] ?: 1
                if (mk.volta != pass) { i++; continue }
            }
            order += i
            if (jumped && stopAtFine && mk.anchor == Anchor.FINE) break
            if (jumped && toCoda && mk.anchor == Anchor.TO_CODA) {
                val coda = marks.indexOfFirst { it.anchor == Anchor.CODA }
                if (coda >= 0) { toCoda = false; i = coda; continue }
            }
            if (mk.repeatEnd && !jumped) {
                val sec = sectionStart(i)
                val pass = passOf[sec] ?: 1
                if (pass < mk.repeatTimes.coerceIn(2, 4)) {
                    passOf[sec] = pass + 1
                    i = sec
                    continue
                }
                passOf.remove(sec)
            }
            val jump = mk.jump
            if (jump != null && !jumped) {
                jumped = true
                stopAtFine = jump == Jump.DA_CAPO_AL_FINE || jump == Jump.DAL_SEGNO_AL_FINE
                toCoda = jump == Jump.DA_CAPO_AL_CODA || jump == Jump.DAL_SEGNO_AL_CODA
                i = when (jump) {
                    Jump.DA_CAPO, Jump.DA_CAPO_AL_FINE, Jump.DA_CAPO_AL_CODA -> 0
                    else -> marks.indexOfFirst { it.anchor == Anchor.SEGNO }.coerceAtLeast(0)
                }
                continue
            }
            i++
        }
        return order
    }

    /** Builds the full timeline: notes with durations and velocities, and the spans used for highlighting. */
    fun plan(score: Score): PlayPlan {
        val order = playOrder(score)
        val cap = score.time.measureTicks
        val notes = ArrayList<PlayNote>()
        val spans = ArrayList<EventSpan>()

        // Time at the start of each played measure, following tempo changes.
        val measureStart = DoubleArray(order.size)
        var tempo = score.tempo.coerceIn(30, 300)
        var clock = 0.0
        val secondsPerMeasure = DoubleArray(order.size)
        val tempoChanges = ArrayList<TempoChange>()
        order.forEachIndexed { k, m ->
            val newTempo = score.mark(m).tempo?.coerceIn(30, 300)
            if (newTempo != null) tempo = newTempo
            if (tempoChanges.isEmpty() || tempoChanges.last().bpm != tempo) tempoChanges += TempoChange(k * cap, tempo)
            measureStart[k] = clock
            secondsPerMeasure[k] = cap.toDouble() / TICKS_PER_QUARTER * 60.0 / tempo
            clock += secondsPerMeasure[k]
        }
        val total = clock

        score.parts.forEachIndexed { pi, part ->
            var velocity = DEFAULT_VELOCITY
            var tied = HashMap<Int, Int>()   // midi -> index in notes of a note waiting to be extended
            order.forEachIndexed { k, m ->
                val events = Timeline.events(part.measures.getOrElse(m) { com.pintagrama.core.model.Measure() }, cap)
                val secPerTick = secondsPerMeasure[k] / cap
                var tick = 0
                events.forEachIndexed { ei, e ->
                    val start = measureStart[k] + tick * secPerTick
                    val dur = e.ticks * secPerTick
                    e.dynamic?.let { d -> velocityOf(d)?.let { velocity = it } }
                    val vel = (velocity * part.volume / 100).coerceIn(1, 127)
                    spans += EventSpan(pi, m, ei, start, start + dur)
                    val nextTied = HashMap<Int, Int>()
                    if (!e.isRest) {
                        val graceLen = if (e.grace.isEmpty()) 0.0 else min(0.07, 0.25 * dur / e.grace.size)
                        val graceTicks = (graceLen / secPerTick).toInt()
                        val baseTick = k * cap + tick
                        e.grace.forEachIndexed { gi, g ->
                            notes += PlayNote(pi, g.midi, start + gi * graceLen, graceLen, vel, m, ei, baseTick + gi * graceTicks, graceTicks)
                        }
                        val offset = graceLen * e.grace.size
                        val offsetTicks = graceTicks * e.grace.size
                        e.notes.forEach { h ->
                            val prev = tied[h.midi]
                            if (prev != null) {
                                val old = notes[prev]
                                notes[prev] = old.copy(
                                    durationSec = old.durationSec + dur,
                                    durationTicks = old.durationTicks + e.ticks,
                                )
                                if (h.tieToNext) nextTied[h.midi] = prev
                            } else {
                                notes += PlayNote(
                                    pi, h.midi, start + offset, max(0.01, dur - offset), vel, m, ei,
                                    baseTick + offsetTicks, max(1, e.ticks - offsetTicks),
                                )
                                if (h.tieToNext) nextTied[h.midi] = notes.lastIndex
                            }
                        }
                    }
                    tied = nextTied
                    tick += e.ticks
                }
            }
        }
        notes.sortBy { it.startSec }
        return PlayPlan(notes, spans, order, total, tempoChanges, measureStart.toList())
    }
}
