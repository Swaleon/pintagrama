package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TranspositionTest {
    @Test
    fun upOneToneFromCGivesD() {
        assertEquals(2, Transposition.transposeFifths(0, 2))
    }

    @Test
    fun clarinetInBFlatWrittenKey() {
        assertEquals(2, Transposition.transposeFifths(0, 2))      // concert C -> written D
        assertEquals(0, Transposition.transposeFifths(-2, 2))     // concert Bb -> written C
    }

    @Test
    fun hornInFAndAltoSax() {
        assertEquals(1, Transposition.transposeFifths(0, 7))
        assertEquals(3, Transposition.transposeFifths(0, 9))
    }

    @Test
    fun octaveLeavesKeyUnchanged() {
        for (f in -5..5) assertEquals(f, Transposition.transposeFifths(f, 12))
        assertEquals(-4, Transposition.transposeFifths(-4, -12))
    }

    @Test
    fun octaveMayRewriteExtremeKeysEnharmonically() {
        assertEquals(-5, Transposition.transposeFifths(7, 12))
    }

    @Test
    fun tritoneChoosesSharpUpAndFlatDown() {
        assertEquals(6, Transposition.transposeFifths(0, 6))
        assertEquals(-6, Transposition.transposeFifths(0, -6))
    }

    @Test
    fun transposeMovesEveryPartAndClearsManualAccidentals() {
        var s = Editing.newScore(instruments = listOf(Instruments.byId("piano")!!, Instruments.byId("cello")!!), measures = 2)
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(60, alter = 1)), Duration())!!.score
        s = Editing.write(s, Cursor(1, 0, 0), listOf(NoteHead(48)), Duration())!!.score
        val t = Transposition.transpose(s, 2)!!
        assertEquals(62, t.parts[0].measures[0].events[0].notes[0].midi)
        assertEquals(null, t.parts[0].measures[0].events[0].notes[0].alter)
        assertEquals(50, t.parts[1].measures[0].events[0].notes[0].midi)
        assertEquals(2, t.fifths)
    }

    @Test
    fun rejectsOutOfPianoRange() {
        var s = Editing.newScore(measures = 1)
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(107)), Duration())!!.score
        assertNull(Transposition.transpose(s, 2))
        assertEquals(108, Transposition.transpose(s, 1)!!.parts[0].measures[0].events[0].notes[0].midi)
    }
}
