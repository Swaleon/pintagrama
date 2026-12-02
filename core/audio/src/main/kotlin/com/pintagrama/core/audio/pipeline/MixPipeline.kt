package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.BeatGrid
import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.DrumTranscriber
import com.pintagrama.core.audio.SeparationClient
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Wav
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The notes one instrument group of a whole-mix transcriber, under the engine's own name for it (`electric_bass`...). */
class GroupNotes(val group: String, val notes: List<DetectedNote>)

/** What a whole-mix transcriber heard: the notes per instrument group and, if it tracked them, the beats. */
class MixResult(val groups: List<GroupNotes>, val beats: BeatGrid? = null)

/** Transcribes a whole mix at once, with no separation: one list of notes per instrument it hears. */
interface MixTranscriber {
    fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit = { _, _ -> }): MixResult
}

/** A whole-mix transcriber that runs in the separation service on the user's computer (see tools/separation-server). */
class ServiceMixTranscriber(
    private val client: SeparationClient,
    private val engine: String,
    private val uploadRate: Int,
    private val isCancelled: () -> Boolean = { false },
) : MixTranscriber {
    override fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit): MixResult {
        val result = client.transcribe(Wav.write(audio.samples, uploadRate), engine, isCancelled = isCancelled, onProgress = onProgress)
        return MixResult(result.instruments.map { GroupNotes(it.instrument, it.notes) }, result.beats)
    }
}

/**
 * What a whole-mix pipeline does, read from JSON (see `song-muscriptor.json`): which service engine to ask, how its
 * instrument groups map to the app's instruments, and how its drum notes map to the three lines of the drum staff.
 */
class MixConfig(
    val uploadRate: Int,
    val engine: StageSpec,
    /** Engine group name -> instrument id of the app. Groups that are not listed are ignored. */
    val groups: Map<String, String>,
    /** Drum note number sent by the engine (General MIDI) -> note number written on the drum staff. */
    val drumPitches: Map<Int, Int>,
    /** Used for drum notes that are not in [drumPitches]. */
    val drumDefault: Int,
    /** An instrument with fewer notes than this is dropped as noise. */
    val minNotes: Int,
    /** Instrument id -> MIDI note where its notes are divided between a treble and a bass staff (piano: 60). */
    val splitStaves: Map<String, Int> = emptyMap(),
    /** Move the notes earlier by the delay the beat tracker measured between the transcribed onsets and the beats. */
    val applyOnsetDelay: Boolean = true,
) {
    companion object {
        fun parse(text: String): MixConfig {
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                throw PipelineConfigException("La configuración no es un JSON válido: ${e.message}")
            }
            fun num(name: String) = root[name]?.jsonPrimitive?.doubleOrNull?.toInt() ?: throw PipelineConfigException("Falta «$name»")
            fun table(name: String) = root[name] as? JsonObject ?: throw PipelineConfigException("Falta la tabla «$name»")
            val engine = table("engine")
            return MixConfig(
                uploadRate = num("uploadRate"),
                engine = StageSpec(
                    engine["type"]?.jsonPrimitive?.contentOrNull ?: throw PipelineConfigException("«engine» no tiene «type»"),
                    engine.filterKeys { it != "type" },
                ),
                groups = table("groups").mapValues { it.value.jsonPrimitive.content },
                drumPitches = table("drumPitches").entries.associate { (k, v) ->
                    (k.toIntOrNull() ?: throw PipelineConfigException("«drumPitches» tiene una clave no numérica: $k")) to
                        (v.jsonPrimitive.doubleOrNull?.toInt() ?: throw PipelineConfigException("«drumPitches» debe tener números"))
                },
                drumDefault = num("drumDefault"),
                minNotes = num("minNotes"),
                splitStaves = (root["splitStaves"] as? JsonObject)?.mapValues {
                    it.value.jsonPrimitive.doubleOrNull?.toInt() ?: throw PipelineConfigException("«splitStaves» debe tener números")
                }.orEmpty(),
                applyOnsetDelay = root["applyOnsetDelay"]?.jsonPrimitive?.booleanOrNull ?: true,
            )
        }

        fun default(): MixConfig {
            val stream = MixConfig::class.java.classLoader.getResourceAsStream("pipeline/song-muscriptor.json")
                ?: throw PipelineConfigException("No se encuentra la configuración del transcriptor de mezcla")
            return parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }
    }
}

/** The result of a whole-mix pipeline: the notes of each instrument of the app and the beats to quantize them against. */
class MixTranscription(val parts: List<StemNotes>, val beats: BeatGrid?)

/** Audio -> notes per instrument in one step, for engines that hear the instruments in the mix themselves. */
class MixPipeline(private val config: MixConfig, private val engine: MixTranscriber) {
    fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit = { _, _ -> }): MixTranscription {
        val found = engine.transcribe(audio, onProgress)
        val delay = found.beats?.onsetDelay?.takeIf { config.applyOnsetDelay } ?: 0.0
        val byInstrument = LinkedHashMap<String, MutableList<DetectedNote>>()
        for (group in found.groups) {
            val id = config.groups[group.group] ?: continue
            byInstrument.getOrPut(id) { ArrayList() } +=
                if (delay == 0.0) group.notes else group.notes.map { it.copy(startSec = it.startSec - delay, endSec = it.endSec - delay) }
        }
        val parts = byInstrument.mapNotNull { (id, notes) ->
            if (notes.size < config.minNotes) return@mapNotNull null
            val instrument = InstrumentCatalog.resolve(id)
            if (instrument.id == DrumTranscriber.INSTRUMENT.id) {
                val mapped = notes.map { it.copy(midi = config.drumPitches[it.midi] ?: config.drumDefault) }
                StemNotes(instrument, mapped.sortedBy { it.startSec }, pitched = false)
            } else {
                StemNotes(instrument, notes.sortedBy { it.startSec })
            }
        }
        onProgress(1f, "Listo")
        return MixTranscription(StaffSplitter.split(parts, config.splitStaves), found.beats)
    }
}
