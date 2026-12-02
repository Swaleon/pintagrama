package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.BeatGrid
import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.Quantizer
import com.pintagrama.core.audio.Wav
import com.pintagrama.core.model.StaffDisplay
import com.pintagrama.core.music.Tab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The path from an engine's guitar and bass notes to a score with tablature. */
class TabChainTest {
    private fun notes(vararg midis: Int) = midis.mapIndexed { i, m -> DetectedNote(1.0 + i * 0.5, 1.45 + i * 0.5, m, 90) }

    private class Fake(private val groups: List<GroupNotes>, private val beats: BeatGrid?) : MixTranscriber {
        override fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit) = MixResult(groups, beats)
    }

    @Test
    fun guitarAndBassPartsComeOutWithTablatureForEveryNote() {
        val engine = Fake(
            listOf(
                GroupNotes("clean_electric_guitar", notes(52, 55, 59, 64, 67, 71, 76, 79)),
                GroupNotes("electric_bass", notes(28, 33, 38, 40, 43, 45, 47, 48)),
                GroupNotes("acoustic_piano", notes(60, 62, 64, 65, 67, 69, 71, 72)),
            ),
            BeatGrid(List(40) { 1.0 + it * 0.5 }, 4, 1.0, 120.0),
        )
        val result = MixPipeline(MixConfig.default(), engine).transcribe(Wav.Audio(FloatArray(0), 22050))
        val score = Quantizer.fromStems(result.parts, QuantizeOptions(beats = result.beats))

        val withTab = score.parts.withIndex().filter { it.value.display != StaffDisplay.STAFF }
        assertEquals(2, withTab.size, "guitarra y bajo, no el piano: ${score.parts.map { it.name }}")
        for ((index, part) in withTab) {
            assertTrue(part.tuning.isNotEmpty(), "${part.name} sin afinación")
            val positions = Tab.assign(score, index)
            val heads = part.measures.sumOf { m -> m.events.filter { !it.isRest }.sumOf { it.notes.size } }
            assertEquals(heads, positions.size, "${part.name}: una posición por nota")
            positions.forEach { (key, pos) ->
                val note = part.measures[key.measure].events[key.event].notes[key.head]
                assertEquals(note.midi, Tab.midiAt(part, pos.string, pos.fret))
            }
        }
    }
}
