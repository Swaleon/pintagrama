package com.pintagrama.core.music

import java.util.Properties

/**
 * The weights of the fingering search in [Tab]. They live in `tab/costs.properties` (and can be tuned on tablature
 * annotated by players, see tools/transcription-bench), not in the search itself.
 */
data class TabCosts(
    /** Cost per fret of every note of a grip: low positions are cheaper. */
    val fretWeight: Double,
    /** Reward per open string. */
    val openBonus: Double,
    /** Cost per fret of stretch between the lowest and highest fretted notes of a chord. */
    val spanWeight: Double,
    /** Stretch (in frets) that costs no extra penalty. */
    val spanFree: Int,
    /** Extra cost per fret of stretch beyond [spanFree]. */
    val spanPenalty: Double,
    /** Widest stretch the search will consider for a chord. */
    val maxSpan: Int,
    /** Hand movement (in frets) between two grips that costs no jump penalty. */
    val jumpFree: Double,
    val jumpPenalty: Double,
    /** Going from a grip with fretted notes to one with only open strings, or back. */
    val openSwitch: Double,
    /** Cost per string of change in the average string between two grips. */
    val stringMove: Double,
    /** Added to a grip that had to be built without respecting the stretch limit. */
    val fallbackPenalty: Double,
) {
    fun toProperties(): Properties = Properties().also { p ->
        FIELDS.forEach { (name, get) -> p[name] = get(this).toString() }
    }

    companion object {
        private val FIELDS: List<Pair<String, (TabCosts) -> Number>> = listOf(
            "fretWeight" to { c -> c.fretWeight }, "openBonus" to { c -> c.openBonus }, "spanWeight" to { c -> c.spanWeight },
            "spanFree" to { c -> c.spanFree }, "spanPenalty" to { c -> c.spanPenalty }, "maxSpan" to { c -> c.maxSpan },
            "jumpFree" to { c -> c.jumpFree }, "jumpPenalty" to { c -> c.jumpPenalty }, "openSwitch" to { c -> c.openSwitch },
            "stringMove" to { c -> c.stringMove }, "fallbackPenalty" to { c -> c.fallbackPenalty },
        )

        /** Reads costs from properties; a missing or non-numeric entry is an error that names it. */
        fun from(p: Properties): TabCosts {
            fun d(name: String) = p.getProperty(name)?.trim()?.toDoubleOrNull() ?: throw IllegalArgumentException("Falta el coste «$name» (número)")
            return TabCosts(
                d("fretWeight"), d("openBonus"), d("spanWeight"), d("spanFree").toInt(), d("spanPenalty"), d("maxSpan").toInt(),
                d("jumpFree"), d("jumpPenalty"), d("openSwitch"), d("stringMove"), d("fallbackPenalty"),
            )
        }

        private fun load(resource: String): TabCosts {
            val stream = TabCosts::class.java.classLoader.getResourceAsStream(resource)
                ?: throw IllegalStateException("No se encuentran los costes de la tablatura ($resource)")
            return from(Properties().also { p -> stream.use { p.load(it.reader(Charsets.UTF_8)) } })
        }

        /** The costs for any fretted instrument (resource `tab/costs.properties`). */
        val DEFAULT: TabCosts by lazy { load("tab/costs.properties") }

        /** Costs tuned on guitarists for six-string instruments (resource `tab/costs-guitar.properties`). */
        val GUITAR: TabCosts by lazy { load("tab/costs-guitar.properties") }

        /** The costs to use for a part with these open strings. */
        fun forTuning(tuning: List<Int>): TabCosts = if (tuning.size == GUITAR_STRINGS) GUITAR else DEFAULT

        private const val GUITAR_STRINGS = 6
    }
}
