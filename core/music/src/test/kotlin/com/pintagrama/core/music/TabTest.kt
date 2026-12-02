package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Part
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.StaffDisplay
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TabTest {
    private val guitar = Instruments.byId("guitar-steel")!!.toPart()

    private fun scoreOf(id: String, measures: Int = 4) =
        Editing.newScore(instruments = listOf(Instruments.byId(id)!!), measures = measures)

    /** Writes the given pitches one after another as quarter notes starting at measure 0. */
    private fun melody(score: Score, vararg midis: Int): Score {
        var s = score
        var c = Cursor(0, 0, 0)
        for (m in midis) {
            val e = Editing.write(s, c, listOf(NoteHead(m)), Duration())!!
            s = e.score
            c = e.cursor
        }
        return s
    }

    @Test
    fun everyStringThatCanPlayANoteIsListedLowestFretFirst() {
        val p = Tab.positions(guitar, 64)                       // E4
        assertEquals(listOf(FretPos(5, 0), FretPos(4, 5), FretPos(3, 9), FretPos(2, 14), FretPos(1, 19), FretPos(0, 24)), p)
        assertTrue(Tab.positions(guitar, 39).isEmpty())          // below the low E
        assertTrue(Tab.positions(guitar, 90).isEmpty())          // above fret 24 of the high E
    }

    @Test
    fun capoShiftsEveryString() {
        val capo2 = guitar.copy(capo = 2)
        assertEquals(42, Tab.midiAt(capo2, 0, 0))
        assertNull(Tab.fretOn(capo2, 0, 41))                     // below the capo
        assertEquals(0, Tab.fretOn(capo2, 0, 42))
    }

    @Test
    fun assignmentAlwaysMatchesThePitchAndUsesPlayableFrets() {
        val s = melody(scoreOf("guitar-steel"), 60, 62, 64, 65, 67, 69, 71, 72, 74, 76)
        val a = Tab.assign(s, 0)
        assertEquals(10, a.size)
        a.forEach { (key, pos) ->
            val note = s.parts[0].measures[key.measure].events[key.event].notes[key.head]
            assertEquals(note.midi, Tab.midiAt(s.parts[0], pos.string, pos.fret))
            assertTrue(pos.fret in 0..Tab.MAX_FRET)
        }
    }

    @Test
    fun aScaleStaysInOneHandPosition() {
        val s = melody(scoreOf("guitar-steel"), 60, 62, 64, 65, 67, 69, 71, 72)
        val a = Tab.assign(s, 0)
        val ordered = a.entries.sortedWith(compareBy({ it.key.measure }, { it.key.event })).map { it.value }
        val fretted = ordered.filter { it.fret > 0 }.map { it.fret }
        assertTrue(fretted.max() - fretted.min() <= 8, "demasiado salto: $ordered")
        // No big leaps between neighbours.
        val jumps = ordered.zipWithNext().map { (x, y) -> abs(x.fret - y.fret) }
        assertTrue(jumps.max() <= 7, "saltos: $jumps")
    }

    @Test
    fun repeatedNotesKeepTheSamePlace() {
        val s = melody(scoreOf("guitar-steel"), 67, 67, 67, 67)
        val positions = Tab.assign(s, 0).entries.sortedBy { it.key.event }.map { it.value }.distinct()
        assertEquals(1, positions.size)
    }

    @Test
    fun aChordUsesDistinctStringsWithinAComfortableStretch() {
        val s = Editing.write(
            scoreOf("guitar-steel"), Cursor(0, 0, 0),
            listOf(NoteHead(48), NoteHead(52), NoteHead(55), NoteHead(60), NoteHead(64)), Duration(),
        )!!.score
        val a = Tab.assign(s, 0)
        val positions = (0..4).map { a.getValue(TabKey(0, 0, it)) }
        assertEquals(5, positions.map { it.string }.distinct().size)
        positions.zip(listOf(48, 52, 55, 60, 64)).forEach { (p, midi) -> assertEquals(midi, Tab.midiAt(s.parts[0], p.string, p.fret)) }
        val fretted = positions.filter { it.fret > 0 }.map { it.fret }
        assertTrue(fretted.max() - fretted.min() <= 4)
    }

    @Test
    fun theStringChosenByThePlayerIsRespected() {
        var s = scoreOf("guitar-steel")
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(64, string = 2)), Duration())!!.score
        assertEquals(FretPos(2, 14), Tab.assign(s, 0).getValue(TabKey(0, 0, 0)))
    }

    @Test
    fun notesTheInstrumentCannotPlayGetNoPositionButTheRestDo() {
        val s = melody(scoreOf("guitar-steel"), 30, 64)
        val a = Tab.assign(s, 0)
        assertNull(a[TabKey(0, 0, 0)])
        assertNotNull(a[TabKey(0, 1, 0)])
    }

    @Test
    fun bassOpenStringsAreChosenWhenTheyFit() {
        val s = melody(scoreOf("bass-electric"), 28, 33, 38, 43)
        val a = Tab.assign(s, 0).entries.sortedBy { it.key.event }.map { it.value }
        assertEquals(listOf(FretPos(0, 0), FretPos(1, 0), FretPos(2, 0), FretPos(3, 0)), a)
    }

    @Test
    fun ukuleleHasAReEntrantStringAndStillTabsCorrectly() {
        val uke = Instruments.byId("ukulele")!!.toPart()
        assertEquals(listOf(67, 60, 64, 69), uke.tuning)
        assertTrue(uke.tuning[0] > uke.tuning[1])                       // the G string is above the C string
        val s = melody(scoreOf("ukulele"), 60, 64, 67, 69)
        val a = Tab.assign(s, 0)
        a.forEach { (key, pos) ->
            assertEquals(s.parts[0].measures[key.measure].events[key.event].notes[key.head].midi, Tab.midiAt(uke, pos.string, pos.fret))
        }
        assertEquals(FretPos(1, 0), a.getValue(TabKey(0, 0, 0)))        // C4 is the open C string
    }

    @Test
    fun instrumentsWithoutStringsHaveNoTablature() {
        assertTrue(Tab.assign(scoreOf("flute"), 0).isEmpty())
    }

    @Test
    fun writingInTablatureStoresTheRealPitchAndTheString() {
        val s = scoreOf("guitar-steel")
        val e = Editing.writeTab(s, Cursor(0, 0, 0), string = 4, fret = 3, dur = Duration(NoteType.QUARTER))!!
        val head = e.score.parts[0].measures[0].events[0].notes[0]
        assertEquals(62, head.midi)                                      // fret 3 on the B string = D4
        assertEquals(4, head.string)
        assertNull(Editing.writeTab(s, Cursor(0, 0, 0), string = 9, fret = 0, dur = Duration()))
        assertNull(Editing.writeTab(s, Cursor(0, 0, 0), string = 0, fret = 30, dur = Duration()))
    }

    @Test
    fun tablatureChordsReplaceTheNoteOnTheSameString() {
        var s = scoreOf("guitar-steel")
        s = Editing.writeTab(s, Cursor(0, 0, 0), 0, 3, Duration())!!.score
        s = Editing.writeTab(s, Cursor(0, 0, 0), 1, 2, Duration(), chord = true)!!.score
        s = Editing.writeTab(s, Cursor(0, 0, 0), 1, 4, Duration(), chord = true)!!.score
        val notes = s.parts[0].measures[0].events[0].notes
        assertEquals(listOf(43, 49), notes.map { it.midi })               // G2 and C#3 (fret 4 on the A string)
        assertEquals(2, notes.size)
    }

    @Test
    fun changingTheTuningKeepsPitchesAndDropsStringsThatNoLongerFit() {
        var s = scoreOf("guitar-steel")
        s = Editing.writeTab(s, Cursor(0, 0, 0), 0, 0, Duration())!!.score           // open low E = MIDI 40
        s = Editing.setTuning(s, 0, Tunings.byId("guitar-whole-down")!!.strings)       // low string is now D2 (38)
        val head = s.parts[0].measures[0].events[0].notes[0]
        assertEquals(40, head.midi)
        assertEquals(0, head.string)                                                   // fret 2 on the new low string
        val capo = Editing.setCapo(s, 0, 5)                                            // 38 + 5 = 43 > 40: unplayable on string 0
        assertNull(capo.parts[0].measures[0].events[0].notes[0].string)
    }

    @Test
    fun removingTheTuningRemovesTheTablature() {
        val s = Editing.setTuning(scoreOf("guitar-steel"), 0, emptyList())
        assertEquals(StaffDisplay.STAFF, s.parts[0].display)
        assertEquals(StaffDisplay.STAFF, Editing.setStaffDisplay(s, 0, StaffDisplay.TAB).parts[0].display)
        val back = Editing.setTuning(s, 0, Tunings.byId("bass-4")!!.strings)
        assertEquals(StaffDisplay.BOTH, back.parts[0].display)
    }

    @Test
    fun bakingTheFingeringMakesTheAutomaticChoicesPermanent() {
        val s = melody(scoreOf("guitar-steel"), 60, 64, 67)
        val auto = Tab.assign(s, 0)
        val baked = Editing.bakeFingering(s, 0)
        val notes = baked.parts[0].measures[0].events.filter { !it.isRest }.map { it.notes[0].string }
        assertEquals(listOf(auto.getValue(TabKey(0, 0, 0)).string, auto.getValue(TabKey(0, 1, 0)).string, auto.getValue(TabKey(0, 2, 0)).string), notes)
    }

    @Test
    fun transposingForgetsFingeringBecausePitchesMoved() {
        var s = scoreOf("guitar-steel")
        s = Editing.writeTab(s, Cursor(0, 0, 0), 3, 2, Duration())!!.score
        val t = Transposition.transpose(s, 2)!!
        assertNull(t.parts[0].measures[0].events[0].notes[0].string)
    }

    @Test
    fun brokenTablatureDataIsRepaired() {
        val broken = Score(
            parts = listOf(
                Part(tuning = List(20) { 999 }, capo = 99, display = StaffDisplay.TAB),
                Part(tuning = emptyList(), display = StaffDisplay.BOTH),
            ),
            marks = listOf(com.pintagrama.core.model.MeasureMark()),
        )
        val fixed = Editing.repair(broken)
        assertEquals(12, fixed.parts[0].tuning.size)
        assertTrue(fixed.parts[0].tuning.all { it == 127 })
        assertEquals(12, fixed.parts[0].capo)
        assertEquals(StaffDisplay.STAFF, fixed.parts[1].display)
    }

    @Test
    fun theTuningCatalogIsConsistent() {
        assertEquals(Tunings.ALL.size, Tunings.ALL.map { it.id }.distinct().size)
        assertTrue(Tunings.ALL.all { it.strings.size in 4..7 && it.strings.all { m -> m in 20..90 } })
        assertEquals("guitar-standard", Tunings.matching(guitar.tuning)?.id)
        assertEquals(6, Tunings.byId("guitar-standard")!!.size)
        // Every instrument with strings gets a tablature by default.
        Instruments.ALL.filter { it.tuning.isNotEmpty() }.forEach {
            assertEquals(StaffDisplay.BOTH, it.toPart().display)
            assertEquals(it.tuning, it.toPart().tuning)
        }
    }
}
