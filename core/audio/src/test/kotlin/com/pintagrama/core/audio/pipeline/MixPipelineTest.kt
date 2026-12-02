package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.BeatGrid
import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.DrumTranscriber
import com.pintagrama.core.audio.Wav
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MixPipelineTest {
    private val audio = Wav.Audio(FloatArray(100), 22050)

    private fun n(start: Double, midi: Int) = DetectedNote(start, start + 0.2, midi, 90)

    private class Fake(private val groups: List<GroupNotes>, private val beats: BeatGrid? = null) : MixTranscriber {
        override fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit) = MixResult(groups, beats)
    }

    private fun run(vararg groups: GroupNotes) = MixPipeline(MixConfig.default(), Fake(groups.toList())).transcribe(audio).parts

    @Test
    fun theShippedConfigurationParsesAndMapsEveryGroupToAKnownInstrument() {
        val c = MixConfig.default()
        assertEquals("muscriptor-small", c.engine.string("name"))
        c.groups.values.forEach { InstrumentCatalog.resolve(it) }                // throws on an unknown id
        assertEquals(36, c.drumPitches[35])
    }

    @Test
    fun groupsBecomeInstrumentsAndSeveralGroupsOfOneInstrumentAreMerged() {
        val parts = run(
            GroupNotes("string_ensemble", listOf(n(2.0, 60), n(3.0, 62), n(4.0, 64))),
            GroupNotes("synth_strings", listOf(n(1.0, 48), n(5.0, 50), n(6.0, 52))),
            GroupNotes("electric_bass", listOf(n(0.0, 40), n(1.0, 43), n(2.0, 45))),
        )
        assertEquals(listOf("string-ensemble", "bass-electric"), parts.map { it.instrument.id })
        assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), parts[0].notes.map { it.startSec })
    }

    @Test
    fun aPianoWithNotesOnBothSidesOfMiddleCIsWrittenOnAGrandStaff() {
        val parts = run(GroupNotes("acoustic_piano", listOf(n(1.0, 72), n(2.0, 48), n(3.0, 60), n(4.0, 36))))
        assertEquals(listOf("piano", "piano-left"), parts.map { it.instrument.id })
        assertEquals(listOf(72, 60), parts[0].notes.map { it.midi })
        assertEquals(listOf(48, 36), parts[1].notes.map { it.midi })
    }

    @Test
    fun theGroupsOfTheEngineSoundLikeTheirInstruments() {
        val c = MixConfig.default()
        val programs = c.groups.mapValues { (_, id) -> InstrumentCatalog.resolve(id).program }
        assertEquals(30, programs["distorted_electric_guitar"])      // distortion guitar, not a clean one
        assertEquals(4, programs["electric_piano"])
        assertEquals(48, programs["string_ensemble"])
        assertEquals(61, programs["brass_section"])
        assertEquals(80, programs["synth_lead"])
        assertEquals(47, programs["timpani"])
        assertEquals(128, programs["drums"])                            // the drum kit, not a pitched sound
    }

    @Test
    fun theBeatsComeThroughAndTheMeasuredOnsetDelayIsRemoved() {
        val grid = BeatGrid(listOf(0.0, 0.5, 1.0, 1.5), 4, 0.0, 120.0, onsetDelay = 0.04)
        val result = MixPipeline(MixConfig.default(), Fake(listOf(GroupNotes("flutes", listOf(n(1.0, 72), n(1.5, 74), n(2.0, 76)))), grid))
            .transcribe(audio)
        assertEquals(grid, result.beats)
        assertEquals(listOf(0.96, 1.46, 1.96), result.parts.single().notes.map { it.startSec }.map { Math.round(it * 100) / 100.0 })
    }

    @Test
    fun unmappedGroupsAndTooFewNotesAreDropped() {
        val parts = run(
            GroupNotes("orchestra_hit", listOf(n(0.0, 60), n(1.0, 60), n(2.0, 60))),
            GroupNotes("voice", listOf(n(0.0, 60), n(1.0, 62))),
            GroupNotes("flutes", listOf(n(0.0, 72), n(1.0, 74), n(2.0, 76))),
        )
        assertEquals(listOf("flute"), parts.map { it.instrument.id })
    }

    @Test
    fun drumNotesLandOnTheThreeLinesOfTheDrumStaff() {
        val parts = run(GroupNotes("drums", listOf(n(0.0, 35), n(0.5, 38), n(1.0, 42), n(1.5, 46), n(2.0, 99))))
        val drums = parts.single()
        assertEquals(false, drums.pitched)
        assertEquals(DrumTranscriber.INSTRUMENT.id, drums.instrument.id)
        assertEquals(listOf(36, 40, 43, 43, 43), drums.notes.map { it.midi })
    }

    @Test
    fun brokenConfigurationsSayWhatIsWrong() {
        assertFailsWith<PipelineConfigException> { MixConfig.parse("no es json") }
        assertFailsWith<PipelineConfigException> { MixConfig.parse("{}") }
        val bad = """{"uploadRate":22050,"engine":{"type":"service"},"groups":{},"drumPitches":{"x":1},"drumDefault":43,"minNotes":1}"""
        assertFailsWith<PipelineConfigException> { MixConfig.parse(bad) }
    }

    @Test
    fun anUnknownInstrumentIdInTheConfigIsReportedWhenTranscribing() {
        val config = MixConfig.parse(
            """{"uploadRate":22050,"engine":{"type":"service"},"groups":{"x":"inventado"},"drumPitches":{},"drumDefault":43,"minNotes":1}""",
        )
        assertFailsWith<PipelineConfigException> {
            MixPipeline(config, Fake(listOf(GroupNotes("x", listOf(n(0.0, 60)))))).transcribe(audio).parts
        }
    }
}
