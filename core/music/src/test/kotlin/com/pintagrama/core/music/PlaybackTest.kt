package com.pintagrama.core.music

import com.pintagrama.core.model.Anchor
import com.pintagrama.core.model.Jump
import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackTest {
    private fun scoreWith(vararg marks: MeasureMark, tempo: Int = 120): Score =
        Editing.newScore(measures = marks.size, tempo = tempo).copy(marks = marks.toList())

    private fun plain(n: Int) = Array(n) { MeasureMark() }

    @Test
    fun noRepeatsPlaysStraightThrough() {
        assertEquals(listOf(0, 1, 2), Playback.playOrder(scoreWith(*plain(3))))
    }

    @Test
    fun repeatSignsPlayTheSectionTwiceOrThreeTimes() {
        val twice = scoreWith(MeasureMark(repeatStart = true), MeasureMark(repeatEnd = true), MeasureMark())
        assertEquals(listOf(0, 1, 0, 1, 2), Playback.playOrder(twice))
        val thrice = scoreWith(MeasureMark(repeatStart = true), MeasureMark(repeatEnd = true, repeatTimes = 3), MeasureMark())
        assertEquals(listOf(0, 1, 0, 1, 0, 1, 2), Playback.playOrder(thrice))
    }

    @Test
    fun repeatWithoutStartSignGoesBackToTheBeginning() {
        assertEquals(listOf(0, 1, 0, 1, 2), Playback.playOrder(scoreWith(MeasureMark(), MeasureMark(repeatEnd = true), MeasureMark())))
    }

    @Test
    fun firstAndSecondEndings() {
        val s = scoreWith(
            MeasureMark(repeatStart = true),
            MeasureMark(volta = 1, repeatEnd = true),
            MeasureMark(volta = 2),
            MeasureMark(),
        )
        assertEquals(listOf(0, 1, 0, 2, 3), Playback.playOrder(s))
    }

    @Test
    fun daCapoAlFineStopsAtFine() {
        val s = scoreWith(
            MeasureMark(),
            MeasureMark(anchor = Anchor.FINE),
            MeasureMark(jump = Jump.DA_CAPO_AL_FINE),
        )
        assertEquals(listOf(0, 1, 2, 0, 1), Playback.playOrder(s))
    }

    @Test
    fun dalSegnoAlCodaJumpsToTheCoda() {
        val s = scoreWith(
            MeasureMark(),
            MeasureMark(anchor = Anchor.SEGNO),
            MeasureMark(anchor = Anchor.TO_CODA),
            MeasureMark(jump = Jump.DAL_SEGNO_AL_CODA),
            MeasureMark(anchor = Anchor.CODA),
        )
        assertEquals(listOf(0, 1, 2, 3, 1, 2, 4), Playback.playOrder(s))
    }

    @Test
    fun malformedRepeatsCannotLoopForever() {
        val s = scoreWith(MeasureMark(repeatStart = true, repeatEnd = true, repeatTimes = 99), MeasureMark(volta = 2))
        assertTrue(Playback.playOrder(s).size < 400)
    }

    @Test
    fun notesFollowTempoAndTies() {
        var s = Editing.newScore(measures = 2, tempo = 120)
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(60)), Duration(NoteType.WHOLE))!!.score
        s = Editing.write(s, Cursor(0, 1, 0), listOf(NoteHead(64)), Duration(NoteType.QUARTER))!!.score
        val plan = Playback.plan(s)
        assertEquals(2, plan.notes.size)
        assertEquals(2.0, plan.notes[0].durationSec, 1e-9)       // whole note at 120 bpm
        assertEquals(2.0, plan.notes[1].startSec, 1e-9)
        assertEquals(4.0, plan.totalSeconds, 1e-9)
    }

    @Test
    fun tiedNotesSoundAsOne() {
        var s = Editing.newScore(measures = 2, tempo = 120)
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(60)), Duration(NoteType.WHOLE, dots = 1))!!.score
        val plan = Playback.plan(s)
        assertEquals(1, plan.notes.size)
        assertEquals(3.0, plan.notes[0].durationSec, 1e-9)
    }

    @Test
    fun chordsSoundTogether() {
        val s = Editing.write(Editing.newScore(measures = 1), Cursor(0, 0, 0), listOf(NoteHead(60), NoteHead(64), NoteHead(67)), Duration())!!.score
        val plan = Playback.plan(s)
        assertEquals(3, plan.notes.size)
        assertEquals(1, plan.notes.map { it.startSec }.distinct().size)
    }

    @Test
    fun dynamicsSetVelocityUntilChanged() {
        var s = Editing.newScore(measures = 1)
        var c = Cursor(0, 0, 0)
        for ((i, dyn) in listOf("p", null, "ff").withIndex()) {
            val e = Editing.write(s, c, listOf(NoteHead(60 + i)), Duration(), dynamic = dyn)!!
            s = e.score
            c = e.cursor
        }
        val v = Playback.plan(s).notes.map { it.velocity }
        assertEquals(listOf(56, 56, 112), v)
    }

    @Test
    fun tempoMarkChangesTheSpeedFromThatMeasure() {
        var s = Editing.newScore(measures = 2, tempo = 120)
        s = Editing.setMark(s, 1, MeasureMark(tempo = 60))
        s = Editing.write(s, Cursor(0, 1, 0), listOf(NoteHead(60)), Duration())!!.score
        val plan = Playback.plan(s)
        assertEquals(2.0, plan.notes[0].startSec, 1e-9)       // measure 0 at 120 bpm = 2 s
        assertEquals(1.0, plan.notes[0].durationSec, 1e-9)    // quarter at 60 bpm = 1 s
        assertEquals(6.0, plan.totalSeconds, 1e-9)
    }

    @Test
    fun graceNotesTakeALittleTimeFromTheMainNote() {
        var s = Editing.write(Editing.newScore(measures = 1), Cursor(0, 0, 0), listOf(NoteHead(60)), Duration(), grace = listOf(NoteHead(62)))!!.score
        val plan = Playback.plan(s)
        assertEquals(2, plan.notes.size)
        val grace = plan.notes.first { it.midi == 62 }
        val main = plan.notes.first { it.midi == 60 }
        assertTrue(grace.durationSec in 0.01..0.08)
        assertTrue(main.startSec >= grace.startSec + grace.durationSec - 1e-9)
    }

    @Test
    fun tuningRaisesTheFrequency() {
        assertEquals(440.0, frequency(69, 440.0), 1e-9)
        assertEquals(442.0, frequency(69, 442.0), 1e-9)
        assertEquals(442.0 * 2, frequency(81, 442.0), 1e-9)
    }

    @Test
    fun activeSpansTrackThePlayhead() {
        val s = Editing.write(Editing.newScore(measures = 1, tempo = 60), Cursor(0, 0, 0), listOf(NoteHead(60)), Duration())!!.score
        val plan = Playback.plan(s)
        assertEquals(0, plan.activeAt(0.5).first().event)
        assertEquals(1, plan.activeAt(1.5).first().event)
        assertTrue(plan.activeAt(-1.0).isEmpty())
    }
}
