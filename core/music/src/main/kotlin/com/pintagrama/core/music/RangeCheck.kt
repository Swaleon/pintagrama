package com.pintagrama.core.music

import com.pintagrama.core.model.Part
import com.pintagrama.core.model.Score

/** One note of the score: staff, measure, event and note inside the chord. */
data class NoteRef(val part: Int, val measure: Int, val event: Int, val head: Int)

/** Finds notes outside the comfortable range of their instrument, so they can be flagged while writing. */
object RangeCheck {
    /** The instrument preset a staff corresponds to, if it is one of the known ones. */
    private fun presetOf(part: Part): Instrument? = Instruments.forPart(part)

    fun isOutOfRange(part: Part, soundingMidi: Int): Boolean {
        val preset = presetOf(part) ?: return false
        return soundingMidi < preset.low || soundingMidi > preset.high
    }

    /** Human-readable range such as "Do3–Mi♭6" for messages, or null for an unknown instrument. */
    fun describe(part: Part): String? = presetOf(part)?.let {
        "${Spelling.name(Spelling.spell(it.low, 0))}–${Spelling.name(Spelling.spell(it.high, 0))}"
    }

    fun outOfRange(score: Score): Set<NoteRef> {
        val cap = score.time.measureTicks
        val out = HashSet<NoteRef>()
        score.parts.forEachIndexed { pi, part ->
            if (presetOf(part) == null) return@forEachIndexed
            part.measures.forEachIndexed { mi, m ->
                if (m.events.isEmpty()) return@forEachIndexed
                Timeline.events(m, cap).forEachIndexed { ei, e ->
                    e.notes.forEachIndexed { hi, h -> if (isOutOfRange(part, h.midi)) out += NoteRef(pi, mi, ei, hi) }
                }
            }
        }
        return out
    }
}
