package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Part
import com.pintagrama.core.model.Score
import kotlin.math.abs

/** Where a note is played: [string] counts from the bottom line of the tablature (0). */
data class FretPos(val string: Int, val fret: Int)

/** Identifies one note of a staff: measure, event and note inside the chord. */
data class TabKey(val measure: Int, val event: Int, val head: Int)

/**
 * Conversion between notation and tablature. Notes keep their sounding pitch in the score; the string and
 * fret are either chosen by the player ([NoteHead.string]) or worked out here so that the fretting hand
 * moves as little as possible.
 */
object Tab {
    const val MAX_FRET = 24

    /** Highest number of notes of a chord that is searched exhaustively. */
    private const val MAX_COMBINATIONS = 4000

    /** The pitch played on [string] at [fret] with the part's tuning and capo. */
    fun midiAt(part: Part, string: Int, fret: Int): Int = part.tuning[string] + part.capo + fret

    /** Fret of [midi] on [string], or null when it cannot be played there. */
    fun fretOn(part: Part, string: Int, midi: Int): Int? {
        val open = part.tuning.getOrNull(string) ?: return null
        val fret = midi - open - part.capo
        return fret.takeIf { it in 0..MAX_FRET }
    }

    /** Every string/fret that produces [midi], lowest fret first. */
    fun positions(part: Part, midi: Int): List<FretPos> =
        part.tuning.indices.mapNotNull { s -> fretOn(part, s, midi)?.let { FretPos(s, it) } }.sortedBy { it.fret }

    /** True if the part's lowest or highest playable note covers [midi]. */
    fun playable(part: Part, midi: Int): Boolean = positions(part, midi).isNotEmpty()

    /**
     * One way of playing all notes of an event: a position for each head, in head order (null for a note this
     * instrument cannot play).
     */
    private class Option(val positions: List<FretPos?>, val own: Double) {
        private val played = positions.filterNotNull()

        /** Center of the fretted notes (open strings do not tie the hand down), or null if all are open. */
        val center: Double? = played.filter { it.fret > 0 }.takeIf { it.isNotEmpty() }?.map { it.fret }?.average()
        val stringMean: Double = if (played.isEmpty()) 0.0 else played.map { it.string }.average()
    }

    /**
     * String and fret for every note of [part] (keyed by measure, event and note). Notes the player placed on
     * a string keep it; the rest are chosen by minimising hand movement over the whole piece.
     */
    fun assign(score: Score, partIndex: Int, costs: TabCosts = TabCosts.forTuning(score.parts[partIndex].tuning)): Map<TabKey, FretPos> {
        val part = score.parts[partIndex]
        if (part.tuning.isEmpty()) return emptyMap()
        val cap = score.time.measureTicks

        class Slot(val key: Pair<Int, Int>, val heads: List<NoteHead>)
        val slots = ArrayList<Slot>()
        part.measures.forEachIndexed { mi, m ->
            if (m.events.isEmpty()) return@forEachIndexed
            Timeline.events(m, cap).forEachIndexed { ei, e -> if (!e.isRest) slots += Slot(mi to ei, e.notes) }
        }
        if (slots.isEmpty()) return emptyMap()

        val chosen = search(part, slots.map { it.heads }, costs)
        val out = HashMap<TabKey, FretPos>()
        slots.forEachIndexed { i, slot ->
            slot.heads.indices.forEach { hi ->
                chosen[i].getOrNull(hi)?.let { out[TabKey(slot.key.first, slot.key.second, hi)] = it }
            }
        }
        return out
    }

    /**
     * The same search on a plain list of events (each a list of notes played together, in time order), for callers
     * that have no score: the position of every note, null for one the instrument cannot play.
     */
    fun assignEvents(part: Part, events: List<List<NoteHead>>, costs: TabCosts = TabCosts.forTuning(part.tuning)): List<List<FretPos?>> =
        if (part.tuning.isEmpty() || events.isEmpty()) events.map { e -> e.map { null } } else search(part, events, costs)

