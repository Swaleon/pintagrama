package com.pintagrama.core.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PyinTest {
    private fun tones(vararg t: TestAudio.Tone, seconds: Double) = TestAudio.render(t.toList(), seconds)

    @Test
    fun aSustainedNoteIsTrackedWithinAFewCents() {
        val x = tones(TestAudio.Tone(69.0, 0.1, 1.0), seconds = 1.3)
        val frames = Pyin().track(x)
        val hz = TestAudio.medianHz(frames, 0.3, 1.0)
        assertTrue(TestAudio.centsOff(hz, 440.0) < 8.0, "A4 sonó a $hz Hz")
    }

    @Test
    fun lowMiddleAndHighNotesAreAllFound() {
        for (midi in listOf(43, 48, 60, 69, 76, 81)) {
            val x = tones(TestAudio.Tone(midi.toDouble(), 0.1, 0.9), seconds = 1.2)
            val hz = TestAudio.medianHz(Pyin().track(x), 0.3, 0.9)
            assertTrue(TestAudio.centsOff(hz, TestAudio.hz(midi.toDouble())) < 15.0, "MIDI $midi: $hz Hz")
        }
    }

    @Test
    fun silenceHasNoPitch() {
        val frames = Pyin().track(FloatArray(TestAudio.SR))
        assertTrue(frames.all { it.hz == 0.0 })
    }

    @Test
    fun theTuningReferenceMovesTheNoteNumbers() {
        // A tone at 442 Hz is exactly A4 when the reference is 442, and slightly sharp against 440.
        val x = tones(TestAudio.Tone(69.0, 0.1, 1.0, tuning = 442.0), seconds = 1.3)
        val at442 = NoteSegmenter.segment(Pyin(442.0).track(x), 442.0)
        assertEquals(69, at442.single().midi)
        val frames = Pyin(440.0).track(x)
        val hz = TestAudio.medianHz(frames, 0.3, 1.0)
        assertTrue(abs(hz - 442.0) < 2.0)
    }

    @Test
    fun aShortMelodyBecomesTheRightNotesAtTheRightTimes() {
        val x = tones(
            TestAudio.Tone(60.0, 0.10, 0.40),
            TestAudio.Tone(64.0, 0.60, 0.40),
            TestAudio.Tone(67.0, 1.10, 0.60),
            seconds = 2.0,
        )
        val notes = NoteSegmenter.segment(Pyin().track(x))
        assertEquals(listOf(60, 64, 67), notes.map { it.midi })
        assertEquals(0.10, notes[0].startSec, 0.05)
        assertEquals(0.60, notes[1].startSec, 0.05)
        assertEquals(1.10, notes[2].startSec, 0.05)
        assertEquals(0.40, notes[0].duration, 0.08)
        assertEquals(0.60, notes[2].duration, 0.08)
    }

    @Test
    fun legatoNotesWithoutAGapAreStillSeparated() {
        val x = tones(
            TestAudio.Tone(62.0, 0.1, 0.5),
            TestAudio.Tone(65.0, 0.6, 0.5),
            seconds = 1.4,
        )
        val notes = NoteSegmenter.segment(Pyin().track(x))
        assertEquals(listOf(62, 65), notes.map { it.midi })
        assertEquals(0.6, notes[1].startSec, 0.06)
    }

    @Test
    fun repeatedNotesAreSplitByTheirAttacks() {
        // Same pitch three times with a dip in loudness in between (no silence).
        val x = tones(
            TestAudio.Tone(69.0, 0.10, 0.30, sustain = 0.25),
            TestAudio.Tone(69.0, 0.40, 0.30, sustain = 0.25),
            TestAudio.Tone(69.0, 0.70, 0.30, sustain = 0.25),
            seconds = 1.3,
        )
        val notes = NoteSegmenter.segment(Pyin().track(x))
        assertEquals(3, notes.size, "notas: ${notes.map { it.startSec }}")
        assertTrue(notes.all { it.midi == 69 })
    }

    @Test
    fun vibratoDoesNotChopANoteInPieces() {
        val x = tones(TestAudio.Tone(69.0, 0.1, 1.5, vibratoCents = 35.0), seconds = 1.8)
        val notes = NoteSegmenter.segment(Pyin().track(x))
        assertEquals(1, notes.size, "notas: ${notes.map { "${it.midi}@${it.startSec}" }}")
        assertEquals(69, notes[0].midi)
        assertEquals(1.5, notes[0].duration, 0.15)
    }

    @Test
    fun aNoteSurvivesBackgroundNoise() {
        val x = TestAudio.render(listOf(TestAudio.Tone(64.0, 0.2, 0.9, amplitude = 0.4)), 1.4, noise = 0.03)
        val notes = NoteSegmenter.segment(Pyin().track(x))
        assertTrue(notes.any { it.midi == 64 && it.duration > 0.6 }, "notas: ${notes.map { "${it.midi}@${it.startSec}+${it.duration}" }}")
        assertTrue(notes.none { it.duration < 0.07 })
    }

    @Test
    fun loudnessBecomesVelocity() {
        val x = tones(
            TestAudio.Tone(60.0, 0.1, 0.5, amplitude = 0.5),
            TestAudio.Tone(62.0, 0.8, 0.5, amplitude = 0.1),
            seconds = 1.6,
        )
        val notes = NoteSegmenter.segment(Pyin().track(x))
        assertEquals(2, notes.size)
        assertTrue(notes[0].velocity > notes[1].velocity + 15, "velocidades: ${notes.map { it.velocity }}")
    }

    @Test
    fun resamplingKeepsThePitchAndRemovesWhatCannotSurvive() {
        fun sine(hz: Double, sr: Int, seconds: Double) = FloatArray((sr * seconds).toInt()) { sin(2 * PI * hz * it / sr).toFloat() }
        val down = Resampler.resample(sine(1000.0, 44100, 1.0), 44100, 22050)
        assertTrue(abs(down.size - 22050) <= 2)
        assertTrue(TestAudio.peak(down.copyOfRange(2000, 20000)) in 0.9f..1.1f)
        var crossings = 0
        for (i in 2001 until 20001) if (down[i - 1] < 0 && down[i] >= 0) crossings++
        assertEquals(1000.0 * 18000 / 22050, crossings.toDouble(), 3.0)
        // 15 kHz is above the new Nyquist (11.025 kHz): it must not come back as an alias.
        val alias = Resampler.resample(sine(15000.0, 44100, 1.0), 44100, 22050)
        assertTrue(TestAudio.peak(alias.copyOfRange(2000, 20000)) < 0.1f)
        val up = Resampler.resample(sine(440.0, 11025, 1.0), 11025, 22050)
        assertTrue(abs(up.size - 22050) <= 2)
        assertEquals(1.0f, TestAudio.peak(up.copyOfRange(1000, 20000)), 0.05f)
    }

    @Test
    fun stereoIsMixedDownByAveraging() {
        val mono = Resampler.toMono(floatArrayOf(1f, 0f, 0.5f, 0.5f, -1f, 1f), 2)
        assertEquals(listOf(0.5f, 0.5f, 0f), mono.toList())
    }
}
