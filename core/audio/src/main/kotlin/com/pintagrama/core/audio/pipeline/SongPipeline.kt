package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.ActivationModel
import com.pintagrama.core.audio.Resampler
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Wav

/** What the device provides that a configuration file cannot describe. */
class Providers(
    /** Runs the Basic Pitch network; null when the model is not available. */
    val activationModel: ActivationModel? = null,
    /** Splits a mix into stems; null when there is no separation service. */
    val separator: Separator? = null,
)

/**
 * Builders for every implementation a configuration may name. A builder returns null when its implementation cannot
 * be used on this device (for example the network is missing), and the factory then looks for a configured fallback.
 */
class StageRegistry(
    val detectors: MutableMap<String, (StageSpec) -> InstrumentDetector> = mutableMapOf(),
    val transcribers: MutableMap<String, (StageSpec, PipelineConfig, Providers) -> Transcriber?> = mutableMapOf(),
    val fusions: MutableMap<String, (StageSpec) -> Fusion> = mutableMapOf(),
    val quantizers: MutableMap<String, (StageSpec) -> ScoreQuantizer> = mutableMapOf(),
) {
    companion object {
        /** The implementations that ship with the app. */
        fun builtIn() = StageRegistry().apply {
            detectors["four-stems"] = { s -> FourStemDetector(s.strings("map").mapValues { InstrumentCatalog.resolve(it.value) }) }
            transcribers["pyin"] = { s, c, _ -> PyinTranscriber(c.tuningHz, s.double("lowestHz"), s.double("highestHz")) }
            transcribers["basic-pitch"] = { _, _, p -> p.activationModel?.let { BasicPitchTranscriber(it) } }
            transcribers["drum-hits"] = { _, _, _ -> DrumHitTranscriber() }
            transcribers["drum-pieces"] = { s, _, _ -> DrumPieceTranscriber(s.ints("midi")) }
            fusions["none"] = { NoFusion() }
            quantizers["grid"] = { GridQuantizer() }
        }
    }
}

/** The song pipeline assembled from a [PipelineConfig]: stems in, notes per instrument out. */
class SongPipeline internal constructor(
    private val config: PipelineConfig,
    val separator: Separator?,
    private val detector: InstrumentDetector,
    private val transcribers: Map<String, Transcriber>,
    private val fusion: Fusion,
    val quantizer: ScoreQuantizer,
) {
    /** Finds the notes of every instrument in [stems]; instruments without notes are left out. */
    fun transcribe(stems: Map<String, Wav.Audio>, onProgress: (Float, String) -> Unit = { _, _ -> }): List<StemNotes> {
        val found = detector.detect(stems)
        val parts = ArrayList<StemNotes>()
        found.forEachIndexed { i, d ->
            val transcriber = transcribers[d.instrument.id] ?: return@forEachIndexed
            val label = "Buscando las notas: ${d.instrument.name}…"
            val from = i.toFloat() / found.size
            val span = 1f / found.size
            onProgress(from, label)
            fun prepare(a: Wav.Audio) = Resampler.normalise(Resampler.resample(a.samples, a.sampleRate, config.sampleRate))
            val progress = { it: Float -> onProgress(from + span * it, label) }
            val group = (transcriber as? StemGroupTranscriber)?.let { g ->
                stems.filterKeys { it.startsWith(g.stemPrefix) }.mapKeys { it.key.removePrefix(g.stemPrefix) }
                    .takeIf { it.isNotEmpty() }?.mapValues { prepare(it.value) }?.let { g to it }
            }
            val notes = if (group != null) group.first.transcribeGroup(group.second, d.instrument, progress)
            else transcriber.transcribe(prepare(stems.getValue(d.stem)), d.instrument, progress)
            if (notes.isNotEmpty()) parts += StemNotes(d.instrument, notes, transcriber.pitched)
        }
        val fused = StaffSplitter.split(fusion.fuse(parts), config.splitStaves)
        onProgress(1f, "Listo")
        return fused
    }
}

object PipelineFactory {
    fun create(
        config: PipelineConfig = PipelineConfig.default(),
        providers: Providers = Providers(),
        registry: StageRegistry = StageRegistry.builtIn(),
    ): SongPipeline {
        fun <T> pick(table: Map<String, T>, kind: String, spec: StageSpec): T =
            table[spec.type] ?: throw PipelineConfigException("No existe la etapa «$kind» de tipo «${spec.type}»")

        val transcribers = config.transcribers.mapNotNull { (instrument, spec) ->
            val primary = pick(registry.transcribers, "transcriber", spec)(spec, config, providers)
            val chosen = primary ?: config.fallbacks[instrument]?.let { fb -> pick(registry.transcribers, "transcriber", fb)(fb, config, providers) }
            chosen?.let { instrument to it }
        }.toMap()
        return SongPipeline(
            config = config,
            separator = providers.separator,
            detector = pick(registry.detectors, "detector", config.detector)(config.detector),
            transcribers = transcribers,
            fusion = pick(registry.fusions, "fusion", config.fusion)(config.fusion),
            quantizer = pick(registry.quantizers, "quantizer", config.quantizer)(config.quantizer),
        )
    }
}
