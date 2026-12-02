package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.model.Clef

/**
 * Writes a polyphonic instrument on two staves (a grand staff for the piano): notes at or above the split pitch go to
 * the upper staff, the rest to the lower one. Cheaper than real voices and what a pianist expects to read.
 */
object StaffSplitter {
    fun split(parts: List<StemNotes>, splitAt: Map<String, Int>): List<StemNotes> =
        parts.flatMap { part ->
            val pitch = splitAt[part.instrument.id]
            if (pitch == null || !part.pitched) return@flatMap listOf(part)
            val (high, low) = part.notes.partition { it.midi >= pitch }
            when {
                high.isEmpty() || low.isEmpty() -> listOf(part)
                else -> listOf(
                    StemNotes(part.instrument.copy(name = part.instrument.name + " (mano derecha)", clef = Clef.TREBLE), high),
                    StemNotes(part.instrument.copy(id = part.instrument.id + "-left", name = part.instrument.name + " (mano izquierda)", clef = Clef.BASS), low),
                )
            }
        }
}
