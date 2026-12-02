package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.StemNotes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs

/**
 * What to take from the second route (the notes found in separated stems) to complete those of the main engine
 * (a whole-mix transcriber). Every rule can be switched off; see `fusion-rules.json` for the shipped values.
 */
class FusionRules(
    /** Add bass notes from the stems when the engine wrote fewer than [bassBelowPerMinute] of them per minute. */
    val bass: Boolean, val bassIds: Set<String>, val bassBelowPerMinute: Double, val bassToleranceSec: Double,
    /** Add drum hits the engine did not write (none of its own within [drumsToleranceSec]). */
    val drums: Boolean, val drumsId: String, val drumsToleranceSec: Double,
    /** Only when the engine wrote fewer hits than this share of the hits found in the stems. */
    val drumsOnlyBelowShare: Double,
    /** Add notes of the stems' melodic remainder that no engine instrument wrote at the same pitch and time. */
    val other: Boolean, val otherIds: Set<String>, val otherTargetId: String, val otherToleranceSec: Double,
) {
    companion object {
        fun parse(text: String): FusionRules {
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw PipelineConfigException("Las reglas de fusión no son un JSON válido: ${e.message}")
            }
            fun section(name: String) = root[name] as? JsonObject ?: throw PipelineConfigException("Falta la sección «$name» de las reglas de fusión")
            fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: throw PipelineConfigException("Falta «$k»")
            fun JsonObject.num(k: String) = this[k]?.jsonPrimitive?.doubleOrNull ?: throw PipelineConfigException("Falta el número «$k»")
            fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content ?: throw PipelineConfigException("Falta el texto «$k»")
            fun JsonObject.ids(k: String) = (this[k]?.jsonArray ?: throw PipelineConfigException("Falta la lista «$k»")).map { it.jsonPrimitive.content }.toSet()
            val b = section("bass")
            val d = section("drums")
            val o = section("other")
            return FusionRules(
                b.bool("enabled"), b.ids("ids"), b.num("belowPerMinute"), b.num("toleranceMs") / 1000.0,
                d.bool("enabled"), d.text("id"), d.num("toleranceMs") / 1000.0, d.num("onlyBelowShare"),
                o.bool("enabled"), o.ids("candidateIds"), o.text("targetId"), o.num("toleranceMs") / 1000.0,
            )
        }

        fun default(): FusionRules {
            val stream = FusionRules::class.java.classLoader.getResourceAsStream("pipeline/fusion-rules.json")
                ?: throw PipelineConfigException("No se encuentran las reglas de fusión")
            return parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }
    }
}

/**
 * Completes the notes of a whole-mix engine with those found in separated stems. The engine is right when it writes a
 * note (high precision) but can miss a whole instrument or many drum hits; the stems route sees every instrument it was
 * asked about but with more false notes, so it only adds what the engine lacks.
 */
object HybridFusion {
    /**
     * [primary] are the engine's parts, [stems] the parts found in the separated stems (their instrument ids tell what
     * each stem held), [durationSec] the length of the audio.
     */
    fun merge(primary: List<StemNotes>, stems: List<StemNotes>, rules: FusionRules, durationSec: Double): List<StemNotes> {
        val parts = LinkedHashMap<String, StemNotes>()
        primary.forEach { parts[it.instrument.id] = it }
        val minutes = (durationSec / 60.0).coerceAtLeast(1e-6)

        fun add(candidate: StemNotes, notes: List<DetectedNote>, intoId: String = candidate.instrument.id) {
            if (notes.isEmpty()) return
            val target = parts[intoId]
            parts[intoId] = if (target == null) StemNotes(candidate.instrument, notes.sortedBy { it.startSec }, candidate.pitched)
            else StemNotes(target.instrument, (target.notes + notes).sortedBy { it.startSec }, target.pitched)
        }

        if (rules.bass) {
            val own = primary.filter { it.instrument.id in rules.bassIds }.flatMap { it.notes }
            if (own.size / minutes < rules.bassBelowPerMinute) {
                for (c in stems.filter { it.instrument.id in rules.bassIds }) {
                    val missing = c.notes.filter { n -> own.none { it.midi == n.midi && abs(it.startSec - n.startSec) <= rules.bassToleranceSec } }
                    add(c, missing, parts.keys.firstOrNull { it in rules.bassIds } ?: c.instrument.id)
                }
            }
        }
        if (rules.drums) {
            val own = parts[rules.drumsId]?.notes.orEmpty()
            for (c in stems.filter { it.instrument.id == rules.drumsId }) {
                if (own.size >= rules.drumsOnlyBelowShare * c.notes.size) continue
                add(c, c.notes.filter { n -> own.none { abs(it.startSec - n.startSec) <= rules.drumsToleranceSec } })
            }
        }
        if (rules.other) {
            val written = parts.values.filter { it.pitched && it.instrument.id !in rules.bassIds }.flatMap { it.notes }
            for (c in stems.filter { it.instrument.id in rules.otherIds }) {
                add(c, c.notes.filter { n -> written.none { it.midi == n.midi && abs(it.startSec - n.startSec) <= rules.otherToleranceSec } }, rules.otherTargetId)
            }
        }
        return parts.values.toList()
    }
}
