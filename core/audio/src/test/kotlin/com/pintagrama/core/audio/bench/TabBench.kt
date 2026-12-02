package com.pintagrama.core.audio.bench

import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Part
import com.pintagrama.core.music.Tab
import com.pintagrama.core.music.TabCosts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Properties

/**
 * The fingering search of the app (core:music `Tab`) on tablature played by guitarists (GuitarSet), for the bench.
 *
 * Input JSON: `{"tuning": [40, 45, ...], "clips": [{"clip": "...", "train": true, "events": [[[midi, string], ...], ...]}]}`
 * where `string` is the string the player used (0 = lowest). Modes:
 *  - `tab <events.json> <costs.properties or -> <out.json>`: the string chosen for every note, `{"clip": [[string, ...], ...]}`.
 *  - `tab-tune <events.json> <out.properties>`: tunes the costs on the clips marked `train` (coordinate descent).
 */
object TabBench {
    private const val JUMP_LIMIT = 4.0
    private const val JUMP_PENALTY_FLOOR = 3.0

    class Clip(val name: String, val train: Boolean, val events: List<List<Pair<Int, Int>>>)

    class Data(val tuning: List<Int>, val clips: List<Clip>)

    fun read(file: File): Data {
        val root = Json.parseToJsonElement(file.readText()).jsonObject
        val clips = root.getValue("clips").jsonArray.map { c ->
            val o = c.jsonObject
            Clip(
                o.getValue("clip").jsonPrimitive.content,
                o.getValue("train").jsonPrimitive.content.toBoolean(),
                o.getValue("events").jsonArray.map { e -> e.jsonArray.map { n -> n.jsonArray[0].jsonPrimitive.int to n.jsonArray[1].jsonPrimitive.int } },
            )
        }
        return Data(root.getValue("tuning").jsonArray.map { it.jsonPrimitive.int }, clips)
    }

    private fun assign(data: Data, clip: Clip, costs: TabCosts): List<List<Int?>> =
        Tab.assignEvents(Part(tuning = data.tuning), clip.events.map { e -> e.map { NoteHead(it.first) } }, costs)
            .map { event -> event.map { it?.string } }

    /**
     * The playability guard of the tuning: a major scale of one octave, starting on C3, G3 and C4, must stay within a hand
     * position (at most 8 frets between its extremes and no leap above 7 frets), as core:music's TabTest requires.
     */
    fun scalesStayInPosition(tuning: List<Int>, costs: TabCosts): Boolean {
        val steps = listOf(0, 2, 4, 5, 7, 9, 11, 12)
        return listOf(48, 55, 60).all { root ->
            val part = Part(tuning = tuning)
            val positions = Tab.assignEvents(part, steps.map { listOf(NoteHead(root + it)) }, costs).map { it.single() ?: return false }
            val frets = positions.filter { it.fret > 0 }.map { it.fret }
            frets.isEmpty() || (frets.max() - frets.min() <= 8 && positions.zipWithNext().all { (x, y) -> kotlin.math.abs(x.fret - y.fret) <= 7 })
        }
    }

    /** Share of the notes whose string is the one the player used. */
    fun accuracy(data: Data, clips: List<Clip>, costs: TabCosts): Double {
        var right = 0
        var total = 0
        for (clip in clips) {
            val chosen = assign(data, clip, costs)
            clip.events.forEachIndexed { i, event ->
                event.forEachIndexed { j, note ->
                    total++
                    if (chosen[i][j] == note.second) right++
                }
            }
        }
        return if (total == 0) 0.0 else right.toDouble() / total
    }

    fun run(eventsFile: File, costsFile: File?, out: File) {
        val data = read(eventsFile)
        val costs = costsFile?.let { f -> TabCosts.from(Properties().also { p -> f.reader().use(p::load) }) } ?: TabCosts.DEFAULT
        val result = data.clips.associate { clip -> clip.name to JsonArray(assign(data, clip, costs).map { e -> JsonArray(e.map { JsonPrimitive(it) }) }) }
        out.writeText(JsonObject(result).toString())
    }

    fun tune(eventsFile: File, out: File) {
        val data = read(eventsFile)
        val train = data.clips.filter { it.train }
        var best = TabCosts.DEFAULT
        var bestScore = accuracy(data, train, best)
        println("coste inicial: acierto de cuerda en entrenamiento ${"%.4f".format(bestScore)}")
        println("guarda de escalas con los costes iniciales: ${scalesStayInPosition(data.tuning, best)}")
        val doubles = listOf<Pair<String, (TabCosts, Double) -> TabCosts>>(
            "fretWeight" to { c, v -> c.copy(fretWeight = v) }, "openBonus" to { c, v -> c.copy(openBonus = v) },
            "spanWeight" to { c, v -> c.copy(spanWeight = v) }, "spanPenalty" to { c, v -> c.copy(spanPenalty = v) },
            "jumpFree" to { c, v -> c.copy(jumpFree = v) }, "jumpPenalty" to { c, v -> c.copy(jumpPenalty = v) },
            "openSwitch" to { c, v -> c.copy(openSwitch = v) }, "stringMove" to { c, v -> c.copy(stringMove = v) },
        )
        val current = mapOf<String, (TabCosts) -> Double>(
            "fretWeight" to { c -> c.fretWeight }, "openBonus" to { c -> c.openBonus }, "spanWeight" to { c -> c.spanWeight },
            "spanPenalty" to { c -> c.spanPenalty }, "jumpFree" to { c -> c.jumpFree }, "jumpPenalty" to { c -> c.jumpPenalty },
            "openSwitch" to { c -> c.openSwitch }, "stringMove" to { c -> c.stringMove },
        )
        repeat(3) { pass ->
            for ((name, set) in doubles) {
                val now = current.getValue(name)(best)
                // Guard: moving the hand more than JUMP_LIMIT frets always costs at least JUMP_PENALTY_FLOOR extra, so scales and melodies stay in position
                // (GuitarSet is mostly chords and short licks and would otherwise reward leaving it).
                val limit = if (name == "jumpFree") JUMP_LIMIT else Double.MAX_VALUE
                val floor = if (name == "jumpPenalty") JUMP_PENALTY_FLOOR else 0.0
                val candidates = (listOf(0.0, 0.25, 0.5, 0.75, 1.5, 2.0, 4.0).map { now * it } + listOf(0.1, 0.5, 1.0, 2.0))
                    .distinct().filter { it != now && it >= floor && it <= limit }
                for (v in candidates) {
                    val trial = set(best, v)
                    if (!scalesStayInPosition(data.tuning, trial)) continue
                    val score = accuracy(data, train, trial)
                    if (score > bestScore + 1e-9) { best = trial; bestScore = score }
                }
            }
            for (delta in listOf(-1, 1, 2)) {
                val trial = best.copy(spanFree = (best.spanFree + delta).coerceAtLeast(1))
                if (trial != best && scalesStayInPosition(data.tuning, trial)) accuracy(data, train, trial).let { s -> if (s > bestScore + 1e-9) { best = trial; bestScore = s } }
                val trial2 = best.copy(maxSpan = (best.maxSpan + delta).coerceIn(3, 8))
                if (trial2 != best && scalesStayInPosition(data.tuning, trial2)) accuracy(data, train, trial2).let { s -> if (s > bestScore + 1e-9) { best = trial2; bestScore = s } }
            }
            println("pasada ${pass + 1}: acierto de cuerda en entrenamiento ${"%.4f".format(bestScore)}")
        }
        out.writer().use { best.toProperties().store(it, "Tuned on GuitarSet train clips (CC BY 4.0)") }
    }
}
