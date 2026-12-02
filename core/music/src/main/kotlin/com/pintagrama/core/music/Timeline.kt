package com.pintagrama.core.music

import com.pintagrama.core.model.Event
import com.pintagrama.core.model.Measure
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType

/** Selection inside a score: a staff, a measure, an event, and optionally one note of a chord. */
data class Cursor(val part: Int, val measure: Int, val event: Int, val head: Int = -1)

/** The rhythm chosen in the editor: written value, dots, and an optional tuplet (3, 5, 6 or 7 notes). */
data class Duration(val type: NoteType = NoteType.QUARTER, val dots: Int = 0, val tuplet: Int = 0) {
    /** (actual, normal) of the tuplet, e.g. (3, 2) for a triplet. */
    val ratio: Pair<Int, Int>?
        get() = when (tuplet) {
            3 -> 3 to 2
            5 -> 5 to 4
            6 -> 6 to 4
            7 -> 7 to 4
            else -> null
        }

    val baseTicks: Int get() = type.ticks * ((1 shl (dots + 1)) - 1) / (1 shl dots)
}

/** Helpers for the events of one measure. */
object Timeline {
    /** Events of [measure]; an empty measure is expanded to the rest(s) filling [capacity]. */
    fun events(measure: Measure, capacity: Int): List<Event> =
        if (measure.events.isEmpty()) NoteValues.rests(0, capacity, capacity) else measure.events

    /** Start tick of each event. */
    fun starts(events: List<Event>): IntArray {
        val out = IntArray(events.size)
        var t = 0
        events.forEachIndexed { i, e ->
            out[i] = t
            t += e.ticks
        }
        return out
    }

    /** True if the event carries nothing besides its rest duration, so it can be merged with neighbours. */
    private fun isPlainRest(e: Event) =
        e.isRest && e.tuplet == null && e.grace.isEmpty() && e.dynamic == null && e.ottava == 0

    /** Merges runs of plain rests and returns the compact stored form of the measure. */
    fun normalize(events: List<Event>, capacity: Int): Measure {
        val out = mutableListOf<Event>()
        var pos = 0
        var i = 0
        while (i < events.size) {
            if (isPlainRest(events[i])) {
                val runStart = pos
                var len = 0
                while (i < events.size && isPlainRest(events[i])) {
                    len += events[i].ticks
                    i++
                }
                out += NoteValues.rests(runStart, len, capacity)
                pos += len
            } else {
                out += events[i]
                pos += events[i].ticks
                i++
            }
        }
        val whole = NoteValues.rests(0, capacity, capacity)
        return if (out == whole) Measure() else Measure(out)
    }

    /** Splits [event] so that only its first [keep] ticks remain (as tied notes if it carries pitches). */
    fun cutHead(event: Event, keep: Int, position: Int, capacity: Int): List<Event> {
        if (event.isRest) return NoteValues.rests(position, keep, capacity)
        val values = NoteValues.decompose(keep)
        return values.mapIndexed { i, v ->
            val last = i == values.lastIndex
            Event(
                type = v.type,
                dots = v.dots,
                notes = event.notes.map { it.copy(tieToNext = !last) },
                grace = if (i == 0) event.grace else emptyList(),
                dynamic = if (i == 0) event.dynamic else null,
                ottava = event.ottava,
            )
        }
    }

    /**
     * Replaces the time range [from, to) with [insert]. Events that stick out of the range are shortened
     * (the part that remains before the range stays a note, the part after it becomes rest). A tuplet that
     * is touched is replaced entirely so that no half tuplet is ever left behind.
     */
    fun replaceRange(events: List<Event>, from: Int, to: Int, insert: List<Event>, capacity: Int): List<Event> {
        data class Placed(val e: Event, val start: Int) {
            val end get() = start + e.ticks
        }

        val starts = starts(events)
        val list = events.mapIndexed { i, e -> Placed(e, starts[i]) }
        var a = from
        var b = to
        var changed = true
        while (changed) {
            changed = false
            for (p in list) {
                val t = p.e.tuplet ?: continue
                if (p.end > a && p.start < b) {
                    val group = list.filter { it.e.tuplet?.group == t.group && it.e.tuplet?.actual == t.actual }
                    val ga = group.minOf { it.start }
                    val gb = group.maxOf { it.end }
                    if (ga < a) { a = ga; changed = true }
                    if (gb > b) { b = gb; changed = true }
                }
            }
        }
        val out = mutableListOf<Event>()
        for (p in list) {
            if (p.end <= a) out += p.e
            else if (p.start < a) out += cutHead(p.e, a - p.start, p.start, capacity)
        }
        out += NoteValues.rests(a, from - a, capacity)
        out += insert
        out += NoteValues.rests(to, b - to, capacity)
        for (p in list) {
            if (p.start >= b) out += p.e
            else if (p.end > b) out += NoteValues.rests(b, p.end - b, capacity)
        }
        return out
    }

    /** Head list sorted by pitch, without duplicates. */
    fun sortedHeads(heads: List<NoteHead>): List<NoteHead> = heads.distinctBy { it.midi }.sortedBy { it.midi }
}
