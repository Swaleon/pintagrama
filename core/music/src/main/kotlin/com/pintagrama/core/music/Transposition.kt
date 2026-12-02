package com.pintagrama.core.music

import com.pintagrama.core.model.Event
import com.pintagrama.core.model.Measure
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Score

object Transposition {
    /**
     * Key signature after moving [semitones]. Each semitone is 7 steps on the circle of fifths.
     * The ambiguous tritone (F♯/G♭) goes to the sharp side when moving up, flat side when down.
     */
    fun transposeFifths(fifths: Int, semitones: Int): Int {
        val r = Math.floorMod(fifths + 7 * semitones, 12)
        if (r == 6) return if (semitones > 0) 6 else -6
        return if (r > 6) r - 12 else r
    }

    /** True if every note, grace notes included, stays inside the piano range after the move. */
    fun fits(score: Score, semitones: Int): Boolean =
        score.parts.all { part ->
            part.measures.all { m ->
                m.events.all { e ->
                    (e.notes + e.grace).all { (it.midi + semitones) in Editing.MIN_MIDI..Editing.MAX_MIDI }
                }
            }
        }

    /** Moves the whole score; returns null if a note would leave the piano range. */
    fun transpose(score: Score, semitones: Int): Score? {
        if (semitones == 0) return score
        if (!fits(score, semitones)) return null
        fun head(h: NoteHead) = h.copy(midi = h.midi + semitones, alter = null, string = null)
        fun event(e: Event) = e.copy(notes = e.notes.map(::head), grace = e.grace.map(::head))
        return score.copy(
            fifths = transposeFifths(score.fifths, semitones),
            parts = score.parts.map { p ->
                p.copy(measures = p.measures.map { m -> Measure(m.events.map(::event)) })
            },
        )
    }
}
