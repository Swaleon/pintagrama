package com.pintagrama.core.music

import com.pintagrama.core.model.Event
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.model.TimeSignature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditingTest {
    private val q = TICKS_PER_QUARTER
    private val cap = 4 * TICKS_PER_QUARTER

    private fun blank(measures: Int = 4, time: TimeSignature = TimeSignature(4, 4)) =
        Editing.newScore(measures = measures, time = time)

    private fun events(score: Score, part: Int = 0, measure: Int = 0) =
        Timeline.events(score.parts[part].measures[measure], score.time.measureTicks)

    private fun note(midi: Int = 60) = listOf(NoteHead(midi))

    private fun assertFull(score: Score) {
        score.parts.forEachIndexed { pi, p ->
            p.measures.forEachIndexed { mi, _ ->
                assertEquals(score.time.measureTicks, events(score, pi, mi).sumOf { it.ticks }, "part $pi measure $mi")
            }
        }
    }

    @Test
    fun newScoreHasEmptyStavesWithTheRequestedStructure() {
        val s = Editing.newScore(instruments = listOf(Instruments.byId("piano")!!, Instruments.byId("cello")!!), measures = 6)
        assertEquals(2, s.parts.size)
        assertEquals(6, s.measureCount)
        assertTrue(s.parts.all { p -> p.measures.size == 6 && p.measures.all { it.events.isEmpty() } })
        assertEquals(1, events(s).size)               // one whole-measure rest
        assertEquals(cap, events(s)[0].ticks)
    }

    @Test
    fun writingIntoAnEmptyMeasureLeavesRestsAndMovesTheCursorOn() {
        val e = Editing.write(blank(), Cursor(0, 0, 0), note(), Duration(NoteType.QUARTER))!!
        val ev = events(e.score)
        assertFalse(ev[0].isRest)
        assertEquals(q, ev[0].ticks)
        assertEquals(listOf(true, true), ev.drop(1).map { it.isRest })
        assertFull(e.score)
        assertEquals(Cursor(0, 0, 1), e.cursor)
    }

    private fun assertFalse(b: Boolean) = assertTrue(!b)

    @Test
    fun overwritingTheMiddleOfAMeasureKeepsItFull() {
        var s = blank()
        s = Editing.write(s, Cursor(0, 0, 0), note(60), Duration(NoteType.HALF))!!.score
        s = Editing.write(s, Cursor(0, 0, 1), note(64), Duration(NoteType.QUARTER))!!.score
        val ev = events(s)
        assertEquals(listOf(2 * q, q, q), ev.map { it.ticks })
        assertEquals(64, ev[1].notes[0].midi)
        assertFull(s)
    }

    @Test
    fun noteCrossingTheBarlineIsSplitAndTied() {
        // A half note starting on beat 4 of 4/4: one quarter here, one quarter in the next measure.
        var s = blank()
        val third = Editing.write(s, Cursor(0, 0, 0), note(), Duration(NoteType.HALF))!!.score
        s = third
        val e = Editing.write(s, Cursor(0, 0, 1), note(67), Duration(NoteType.QUARTER))!!   // beat 3
        s = e.score
        val cross = Editing.write(s, Cursor(0, 0, 2), note(72), Duration(NoteType.HALF))
        assertNotNull(cross)
        val ev0 = events(cross.score, 0, 0)
        val ev1 = events(cross.score, 0, 1)
        assertEquals(72, ev0.last().notes[0].midi)
        assertTrue(ev0.last().notes[0].tieToNext)
        assertEquals(q, ev0.last().ticks)
        assertEquals(72, ev1.first().notes[0].midi)
        assertEquals(q, ev1.first().ticks)
        assertFull(cross.score)
    }

    @Test
    fun dottedHalfStartingOnBeatFourIsSplitAcrossThreeSymbols() {
        var s = blank()
        s = Editing.write(s, Cursor(0, 0, 0), note(), Duration(NoteType.HALF, dots = 1))!!.score   // beats 1-3
        val last = events(s).size - 1
        val e = Editing.write(s, Cursor(0, 0, last), note(65), Duration(NoteType.HALF, dots = 1))!!
        assertEquals(q, events(e.score, 0, 0).last().ticks)
        assertEquals(listOf(2 * q), events(e.score, 0, 1).take(1).map { it.ticks })
        assertEquals(Cursor(0, 1, 1), e.cursor)
    }

    @Test
    fun chordNotesStackAndToggle() {
        var s = Editing.write(blank(), Cursor(0, 0, 0), note(60), Duration(NoteType.QUARTER))!!.score
        s = Editing.toggleChordNote(s, Cursor(0, 0, 0), 64, null, Duration())!!.score
        s = Editing.toggleChordNote(s, Cursor(0, 0, 0), 67, null, Duration())!!.score
        assertEquals(listOf(60, 64, 67), events(s)[0].notes.map { it.midi })
        s = Editing.toggleChordNote(s, Cursor(0, 0, 0), 64, null, Duration())!!.score
        assertEquals(listOf(60, 67), events(s)[0].notes.map { it.midi })
    }

    @Test
    fun clearTurnsANoteBackIntoRestAndMergesRests() {
        val s = Editing.write(blank(), Cursor(0, 0, 0), note(), Duration(NoteType.QUARTER))!!.score
        val cleared = Editing.clear(s, Cursor(0, 0, 0))!!.score
        assertTrue(cleared.parts[0].measures[0].events.isEmpty())
    }

    @Test
    fun clearingOneHeadOfAChordKeepsTheOthers() {
        var s = Editing.write(blank(), Cursor(0, 0, 0), listOf(NoteHead(60), NoteHead(64)), Duration())!!.score
        s = Editing.clear(s, Cursor(0, 0, 0, head = 0))!!.score
        assertEquals(listOf(64), events(s)[0].notes.map { it.midi })
    }

    @Test
    fun tripletOccupiesOneBeatAndSlotsFillInPlace() {
        val trip = Duration(NoteType.EIGHTH, tuplet = 3)
        var e = Editing.write(blank(), Cursor(0, 0, 0), note(60), trip)!!
        var ev = events(e.score)
        assertEquals(3, ev.count { it.tuplet != null })
        assertEquals(q, ev.filter { it.tuplet != null }.sumOf { it.ticks })
        assertTrue(!ev[0].isRest && ev[1].isRest && ev[2].isRest)
        assertEquals(Cursor(0, 0, 1), e.cursor)
        e = Editing.write(e.score, e.cursor, note(62), trip)!!
        e = Editing.write(e.score, e.cursor, note(64), trip)!!
        ev = events(e.score)
        assertEquals(listOf(60, 62, 64), ev.take(3).map { it.notes[0].midi })
        assertEquals(3, ev.count { it.tuplet != null })
        assertFull(e.score)
    }

    @Test
    fun quintupletSixteenthsFillOneBeatExactly() {
        val e = Editing.write(blank(), Cursor(0, 0, 0), note(), Duration(NoteType.SIXTEENTH, tuplet = 5))!!
        val group = events(e.score).filter { it.tuplet != null }
        assertEquals(5, group.size)
        assertEquals(q, group.sumOf { it.ticks })
    }

    @Test
    fun overwritingPartOfATupletReplacesTheWholeGroup() {
        val trip = Duration(NoteType.EIGHTH, tuplet = 3)
        val s = Editing.write(blank(), Cursor(0, 0, 0), note(), trip)!!.score
        val e = Editing.write(s, Cursor(0, 0, 1), note(65), Duration(NoteType.EIGHTH))!!
        val ev = events(e.score)
        assertTrue(ev.none { it.tuplet != null })
        assertFull(e.score)
    }

    @Test
    fun tupletThatDoesNotFitIsRefused() {
        var s = blank()
        s = Editing.write(s, Cursor(0, 0, 0), note(), Duration(NoteType.HALF, dots = 1))!!.score
        val last = events(s).size - 1
        // A half-note triplet needs two beats but only one is left.
        assertNull(Editing.write(s, Cursor(0, 0, last), note(), Duration(NoteType.HALF, tuplet = 3)))
    }

    @Test
    fun movingByStepFollowsTheKey() {
        val s = Editing.write(blank(), Cursor(0, 0, 0), note(60), Duration())!!.score
        val up = Editing.moveStep(s, Cursor(0, 0, 0), 1)!!.score
        assertEquals(62, events(up)[0].notes[0].midi)
        val inG = Editing.moveStep(s.copy(fifths = 1), Cursor(0, 0, 0), 3)!!.score     // C -> F in G major = F#
        assertEquals(66, events(inG)[0].notes[0].midi)
    }

    @Test
    fun accidentalsSetTheSpelling() {
        val s = Editing.write(blank(), Cursor(0, 0, 0), note(60), Duration())!!.score
        val sharp = Editing.setAccidental(s, Cursor(0, 0, 0), 1)!!.score
        assertEquals(61, events(sharp)[0].notes[0].midi)
        assertEquals(1, events(sharp)[0].notes[0].alter)
        val flat = Editing.setAccidental(s, Cursor(0, 0, 0), -1)!!.score
        assertEquals(59, events(flat)[0].notes[0].midi)
        assertNull(Editing.setAccidental(sharp, Cursor(0, 0, 0), 1))     // no double sharps
    }

    @Test
    fun transposingInstrumentSeesWrittenPitchAndMovesInItsOwnKey() {
        val clarinet = Instruments.byId("clarinet-bb")!!
        var s = Editing.newScore(instruments = listOf(clarinet), measures = 2)
        // Sounding Bb3 (58) is written C4 (60) for the Bb clarinet.
        s = Editing.write(s, Cursor(0, 0, 0), note(58), Duration())!!.score
        assertEquals(60, Editing.writtenMidi(s.parts[0], 58, 0))
        val up = Editing.moveStep(s, Cursor(0, 0, 0), 1)!!.score         // written C -> D, sounding C
        assertEquals(60, events(up)[0].notes[0].midi)
        assertEquals(2, Editing.partFifths(s, s.parts[0]))
    }

    @Test
    fun tieToggles() {
        var s = Editing.write(blank(), Cursor(0, 0, 0), note(), Duration())!!.score
        s = Editing.toggleTie(s, Cursor(0, 0, 0))!!.score
        assertTrue(events(s)[0].notes[0].tieToNext)
        s = Editing.toggleTie(s, Cursor(0, 0, 0))!!.score
        assertTrue(!events(s)[0].notes[0].tieToNext)
    }

    @Test
    fun graceNotesAreLimitedAndClearable() {
        var s = Editing.write(blank(), Cursor(0, 0, 0), note(), Duration())!!.score
        repeat(4) { s = Editing.addGrace(s, Cursor(0, 0, 0), 62 + it, null)!!.score }
        assertNull(Editing.addGrace(s, Cursor(0, 0, 0), 70, null))
        assertEquals(4, events(s)[0].grace.size)
        s = Editing.clearGrace(s, Cursor(0, 0, 0))!!.score
        assertTrue(events(s)[0].grace.isEmpty())
    }

    @Test
    fun measuresCanBeInsertedAndDeleted() {
        var s = blank(measures = 2)
        s = Editing.insertMeasures(s, 1, 3)
        assertEquals(5, s.measureCount)
        assertTrue(s.parts.all { it.measures.size == 5 })
        s = Editing.deleteMeasure(s, 0)!!
        assertEquals(4, s.measureCount)
        assertNull(Editing.deleteMeasure(blank(measures = 1), 0))
    }

    @Test
    fun partsCanBeAddedRemovedAndReordered() {
        var s = blank()
        s = Editing.addPart(s, Instruments.byId("violin")!!)
        assertEquals(listOf("Piano", "Violín"), s.parts.map { it.name })
        assertEquals(4, s.parts[1].measures.size)
        s = Editing.movePart(s, 1, 0)
        assertEquals("Violín", s.parts[0].name)
        s = Editing.removePart(s, 0)!!
        assertNull(Editing.removePart(s, 0))
    }

    @Test
    fun changingTheTimeSignatureReBarsTheMusic() {
        var s = blank(measures = 2)
        var c = Cursor(0, 0, 0)
        repeat(4) {
            val e = Editing.write(s, c, note(60 + it), Duration())!!
            s = e.score
            c = e.cursor
        }
        val threeFour = Editing.setTimeSignature(s, TimeSignature(3, 4))
        assertEquals(3, events(threeFour, 0, 0).count { !it.isRest })
        assertEquals(60 + 3, events(threeFour, 0, 1).first { !it.isRest }.notes[0].midi)
        assertTrue(threeFour.measureCount >= 2)
        assertEquals(threeFour.measureCount, threeFour.parts[0].measures.size)
        assertFull(threeFour)
    }

    @Test
    fun sixEightHasTwoDottedQuarterBeats() {
        val s = blank(time = TimeSignature(6, 8))
        assertEquals(6 * q / 2, s.time.measureTicks)
        val e = Editing.write(s, Cursor(0, 0, 0), note(), Duration(NoteType.QUARTER, dots = 1))!!
        assertFull(e.score)
    }
}
