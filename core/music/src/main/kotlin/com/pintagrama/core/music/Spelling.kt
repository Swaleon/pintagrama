package com.pintagrama.core.music

/** A pitch written on the staff. [step] is 0..6 for C D E F G A B. */
data class SpelledPitch(val step: Int, val alter: Int, val octave: Int) {
    /** Diatonic index: number of staff steps counted from C-1. Used to place the notehead. */
    val index: Int get() = octave * 7 + step
}

object Spelling {
    private val STEP_SEMITONES = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val SHARP_ORDER = intArrayOf(3, 0, 4, 1, 5, 2, 6) // F C G D A E B
    private val FLAT_ORDER = intArrayOf(6, 2, 5, 1, 4, 0, 3) // B E A D G C F

    /** Alteration (-1, 0, 1) that the key signature applies to each step. */
    fun keyAlterations(fifths: Int): IntArray {
        val a = IntArray(7)
        if (fifths > 0) for (i in 0 until fifths) a[SHARP_ORDER[i]] = 1
        else for (i in 0 until -fifths) a[FLAT_ORDER[i]] = -1
        return a
    }

    private fun build(step: Int, alter: Int, midi: Int): SpelledPitch {
        val octave = Math.floorDiv(midi - alter - STEP_SEMITONES[step], 12) - 1
        return SpelledPitch(step, alter, octave)
    }

    /**
     * Writes [midi] as a staff pitch. If [forcedAlter] is given the user chose that accidental;
     * otherwise the spelling follows the key signature, preferring sharps in sharp keys
     * and flats in flat keys for out-of-key notes.
     */
    fun spell(midi: Int, fifths: Int, forcedAlter: Int? = null): SpelledPitch {
        val pc = Math.floorMod(midi, 12)
        if (forcedAlter != null) {
            for (s in 0..6) {
                if (Math.floorMod(STEP_SEMITONES[s] + forcedAlter, 12) == pc) {
                    return build(s, forcedAlter, midi)
                }
            }
        }
        val key = keyAlterations(fifths)
        for (s in 0..6) {
            if (Math.floorMod(STEP_SEMITONES[s] + key[s], 12) == pc) return build(s, key[s], midi)
        }
        for (s in 0..6) if (STEP_SEMITONES[s] == pc) return build(s, 0, midi)
        if (fifths >= 0) {
            for (s in 0..6) if (STEP_SEMITONES[s] == Math.floorMod(pc + 11, 12)) return build(s, 1, midi)
        } else {
            for (s in 0..6) if (STEP_SEMITONES[s] == Math.floorMod(pc + 1, 12)) return build(s, -1, midi)
        }
        return build(0, 0, midi)
    }

    /** Semitones above C of a natural step (0..6 = C..B). */
    fun stepSemitones(step: Int): Int = STEP_SEMITONES[step]

    /** MIDI number of the staff position [index] under the given key signature. */
    fun midiFromIndex(index: Int, fifths: Int): Int {
        val step = Math.floorMod(index, 7)
        val octave = Math.floorDiv(index, 7)
        return STEP_SEMITONES[step] + keyAlterations(fifths)[step] + 12 * (octave + 1)
    }

    private val NAMES = arrayOf("Do", "Re", "Mi", "Fa", "Sol", "La", "Si")

    /** Spanish note name, e.g. "Fa♯4". */
    fun name(pitch: SpelledPitch): String {
        val acc = when (pitch.alter) {
            1 -> "♯"
            -1 -> "♭"
            else -> ""
        }
        return NAMES[pitch.step] + acc + pitch.octave
    }
}
