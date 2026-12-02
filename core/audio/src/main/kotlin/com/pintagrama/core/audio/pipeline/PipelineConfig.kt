package com.pintagrama.core.audio.pipeline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Error in a pipeline configuration file; the message says what to fix. */
class PipelineConfigException(message: String) : Exception(message)

/** One stage: the [type] of implementation to use and its settings. */
class StageSpec(val type: String, private val params: Map<String, JsonElement> = emptyMap()) {
    fun double(name: String): Double =
        params[name]?.jsonPrimitive?.doubleOrNull ?: throw PipelineConfigException("Falta el número «$name» en la etapa «$type»")

    fun string(name: String): String =
        params[name]?.jsonPrimitive?.contentOrNull ?: throw PipelineConfigException("Falta el texto «$name» en la etapa «$type»")

    fun ints(name: String): Map<String, Int> =
        (params[name] as? JsonObject)?.mapValues { it.value.jsonPrimitive.doubleOrNull?.toInt() ?: throw PipelineConfigException("«$name» de «$type» debe ser numérico") }
            ?: throw PipelineConfigException("Falta la tabla «$name» en la etapa «$type»")

    fun strings(name: String): Map<String, String> =
        (params[name] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }
            ?: throw PipelineConfigException("Falta la tabla «$name» en la etapa «$type»")
}

/**
 * What the song pipeline does, read from a JSON file so that nothing is fixed in the code. See
 * `song-default.json` for the shipped configuration and its meaning.
 */
class PipelineConfig(
    val sampleRate: Int,
    val tuningHz: Double,
    val separator: StageSpec,
    val detector: StageSpec,
    /** Transcriber per instrument id. */
    val transcribers: Map<String, StageSpec>,
    /** Used instead of the entry in [transcribers] when its model is not available on this device. */
    val fallbacks: Map<String, StageSpec>,
    val fusion: StageSpec,
    val quantizer: StageSpec,
    /** Instrument id -> MIDI note where its notes are divided between a treble and a bass staff (piano: 60). */
    val splitStaves: Map<String, Int> = emptyMap(),
) {
    fun withTuning(hz: Double) = PipelineConfig(sampleRate, hz, separator, detector, transcribers, fallbacks, fusion, quantizer, splitStaves)

    companion object {
        private const val SUPPORTED_VERSION = 1

        fun parse(text: String): PipelineConfig {
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw PipelineConfigException("La configuración no es un JSON válido: ${e.message}")
            }
            val version = root["version"]?.jsonPrimitive?.doubleOrNull?.toInt()
            if (version != SUPPORTED_VERSION) throw PipelineConfigException("Versión de configuración no admitida: $version")

            fun spec(el: JsonElement?, where: String): StageSpec {
                val o = el as? JsonObject ?: throw PipelineConfigException("Falta la etapa «$where»")
                val type = o["type"]?.jsonPrimitive?.contentOrNull ?: throw PipelineConfigException("La etapa «$where» no tiene «type»")
                return StageSpec(type, o.filterKeys { it != "type" })
            }

            fun specs(el: JsonElement?, where: String): Map<String, StageSpec> =
                (el as? JsonObject ?: throw PipelineConfigException("Falta «$where»")).mapValues { spec(it.value, "$where.${it.key}") }

            fun number(name: String) = root[name]?.jsonPrimitive?.doubleOrNull ?: throw PipelineConfigException("Falta «$name»")

            return PipelineConfig(
                sampleRate = number("sampleRate").toInt(),
                tuningHz = number("tuningHz"),
                separator = spec(root["separator"], "separator"),
                detector = spec(root["detector"], "detector"),
                transcribers = specs(root["transcribers"], "transcribers"),
                fallbacks = (root["fallbacks"] as? JsonObject)?.let { specs(it, "fallbacks") } ?: emptyMap(),
                fusion = spec(root["fusion"], "fusion"),
                quantizer = spec(root["quantizer"], "quantizer"),
                splitStaves = (root["splitStaves"] as? JsonObject)?.mapValues {
                    it.value.jsonPrimitive.doubleOrNull?.toInt() ?: throw PipelineConfigException("«splitStaves» debe tener números")
                }.orEmpty(),
            )
        }

        /** The configuration that ships with the app (resource `pipeline/song-default.json`). */
        fun default(): PipelineConfig {
            val stream = PipelineConfig::class.java.classLoader.getResourceAsStream("pipeline/song-default.json")
                ?: throw PipelineConfigException("No se encuentra la configuración por defecto")
            return parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }
    }
}
