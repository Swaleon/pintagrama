package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.TestAudio
import com.pintagrama.core.audio.Wav
import com.pintagrama.core.music.Instrument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PipelineTest {
    private val rate = TestAudio.SR

    private fun stems(tone: Wav.Audio, other: Wav.Audio = Wav.Audio(FloatArray(rate), rate)) = mapOf(
        "vocals" to tone, "bass" to Wav.Audio(FloatArray(rate), rate), "drums" to Wav.Audio(FloatArray(rate), rate), "other" to other,
    )

    private val tone get() = Wav.Audio(TestAudio.render(listOf(TestAudio.Tone(64.0, 0.2, 1.0)), 1.6), rate)

    @Test
    fun theShippedConfigurationParses() {
        val c = PipelineConfig.default()
        assertEquals(22050, c.sampleRate)
        assertEquals(setOf("voice", "piano", "bass-electric", "drums"), c.transcribers.keys)
        assertEquals("basic-pitch", c.transcribers.getValue("piano").type)
        assertEquals(35.0, c.transcribers.getValue("bass-electric").double("lowestHz"))
    }

    @Test
    fun badConfigurationsSayWhatIsWrong() {
        assertFailsWith<PipelineConfigException> { PipelineConfig.parse("no es json") }
        assertFailsWith<PipelineConfigException> { PipelineConfig.parse("""{"version": 2}""") }
        val noFusion = """{"version":1,"sampleRate":22050,"tuningHz":440,"separator":{"type":"s"},"detector":{"type":"d"},"transcribers":{}}"""
        assertFailsWith<PipelineConfigException> { PipelineConfig.parse(noFusion) }
    }

    @Test
    fun unknownStageTypesAreRejectedWhenBuilding() {
        val text = PipelineConfig::class.java.classLoader.getResourceAsStream("pipeline/song-default.json")!!
            .bufferedReader().readText().replace("\"grid\"", "\"inventado\"")
        assertFailsWith<PipelineConfigException> { PipelineFactory.create(PipelineConfig.parse(text)) }
    }

    @Test
    fun withoutTheNetworkThePianoUsesTheConfiguredFallback() {
        val noModel = PipelineFactory.create(providers = Providers(activationModel = null))
        val notes = noModel.transcribe(stems(tone, other = tone))
        assertEquals(listOf("Voz", "Piano"), notes.map { it.instrument.name })
    }

    @Test
    fun aStageCanBeReplacedFromTheRegistryAndTheConfig() {
        val registry = StageRegistry.builtIn()
        var called = 0
        registry.transcribers["fixed"] = { _, _, _ ->
            object : Transcriber {
                override fun transcribe(audio: FloatArray, instrument: Instrument, onProgress: (Float) -> Unit): List<DetectedNote> {
                    called++
                    return listOf(DetectedNote(0.0, 1.0, 60, 90))
                }
            }
        }
        val text = PipelineConfig::class.java.classLoader.getResourceAsStream("pipeline/song-default.json")!!
            .bufferedReader().readText().replace(
                "\"voice\": {\"type\": \"pyin\", \"lowestHz\": 65.0, \"highestHz\": 1050.0}", "\"voice\": {\"type\": \"fixed\"}",
            )
        val out = PipelineFactory.create(PipelineConfig.parse(text), registry = registry).transcribe(stems(tone))
        assertEquals(1, called)
        assertEquals(60, out.single().notes.single().midi)
    }

    @Test
    fun theFusionStageSeesEveryInstrument() {
        val registry = StageRegistry.builtIn()
        var seen = -1
        registry.fusions["count"] = { _ -> object : Fusion {
            override fun fuse(parts: List<StemNotes>): List<StemNotes> { seen = parts.size; return emptyList() }
        } }
        val text = PipelineConfig::class.java.classLoader.getResourceAsStream("pipeline/song-default.json")!!
            .bufferedReader().readText().replace("\"none\"", "\"count\"")
        val out = PipelineFactory.create(PipelineConfig.parse(text), registry = registry).transcribe(stems(tone))
        assertEquals(1, seen)
        assertTrue(out.isEmpty())
    }

    @Test
    fun tuningFromTheAppOverridesTheConfiguredOne() {
        assertEquals(442.0, PipelineConfig.default().withTuning(442.0).tuningHz)
    }

    @Test
    fun aPianoWithNotesOnBothSidesOfMiddleCIsWrittenOnTwoStaves() {
        val low = TestAudio.render(listOf(TestAudio.Tone(48.0, 0.2, 1.0)), 1.6)
        val high = TestAudio.render(listOf(TestAudio.Tone(76.0, 0.2, 1.0)), 1.6)
        val x = FloatArray(low.size) { low[it] + high[it] * 0.0f }
        val handsApart = FloatArray(rate * 4)
        low.copyInto(handsApart, 0)
        high.copyInto(handsApart, rate * 2)
        val silence = Wav.Audio(FloatArray(rate), rate)
        val parts = PipelineFactory.create(providers = Providers(activationModel = null))
            .transcribe(mapOf("vocals" to silence, "bass" to silence, "drums" to silence, "other" to Wav.Audio(handsApart, rate)))
        assertEquals(listOf("Piano (mano derecha)", "Piano (mano izquierda)"), parts.map { it.instrument.name })
        assertEquals(listOf(76), parts[0].notes.map { it.midi })
        assertEquals(listOf(48), parts[1].notes.map { it.midi })
        assertEquals(x.size, low.size)
    }
}
