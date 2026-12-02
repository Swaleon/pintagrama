package com.pintagrama.core.audio

import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.music.Instruments
import com.pintagrama.core.music.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BeatQuantizerTest {
    private val flute = Instruments.byId("flute")!!

    private fun grid(count: Int, beatSec: Double, start: Double, perBar: Int?, firstDownbeat: Double = start) =
        BeatGrid(List(count) { start + it * beatSec }, perBar, firstDownbeat, 60.0 / beatSec)

    private fun notesAt(grid: BeatGrid, vararg beats: Pair<Double, Double>, midi: Int = 72) =
        beats.map { (b, len) -> DetectedNote(grid.timeAt(b), grid.timeAt(b + len) - 0.01, midi, 90) }

    private fun pitchesByMeasure(score: com.pintagrama.core.model.Score, part: Int = 0) =
        score.parts[part].measures.map { m -> Timeline.events(m, score.time.measureTicks).filter { !it.isRest }.map { it.notes[0].midi } }

    @Test
    fun theMeterComesFromTheTrackedBeats() {
        for (bar in listOf(2, 3, 4)) {
            val g = grid(40, 0.5, 1.0, bar)
            val s = Quantizer.fromStems(listOf(StemNotes(flute, notesAt(g, 0.0 to 1.0, 1.0 to 1.0))), QuantizeOptions(beats = g))
            assertEquals(TimeSignature(bar, 4), s.time)
            assertEquals(120, s.tempo)
        }
    }

    @Test
    fun anUnknownMeterKeepsTheMeterOfTheOptions() {
        val g = grid(40, 0.5, 1.0, null)
        val s = Quantizer.fromStems(listOf(StemNotes(flute, notesAt(g, 0.0 to 1.0))), QuantizeOptions(beats = g, time = TimeSignature(3, 4)))
        assertEquals(TimeSignature(3, 4), s.time)
    }

    @Test
    fun barLinesFallOnTheTrackedDownbeatsNotOnTheFirstNote() {
        // Four-beat bars, the first bar line at beat 0; the first note is on the second beat of bar one.
        val g = grid(40, 0.5, 2.0, 4)
        val notes = notesAt(g, 1.0 to 1.0, 2.0 to 1.0, 3.0 to 1.0, 4.0 to 1.0, 5.0 to 1.0, 6.0 to 1.0, 7.0 to 1.0, 8.0 to 1.0)
            .mapIndexed { i, n -> n.copy(midi = 60 + i) }
        val s = Quantizer.fromStems(listOf(StemNotes(flute, notes)), QuantizeOptions(beats = g))
        // Bar 1 starts one beat before the first note: a rest, then three notes; bar 2 holds the next four.
        assertEquals(listOf(listOf(60, 61, 62), listOf(63, 64, 65, 66), listOf(67)), pitchesByMeasure(s))
    }

    @Test
    fun aPickUpBeforeTheFirstBarLineEndsTheBarBeforeIt() {
        // The first tracked bar line is at beat 4; the song starts on the last beat of a bar before it (anacrusis).
        val g = grid(40, 0.5, 0.0, 4, firstDownbeat = 2.0)
        val notes = notesAt(g, 3.0 to 1.0, 4.0 to 1.0, 5.0 to 1.0, 6.0 to 1.0, 7.0 to 1.0).mapIndexed { i, n -> n.copy(midi = 60 + i) }
        val s = Quantizer.fromStems(listOf(StemNotes(flute, notes)), QuantizeOptions(beats = g))
        assertEquals(listOf(listOf(60), listOf(61, 62, 63, 64)), pitchesByMeasure(s))
    }

    @Test
    fun aSlowingPerformanceStillLandsOnTheBeatsItWasPlayedOn() {
        // Beats get 4 % longer each time; a note on every beat must come out as a regular line of quarter notes.
        val times = ArrayList<Double>()
        var t = 1.0
        var len = 0.45
        repeat(32) { times += t; t += len; len *= 1.04 }
        val g = BeatGrid(times, 4, times[0], 60.0 / 0.6)
        val notes = (0 until 16).map { DetectedNote(times[it], times[it + 1] - 0.02, 60 + it % 7, 90) }
        val s = Quantizer.fromStems(listOf(StemNotes(flute, notes)), QuantizeOptions(beats = g))
        val events = s.parts[0].measures.flatMap { m -> Timeline.events(m, s.time.measureTicks).filter { !it.isRest } }
        assertEquals(16, events.size)
        assertTrue(events.all { it.ticks == 1680 }, "todas negras: " + events.map { it.ticks })
        assertEquals(4, s.measureCount)
    }

    @Test
    fun withoutBeatsTheBehaviourIsUnchanged() {
        val notes = (0 until 8).map { DetectedNote(1.0 + it * 0.5, 1.45 + it * 0.5, 60 + it, 90) }
        val a = Quantizer.fromStems(listOf(StemNotes(flute, notes)), QuantizeOptions(bpm = 120))
        assertEquals(TimeSignature(4, 4), a.time)
        assertEquals(listOf(listOf(60, 61, 62, 63), listOf(64, 65, 66, 67)), pitchesByMeasure(a))
    }
}