    private fun search(part: Part, events: List<List<NoteHead>>, costs: TabCosts): List<List<FretPos?>> {
        val options = events.map { optionsFor(part, it, costs) }
        val slotCount = events.size

        // Viterbi over the events: cost[i][j] is the best total cost ending with option j of event i.
        val cost = Array(slotCount) { DoubleArray(options[it].size) }
        val from = Array(slotCount) { IntArray(options[it].size) }
        options[0].forEachIndexed { j, o -> cost[0][j] = o.own }
        for (i in 1 until slotCount) {
            options[i].forEachIndexed { j, o ->
                var best = Double.MAX_VALUE
                var arg = 0
                options[i - 1].forEachIndexed { k, prev ->
                    val c = cost[i - 1][k] + transition(prev, o, costs)
                    if (c < best) { best = c; arg = k }
                }
                cost[i][j] = best + o.own
                from[i][j] = arg
            }
        }
        var j = cost.last().indices.minByOrNull { cost.last()[it] } ?: 0
        val chosen = arrayOfNulls<Option>(slotCount)
        for (i in (0 until slotCount).reversed()) {
            chosen[i] = options[i][j]
            j = from[i][j]
        }
        return events.mapIndexed { i, heads -> List(heads.size) { hi -> chosen[i]?.positions?.getOrNull(hi) } }
    }

    private fun transition(a: Option, b: Option, costs: TabCosts): Double {
        val ca = a.center
        val cb = b.center
        val move = when {
            ca != null && cb != null -> {
                val d = abs(ca - cb)
                d + if (d > costs.jumpFree) costs.jumpPenalty else 0.0
            }
            ca == null && cb == null -> 0.0
            else -> costs.openSwitch
        }
        return move + abs(a.stringMean - b.stringMean) * costs.stringMove
    }

    /** All playable ways to fret the notes of one event, each with its own comfort cost. */
    private fun optionsFor(part: Part, heads: List<NoteHead>, costs: TabCosts): List<Option> {
        val candidates: List<List<FretPos>> = heads.map { h ->
            val all = positions(part, h.midi)
            val fixed = h.string?.let { s -> all.firstOrNull { it.string == s } }
            when {
                fixed != null -> listOf(fixed)
                all.isNotEmpty() -> all
                else -> emptyList()
            }
        }
        // A note that cannot be played on this instrument is left out of the search; it gets no position.
        val playable = candidates.indices.filter { candidates[it].isNotEmpty() }
        if (playable.isEmpty()) return listOf(Option(List(heads.size) { null }, 0.0))

        val results = ArrayList<Option>()
        val chosen = arrayOfNulls<FretPos>(heads.size)
        val usedStrings = HashSet<Int>()

        fun spanOk(): Boolean {
            val fretted = chosen.filterNotNull().filter { it.fret > 0 }.map { it.fret }
            return fretted.isEmpty() || fretted.max() - fretted.min() <= costs.maxSpan
        }

        fun visit(k: Int) {
            if (results.size >= MAX_COMBINATIONS) return
            if (k == playable.size) {
                val positions = chosen.toList()
                results += Option(positions, ownCost(positions.filterNotNull(), costs))
                return
            }
            val idx = playable[k]
            for (p in candidates[idx]) {
                if (p.string in usedStrings) continue
                chosen[idx] = p
                usedStrings += p.string
                if (spanOk()) visit(k + 1)
                usedStrings -= p.string
                chosen[idx] = null
            }
        }
        visit(0)
        if (results.isEmpty()) {
            // Too wide to finger comfortably, or not enough strings: fall back to lowest frets on distinct strings.
            val fallback = arrayOfNulls<FretPos>(heads.size)
            val used = HashSet<Int>()
            for (i in playable) {
                val p = candidates[i].firstOrNull { it.string !in used } ?: candidates[i].first()
                used += p.string
                fallback[i] = p
            }
            results += Option(fallback.toList(), ownCost(fallback.filterNotNull(), costs) + costs.fallbackPenalty)
        }
        return results
    }

    /** Comfort of one grip: low positions, small stretches and open strings are cheaper. */
    private fun ownCost(positions: List<FretPos>, costs: TabCosts): Double {
        val fretted = positions.filter { it.fret > 0 }.map { it.fret }
        var c = positions.sumOf { it.fret * costs.fretWeight }
        c -= positions.count { it.fret == 0 } * costs.openBonus
        if (fretted.size > 1) {
            val span = fretted.max() - fretted.min()
            c += span * costs.spanWeight + if (span > costs.spanFree) (span - costs.spanFree) * costs.spanPenalty else 0.0
        }
        return c
    }
}
