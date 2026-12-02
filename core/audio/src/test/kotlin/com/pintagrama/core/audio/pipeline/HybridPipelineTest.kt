package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Wav
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HybridPipelineTest {
    private val audio = Wav.Audio(FloatArray(100), 22050)
    private fun n(t: Double, midi: Int) = DetectedNote(t, t + 0.2, midi, 90)

    private class Fake(private val groups: List<GroupNotes>) : MixTranscriber {
        override fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit) = MixResult(groups, null)
    }

    @Test
    fun theEngineWritesTheScoreAndTheStemsCompleteTheBass() {
        val mix = MixPipeline(MixConfig.default(), Fake(listOf(GroupNotes("acoustic_piano", listOf(n(0.0, 60), n(1.0, 62), n(2.0, 64))))))
        val stems = { _: Map<String, Wav.Audio>, _: (Float, String) -> Unit ->
            listOf(StemNotes(InstrumentCatalog.resolve("bass-electric"), listOf(n(0.0, 40), n(0.5, 43), n(1.0, 45))))
        }
        val seen = mutableListOf<Float>()
        val out = HybridPipeline(mix, stems).transcribe(audio, emptyMap()) { p, _ -> seen += p }
        assertEquals(setOf("piano", "bass-electric"), out.parts.map { it.instrument.id }.toSet())
        assertEquals(3, out.parts.first { it.instrument.id == "bass-electric" }.notes.size)
        assertTrue(seen.zipWithNext().all { (a, b) -> a <= b }, "el progreso no retrocede: $seen")
        assertEquals(1f, seen.last())
    }

    @Test
    fun theShippedRulesIncludeTheOtherRule() {
        assertTrue(FusionRules.default().other)
    }
}
