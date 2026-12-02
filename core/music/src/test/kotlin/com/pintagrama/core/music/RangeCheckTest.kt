package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RangeCheckTest {
    private fun score(vararg ids: String) =
        Editing.newScore(instruments = ids.map { Instruments.byId(it)!! }, measures = 2)

    @Test
    fun notesInsideTheRangeAreFine() {
        var s = score("flute")
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(72)), Duration())!!.score    // C5
        assertTrue(RangeCheck.outOfRange(s).isEmpty())
    }

    @Test
    fun notesBelowOrAboveTheRangeAreFlagged() {
        var s = score("flute")
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(48)), Duration())!!.score        // C3, below the flute
        s = Editing.write(s, Cursor(0, 0, 1), listOf(NoteHead(100), NoteHead(72)), Duration())!!.score
        assertEquals(setOf(NoteRef(0, 0, 0, 0), NoteRef(0, 0, 1, 1)), RangeCheck.outOfRange(s))
    }

    @Test
    fun rangeIsTheSoundingRangeSoTransposingInstrumentsAreJudgedByWhatTheySound() {
        // Bb clarinet lowest sounding note is D3 (50): written E3 would be 52.
        var s = score("clarinet-bb")
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(49)), Duration())!!.score
        s = Editing.write(s, Cursor(0, 0, 1), listOf(NoteHead(50)), Duration())!!.score
        assertEquals(setOf(NoteRef(0, 0, 0, 0)), RangeCheck.outOfRange(s))
    }

    @Test
    fun customStavesAreNeverFlagged() {
        val custom = Part(name = "Rara", program = 99, transposition = 5)
        assertNull(RangeCheck.describe(custom))
        assertTrue(!RangeCheck.isOutOfRange(custom, 20))
    }

    @Test
    fun describeGivesAReadableRange() {
        assertNotNull(RangeCheck.describe(Instruments.byId("cello")!!.toPart()))
        assertTrue(RangeCheck.describe(Instruments.byId("cello")!!.toPart())!!.contains("–"))
    }
}
