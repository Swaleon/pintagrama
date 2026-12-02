package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.model.Clef
import com.pintagrama.core.music.Instruments
import kotlin.test.Test
import kotlin.test.assertEquals

class StaffSplitterTest {
    private val piano = Instruments.byId("piano")!!
    private fun n(midi: Int, t: Double) = DetectedNote(t, t + 0.3, midi, 80)

    @Test
    fun aPianoWithNotesOnBothSidesGetsTwoStaves() {
        val parts = StaffSplitter.split(listOf(StemNotes(piano, listOf(n(72, 0.0), n(48, 0.5), n(60, 1.0), n(36, 1.5)))), mapOf("piano" to 60))
        assertEquals(listOf("piano", "piano-left"), parts.map { it.instrument.id })
        assertEquals(listOf(72, 60), parts[0].notes.map { it.midi })
        assertEquals(listOf(48, 36), parts[1].notes.map { it.midi })
        assertEquals(listOf(Clef.TREBLE, Clef.BASS), parts.map { it.instrument.clef })
    }

    @Test
    fun oneSidedPartsAndOtherInstrumentsAreLeftAlone() {
        val onlyHigh = StemNotes(piano, listOf(n(72, 0.0), n(76, 0.5)))
        val flute = StemNotes(Instruments.byId("flute")!!, listOf(n(48, 0.0), n(72, 0.5)))
        val out = StaffSplitter.split(listOf(onlyHigh, flute), mapOf("piano" to 60))
        assertEquals(listOf(onlyHigh, flute), out)
    }

    @Test
    fun withoutAConfiguredSplitNothingChanges() {
        val both = StemNotes(piano, listOf(n(72, 0.0), n(48, 0.5)))
        assertEquals(listOf(both), StaffSplitter.split(listOf(both), emptyMap()))
    }
}
