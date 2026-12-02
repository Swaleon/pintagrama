package com.pintagrama.core.music

import kotlin.test.Test
import kotlin.test.assertEquals

class SpellingTest {
    private fun name(midi: Int, fifths: Int, alter: Int? = null) =
        Spelling.name(Spelling.spell(midi, fifths, alter))

    @Test
    fun cMajorNaturals() {
        assertEquals("Do4", name(60, 0))
        assertEquals("La4", name(69, 0))
        assertEquals("Si3", name(59, 0))
    }

    @Test
    fun outOfKeyPrefersSharpsInSharpKeysAndFlatsInFlatKeys() {
        assertEquals("Do♯4", name(61, 0))      // C major, falls back to sharp
        assertEquals("Fa♯4", name(66, 0))
        assertEquals("Re♭4", name(61, -1))     // F major, flat side
        assertEquals("Do♯4", name(61, 2))      // D major: C♯ is in the key
    }

    @Test
    fun keySignatureNotesGetTheirAlteration() {
        assertEquals("Fa♯4", name(66, 1))      // G major
        assertEquals("Si♭3", name(58, -1))     // F major
        assertEquals("Mi♭4", name(63, -3))     // E♭ major
    }

    @Test
    fun forcedAccidentalOverridesKey() {
        assertEquals("Mi♭4", name(63, 0, -1))
        assertEquals("Re♯4", name(63, 0, 1))
        assertEquals("Fa4", name(65, 1, 0))    // natural against a sharp key
    }

    @Test
    fun octaveBoundariesAreCorrect() {
        // B♯3 is MIDI 60, C♭4 is MIDI 59: the octave number follows the letter.
        val bSharp = Spelling.spell(60, 0, 1)
        assertEquals(6, bSharp.step)
        assertEquals(3, bSharp.octave)
        val cFlat = Spelling.spell(59, 0, -1)
        assertEquals(0, cFlat.step)
        assertEquals(4, cFlat.octave)
    }

    @Test
    fun midiFromIndexRoundTrips() {
        for (fifths in -7..7) {
            for (midi in 36..96) {
                val p = Spelling.spell(midi, fifths)
                if (p.alter == Spelling.keyAlterations(fifths)[p.step]) {
                    assertEquals(midi, Spelling.midiFromIndex(p.index, fifths), "midi=$midi fifths=$fifths")
                }
            }
        }
    }
}
