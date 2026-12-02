package com.pintagrama.core.music

import com.pintagrama.core.model.Event
import com.pintagrama.core.model.NoteType

/** The durations that can be written with a single note symbol (up to one dot), longest first. */
object NoteValues {
    data class Value(val ticks: Int, val type: NoteType, val dots: Int)

    val ALL: List<Value> = NoteType.entries
        .flatMap { t -> listOf(Value(t.ticks * 3 / 2, t, 1), Value(t.ticks, t, 0)) }
        .sortedByDescending { it.ticks }

    /** The single symbol of exactly [ticks], or null if none exists. */
    fun exact(ticks: Int): Value? = ALL.firstOrNull { it.ticks == ticks }

    /** Longest value not greater than [ticks], or null when shorter than a sixteenth. */
    fun largestWithin(ticks: Int): Value? = ALL.firstOrNull { it.ticks <= ticks }

    /** Splits [ticks] greedily into writable values; a remainder shorter than a sixteenth is dropped. */
    fun decompose(ticks: Int): List<Value> {
        val out = mutableListOf<Value>()
        var left = ticks
        while (true) {
            val v = largestWithin(left) ?: break
            out += v
            left -= v.ticks
        }
        return out
    }

    /**
     * Rests that fill [length] ticks starting at [position] inside a measure of [capacity] ticks.
     * A whole-measure rest is a single event; otherwise rests are undotted and aligned to their own size,
     * which gives the usual engraving (a quarter then a half for three beats starting on beat 2).
     */
    fun rests(position: Int, length: Int, capacity: Int): List<Event> {
        if (length <= 0) return emptyList()
        if (position == 0 && length == capacity) {
            exact(capacity)?.let { return listOf(Event(type = it.type, dots = it.dots)) }
        }
        val out = mutableListOf<Event>()
        var pos = position
        var left = length
        while (left > 0) {
            val type = NoteType.entries.firstOrNull { it.ticks <= left && pos % it.ticks == 0 }
                ?: NoteType.entries.lastOrNull { it.ticks <= left }
                ?: break
            out += Event(type = type)
            pos += type.ticks
            left -= type.ticks
        }
        return out
    }
}
