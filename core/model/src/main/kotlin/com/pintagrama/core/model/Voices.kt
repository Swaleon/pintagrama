package com.pintagrama.core.model

/** Which parts of a score share a staff. See [Part.voice]. */
object Voices {
    /** Voices on one staff, counting the main one. */
    const val MAX = 4

    /** Index of the part that owns the staff [index] is written on. */
    fun owner(parts: List<Part>, index: Int): Int {
        var i = index.coerceIn(0, (parts.size - 1).coerceAtLeast(0))
        while (i > 0 && parts[i].voice > 0) i--
        return i
    }

    /** The part [owner] followed by its voices, in order. */
    fun group(parts: List<Part>, owner: Int): List<Int> {
        if (owner !in parts.indices) return emptyList()
        val out = arrayListOf(owner)
        var i = owner + 1
        while (i < parts.size && parts[i].voice > 0) out += i++
        return out
    }

    /** Indices of the parts that own a staff. */
    fun owners(parts: List<Part>): List<Int> = parts.indices.filter { parts[it].voice == 0 }

    /** Staves in the score (parts that are not voices of another). */
    fun staffCount(parts: List<Part>): Int = parts.count { it.voice == 0 }

    /** The fields a voice takes from its staff. */
    fun inherit(from: Part, voice: Part): Part = voice.copy(
        name = from.name, program = from.program, clef = from.clef, transposition = from.transposition, volume = from.volume,
        tuning = from.tuning, capo = from.capo, display = from.display,
    )
}
