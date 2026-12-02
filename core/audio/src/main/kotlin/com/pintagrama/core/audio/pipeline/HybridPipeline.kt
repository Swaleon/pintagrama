package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Wav

/**
 * The hybrid route: a whole-mix engine writes the score ([mix]) and the notes found in the separated stems ([stems],
 * normally `SongPipeline::transcribe`) complete it where the engine is weak, following [rules] (see [HybridFusion]).
 * Costs both routes: separation plus the engine.
 */
class HybridPipeline(
    private val mix: MixPipeline,
    private val stems: (Map<String, Wav.Audio>, (Float, String) -> Unit) -> List<StemNotes>,
    private val rules: FusionRules = FusionRules.default(),
) {
    fun transcribe(
        mixAudio: Wav.Audio,
        stemAudio: Map<String, Wav.Audio>,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): MixTranscription {
        // The engine takes the first half of the progress bar, the stems the second.
        val primary = mix.transcribe(mixAudio) { p, m -> onProgress(p * .5f, m) }
        val extra = stems(stemAudio) { p, m -> onProgress(.5f + p * .5f, m) }
        val duration = (primary.parts + extra).flatMap { it.notes }.maxOfOrNull { it.endSec } ?: 0.0
        val merged = HybridFusion.merge(primary.parts, extra, rules, duration)
        onProgress(1f, "Listo")
        return MixTranscription(merged, primary.beats)
    }
}
