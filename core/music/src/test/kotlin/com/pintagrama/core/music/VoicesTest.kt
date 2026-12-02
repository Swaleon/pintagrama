package com.pintagrama.core.music

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.Voices
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicesTest {
    private fun score(vararg ids: String, measures: Int = 4) =
        Editing.newScore(instruments = ids.map { Instruments.byId(it)!! }, measures = measures)

    private fun write(s: Score, part: Int, measure: Int, midi: Int) =
        Editing.write(s, Cursor(part, measure, 0), listOf(NoteHead(midi)), Duration())!!.score

    @Test
    fun aVoiceIsAnExtraPartOnTheSameStaff() {
        val s = Editing.addVoice(score("piano", "flute"), 0)!!
        assertEquals(listOf(0, 1, 0), s.parts.map { it.voice })
        assertEquals(listOf(s.parts[0].name, s.parts[0].name), s.parts.take(2).map { it.name })
        assertEquals(s.parts[0].measures.size, s.parts[1].measures.size)
        assertEquals(listOf(0, 1), Voices.group(s.parts, 0))
        assertEquals(0, Voices.owner(s.parts, 1))
        assertEquals(listOf(0, 2), Voices.owners(s.parts))
        assertEquals(2, Voices.staffCount(s.parts))
    }

    @Test
    fun aStaffHoldsFourVoicesAtMost() {
        var s = score("piano")
        repeat(3) { s = Editing.addVoice(s, 0)!! }
        assertEquals(listOf(0, 1, 2, 3), s.parts.map { it.voice })
        assertNull(Editing.addVoice(s, 0))
        assertNull(Editing.addVoice(s, 2), "también desde una voz se añade a su pentagrama, y está lleno")
    }

    @Test
    fun voicesFollowTheirStaffWhenItsInstrumentClefOrTuningChange() {
        var s = Editing.addVoice(score("guitar-steel"), 0)!!
        s = Editing.setClef(s, 0, Clef.TENOR)
        assertEquals(Clef.TENOR, s.parts[1].clef)
        s = Editing.setInstrument(s, 0, Instruments.byId("bass-electric")!!)
        assertEquals(s.parts[0].program, s.parts[1].program)
        assertEquals(s.parts[0].tuning, s.parts[1].tuning)
        s = Editing.setCapo(s, 0, 2)
        assertEquals(2, s.parts[1].capo)
        assertEquals(1, s.parts[1].voice)
    }

    @Test
    fun removingAVoiceKeepsTheOthersInOrder() {
        var s = score("piano")
        repeat(3) { s = Editing.addVoice(s, 0)!! }
        s = write(s, 3, 0, 60)
        val removed = Editing.removePart(s, 1)!!
        assertEquals(listOf(0, 1, 2), removed.parts.map { it.voice })
        assertTrue(removed.parts[2].measures[0].events.isNotEmpty(), "la voz que quedaba conserva sus notas")
        assertNull(Editing.removeVoice(removed, 0), "el pentagrama principal no es una voz")
    }

    @Test
    fun removingAStaffTakesItsVoicesAndTheLastStaffStays() {
        var s = Editing.addVoice(score("piano", "flute"), 0)!!
        val noFlute = Editing.removePart(s, 2)!!
        assertEquals(listOf(0, 1), noFlute.parts.map { it.voice })
        assertNull(Editing.removePart(noFlute, 0), "no se puede quitar el último pentagrama")
        val noPiano = Editing.removePart(s, 0)!!
        assertEquals(1, noPiano.parts.size)
        assertEquals(0, noPiano.parts[0].voice)
    }

    @Test
    fun movingAStaffMovesItsVoices() {
        val s = Editing.addVoice(score("piano", "flute", "cello"), 0)!!       // piano, piano voice 2, flute, cello
        val moved = Editing.movePart(s, 0, 2)
        assertEquals(listOf("Flauta", "Piano", "Piano", "Violonchelo").size, moved.parts.size)
        assertEquals(listOf(0, 0, 1, 0), moved.parts.map { it.voice })
        assertEquals(listOf(0, 1, 3), Voices.owners(moved.parts))
        val back = Editing.movePart(moved, 1, 0)
        assertEquals(listOf(0, 1, 0, 0), back.parts.map { it.voice })
        assertEquals(s.parts.map { it.name }, back.parts.map { it.name })
    }

    @Test
    fun aBrokenOrderIsRepairedIntoStaffsAndNumberedVoices() {
        val s = score("piano", "flute")
        val broken = s.copy(parts = listOf(s.parts[0].copy(voice = 2), s.parts[1].copy(voice = 3), s.parts[1].copy(voice = 0)))
        val fixed = Editing.repair(broken)
        assertEquals(listOf(0, 1, 0), fixed.parts.map { it.voice })
        assertEquals(fixed.parts[0].name, fixed.parts[1].name)
    }

    @Test
    fun theViewOfASingleStaffShowsAllItsVoicesAndEditsGoBackToTheRightPart() {
        val s = Editing.addVoice(score("piano", "flute"), 0)!!
        val view = ScoreView(solo = 1)                                           // any part of the staff chooses it
        val shown = view.display(s)
        assertEquals(listOf(0, 1), shown.parts.map { it.voice })
        assertEquals(1, view.realPart(s, 1))
        assertEquals(listOf(0, 1, null), listOf(view.viewPart(s, 0), view.viewPart(s, 1), view.viewPart(s, 2)))
        val edited = write(shown, 1, 0, 64)
        val restored = view.restore(s, edited)
        assertTrue(restored.parts[1].measures[0].events.isNotEmpty())
        assertTrue(restored.parts[0].measures[0].events.isEmpty())
        assertEquals(s.parts[2], restored.parts[2])
        val flute = ScoreView(solo = 2).display(s)
        assertEquals(1, flute.parts.size)
        assertEquals(2, ScoreView(solo = 2).realPart(s, 0))
    }

    @Test
    fun everyVoiceIsPlayedAndHighlightedUnderItsOwnPartIndex() {
        var s = Editing.addVoice(score("piano"), 0)!!
        s = write(s, 0, 0, 72)
        s = write(s, 1, 0, 48)
        val plan = Playback.plan(s)
        assertEquals(setOf(0, 1), plan.notes.map { it.part }.toSet())
        assertEquals(setOf(72, 48), plan.notes.map { it.midi }.toSet())
        assertNotNull(plan.spans.firstOrNull { it.part == 1 })
    }
}
