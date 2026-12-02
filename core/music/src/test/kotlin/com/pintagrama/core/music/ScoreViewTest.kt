package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScoreViewTest {
    private fun orchestra() = Editing.newScore(
        instruments = listOf(Instruments.byId("flute")!!, Instruments.byId("clarinet-bb")!!, Instruments.byId("cello")!!),
        measures = 3,
    )

    @Test
    fun identityViewShowsTheScoreAsIs() {
        val s = orchestra()
        assertTrue(ScoreView().isIdentity)
        assertEquals(s, ScoreView().display(s))
    }

    @Test
    fun concertViewRemovesTranspositionButKeepsTheRealScoreIntact() {
        val s = orchestra()
        val shown = ScoreView(concert = true).display(s)
        assertTrue(shown.parts.all { it.transposition == 0 })
        assertEquals(2, s.parts[1].transposition)
        // In concert pitch the clarinet shows the same key as everybody else.
        assertEquals(Editing.partFifths(shown, shown.parts[0]), Editing.partFifths(shown, shown.parts[1]))
    }

    @Test
    fun soloViewShowsOnlyThatStaffAndMapsIndicesBack() {
        val s = orchestra()
        val v = ScoreView(solo = 1)
        val shown = v.display(s)
        assertEquals(listOf("Clarinete en Si♭"), shown.parts.map { it.name })
        assertEquals(1, v.realPart(s, 0))
        assertEquals(0, v.viewPart(s, 1))
        assertNull(v.viewPart(s, 0))
        assertEquals(Cursor(0, 2, 1), v.toViewCursor(s, Cursor(1, 2, 1)))
        assertNull(v.toViewCursor(s, Cursor(2, 0, 0)))
        assertEquals(Cursor(1, 2, 1), v.toRealCursor(s, Cursor(0, 2, 1)))
    }

    @Test
    fun editsMadeInTheSoloViewLandOnTheRightStaff() {
        val s = orchestra()
        val v = ScoreView(solo = 2)
        val shown = v.display(s)
        val edit = Editing.write(shown, Cursor(0, 0, 0), listOf(NoteHead(48)), Duration())!!
        val real = v.restore(s, edit.score)
        assertTrue(real.parts[2].measures[0].events.isNotEmpty())
        assertTrue(real.parts[0].measures[0].events.isEmpty())
        assertTrue(real.parts[1].measures[0].events.isEmpty())
        assertEquals(s.parts.map { it.transposition }, real.parts.map { it.transposition })
    }

    @Test
    fun editsMadeInConcertViewUseSoundingPitchAndKeepInstrumentTransposition() {
        val s = orchestra()
        val v = ScoreView(concert = true)
        val shown = v.display(s)
        // In concert view the written pitch equals the sounding pitch, so a tap at C4 writes MIDI 60.
        val fifths = Editing.partFifths(shown, shown.parts[1])
        val written = Spelling.midiFromIndex(28, fifths)
        val sounding = Editing.soundingMidi(shown.parts[1], written, 0)
        assertEquals(60, sounding)
        val real = v.restore(s, Editing.write(shown, Cursor(1, 0, 0), listOf(NoteHead(sounding)), Duration())!!.score)
        assertEquals(2, real.parts[1].transposition)
        assertEquals(60, real.parts[1].measures[0].events[0].notes[0].midi)
        // The same note in the instrument's own (written) view is a whole tone higher.
        assertEquals(62, Editing.writtenMidi(real.parts[1], 60, 0))
    }

    @Test
    fun outOfRangeSoloIndexFallsBackToTheFullScore() {
        val s = orchestra()
        val v = ScoreView(solo = 9)
        assertEquals(s.parts.size, v.display(s).parts.size)
        assertEquals(2, v.realPart(s, 2))
    }
}
