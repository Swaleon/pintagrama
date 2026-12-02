package com.pintagrama.core.music

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.ClefSign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClefTest {
    @Test
    fun theKeySignaturesOfTrebleAndBassAreTheOnesAlwaysEngraved() {
        assertEquals(listOf(8, 5, 9, 6, 3, 7, 4), Clef.TREBLE.keySignaturePositions(true, 7))
        assertEquals(listOf(4, 7, 3, 6, 2, 5, 1), Clef.TREBLE.keySignaturePositions(false, 7))
        assertEquals(listOf(6, 3, 7, 4, 1, 5, 2), Clef.BASS.keySignaturePositions(true, 7))
        assertEquals(listOf(2, 5, 1, 4, 0, 3, 6), Clef.BASS.keySignaturePositions(false, 7))
    }

    @Test
    fun everyClefKeepsItsAccidentalsInsideOrJustAroundTheStaff() {
        for (clef in Clef.entries) for (sharps in listOf(true, false)) {
            val positions = clef.keySignaturePositions(sharps, 7)
            assertEquals(7, positions.size)
            assertTrue(positions.all { it in -1..9 }, "$clef ${if (sharps) "sostenidos" else "bemoles"}: $positions")
        }
    }

    @Test
    fun theBottomLineOfEachClefIsTheNoteItsSignFixes() {
        // Treble: G4 on line 2, so the bottom line is E4; bass: F3 on line 4, bottom line G2; alto: C4 on line 3, bottom F3.
        fun index(step: Int, octave: Int) = octave * 7 + step              // C=0 D=1 E=2 F=3 G=4 A=5 B=6
        val cases = mapOf(
            Clef.TREBLE to (index(4, 4) to 2), Clef.BASS to (index(3, 3) to 4), Clef.ALTO to (index(0, 4) to 3),
            Clef.TENOR to (index(0, 4) to 4), Clef.SOPRANO to (index(0, 4) to 1), Clef.MEZZO_SOPRANO to (index(0, 4) to 2),
            Clef.BARITONE to (index(3, 3) to 3), Clef.TREBLE_8VB to (index(4, 3) to 2), Clef.TREBLE_8VA to (index(4, 5) to 2),
            Clef.BASS_8VB to (index(3, 2) to 4),
        )
        for ((clef, fixed) in cases) {
            val (note, line) = fixed
            assertEquals(line, clef.line, clef.name)
            assertEquals(note - 2 * (line - 1), clef.bottomIndex, "${clef.name}: la línea inferior")
        }
    }

    @Test
    fun theClefsThatWereAlwaysThereKeepTheirNamesAndPlaces() {
        assertEquals(30, Clef.TREBLE.bottomIndex)
        assertEquals(18, Clef.BASS.bottomIndex)
        assertEquals(ClefSign.G, Clef.TREBLE.sign)
        assertEquals(ClefSign.F, Clef.BASS.sign)
        assertEquals(listOf("TREBLE", "BASS"), Clef.entries.take(2).map { it.name })
    }

    @Test
    fun aStaffCanBeWrittenInEveryClef() {
        val s = Editing.newScore(measures = 2)
        for (clef in Clef.entries) {
            val changed = Editing.setClef(s, 0, clef)
            assertEquals(clef, changed.parts[0].clef)
            assertEquals(clef.label.isNotBlank(), true)
        }
    }
}
