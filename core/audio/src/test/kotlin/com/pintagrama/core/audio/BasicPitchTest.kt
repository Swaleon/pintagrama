package com.pintagrama.core.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BasicPitchTest {
    /** Raw outputs of the real network for the 5 s signal built in make_bp_fixture.py, one entry per window. */
    private class ReplayModel(resource: String) : ActivationModel {
        val windows: List<ModelOutput>
        private var next = 0

        init {
            val bytes = BasicPitchTest::class.java.getResourceAsStream(resource)!!.readBytes()
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val n = b.int
            val frames = b.int
            val pitches = b.int
            fun read() = Array(frames) { FloatArray(pitches) { (b.get().toInt() and 0xFF) / 255f } }
            windows = List(n) { ModelOutput(read(), read()) }
        }

        override fun run(window: FloatArray): ModelOutput = windows[next++]
    }

    // --------------------------------------------------------- real network output

    @Test
    fun realNetworkOutputBecomesTheNotesThatWereSynthesised() {
        val model = ReplayModel("/bp_fixture.bin")
        val notes = BasicPitch.transcribe(FloatArray(110250), model)
        fun near(midi: Int, start: Double, dur: Double) = notes.any {
            it.midi == midi && abs(it.startSec - start) < 0.1 && abs(it.duration - dur) < 0.2
        }
        assertTrue(near(57, 0.20, 1.00), "A3: ${describe(notes)}")
        assertTrue(near(60, 1.50, 1.20), "C4: ${describe(notes)}")
        assertTrue(near(64, 1.50, 1.20), "E4: ${describe(notes)}")
        assertTrue(near(67, 1.50, 1.20), "G4: ${describe(notes)}")
        assertEquals(3, notes.count { it.midi == 69 }, "A4 x3: ${describe(notes)}")
        listOf(3.0, 3.5, 4.0).forEach { s -> assertTrue(near(69, s, 0.25), "A4 en $s: ${describe(notes)}") }
        // No invented notes of any length: every detected note belongs to the written music.
        assertTrue(notes.all { it.midi in setOf(57, 60, 64, 67, 69) }, describe(notes))
    }

    @Test
    fun windowsAreStitchedWithoutGapsOrRepeatsAcrossTheirBoundaries() {
        val model = ReplayModel("/bp_fixture.bin")
        val a = BasicPitch.activations(FloatArray(110250), model)
        assertEquals(0.0, a.frameTimes.first(), 1e-9)
        assertTrue(a.frameTimes.toList().zipWithNext().all { (x, y) -> y > x })
        val steps = a.frameTimes.toList().zipWithNext().map { (x, y) -> y - x }
        // Frames are 256 samples apart, with at most a small jump where one window hands over to the next.
        assertTrue(steps.all { it < BasicPitch.FRAME_SECONDS * 1.35 }, "pasos: ${steps.max()}")
        assertTrue(a.frameTimes.last() < 5.0 && a.frameTimes.last() > 4.9)
    }

    // ------------------------------------------------------------ note creation

    private fun matrix(frames: Int) = Array(frames) { FloatArray(BasicPitch.N_PITCHES) }

    private fun activations(note: Array<FloatArray>, onset: Array<FloatArray>) = BasicPitch.Activations(
        DoubleArray(note.size) { it * BasicPitch.FRAME_SECONDS }, note, onset,
    )

    private fun hold(note: Array<FloatArray>, pitch: Int, from: Int, to: Int, level: Float = 0.8f) {
        for (t in from until to) note[t][pitch] = level
    }

    @Test
    fun anOnsetFollowedByActiveFramesMakesANote() {
        val note = matrix(300)
        val onset = matrix(300)
        hold(note, 39, 50, 150)                       // MIDI 60
        onset[50][39] = 0.9f
        val result = BasicPitch.notes(activations(note, onset))
        assertEquals(1, result.size)
        assertEquals(60, result[0].midi)
        assertEquals(50 * BasicPitch.FRAME_SECONDS, result[0].startSec, 1e-6)
        assertEquals(100 * BasicPitch.FRAME_SECONDS, result[0].duration, 0.02)
        assertTrue(result[0].velocity in 90..110)
    }

    @Test
    fun aShortDipDoesNotEndTheNoteButALongOneDoes() {
        val note = matrix(400)
        val onset = matrix(400)
        hold(note, 40, 20, 100)
        hold(note, 40, 105, 160)                      // 5 quiet frames: bridged (tolerance is 11)
        onset[20][40] = 0.9f
        hold(note, 45, 20, 60)
        hold(note, 45, 90, 150)                       // 30 quiet frames: two separate notes
        onset[20][45] = 0.9f
        onset[90][45] = 0.9f
        val result = BasicPitch.notes(activations(note, onset))
        assertEquals(1, result.count { it.midi == 61 })
        assertEquals(2, result.count { it.midi == 66 })
        assertEquals(140 * BasicPitch.FRAME_SECONDS, result.first { it.midi == 61 }.duration, 0.03)
    }

    @Test
    fun tooShortNotesAreDropped() {
        val note = matrix(200)
        val onset = matrix(200)
        hold(note, 30, 40, 44)
        onset[40][30] = 0.9f
        assertTrue(BasicPitch.notes(activations(note, onset)).isEmpty())
    }

    @Test
    fun activeKeysWithoutAnOnsetAreStillFoundByTheMelodiaStep() {
        val note = matrix(300)
        val onset = matrix(300)
        hold(note, 50, 100, 220)
        val withMelodia = BasicPitch.notes(activations(note, onset))
        assertEquals(1, withMelodia.size)
        assertEquals(71, withMelodia[0].midi)
        assertEquals(100 * BasicPitch.FRAME_SECONDS, withMelodia[0].startSec, 0.03)
        assertTrue(BasicPitch.notes(activations(note, onset), BasicPitch.Params(melodia = false)).isEmpty())
    }

    @Test
    fun chordsComeOutAsSimultaneousNotes() {
        val note = matrix(300)
        val onset = matrix(300)
        listOf(39, 43, 46).forEach { p -> hold(note, p, 30, 130); onset[30][p] = 0.9f }
        val result = BasicPitch.notes(activations(note, onset))
        assertEquals(listOf(60, 64, 67), result.map { it.midi })
        assertEquals(1, result.map { it.startSec }.distinct().size)
    }

    @Test
    fun aNoteClaimsTheNeighbouringKeysSoSpillOverDoesNotCreateGhosts() {
        val note = matrix(300)
        val onset = matrix(300)
        hold(note, 40, 30, 130, 0.9f)
        hold(note, 41, 30, 130, 0.5f)                 // leakage onto the next key
        onset[30][40] = 0.95f
        val result = BasicPitch.notes(activations(note, onset))
        assertEquals(listOf(61), result.map { it.midi })
    }

    @Test
    fun weakOvertonesOfALouderNoteAreRemovedButRealOctavesStay() {
        fun note(midi: Int, start: Double, dur: Double, v: Int) = DetectedNote(start, start + dur, midi, v)
        val low = note(60, 0.0, 1.0, 100)
        // A soft C5 an octave above during the whole note is an overtone...
        assertEquals(listOf(60), BasicPitch.removeOvertones(listOf(low, note(72, 0.0, 1.0, 40))).map { it.midi })
        // ...but an octave played as loud as the note below is music.
        assertEquals(listOf(60, 72), BasicPitch.removeOvertones(listOf(low, note(72, 0.0, 1.0, 95))).map { it.midi })
        // A soft note at a non-harmonic distance stays, and so does a soft octave that only overlaps briefly.
        assertEquals(2, BasicPitch.removeOvertones(listOf(low, note(65, 0.0, 1.0, 40))).size)
        assertEquals(2, BasicPitch.removeOvertones(listOf(low, note(72, 0.9, 1.0, 40))).size)
        // Overtones are never removed because of a higher note.
        assertEquals(2, BasicPitch.removeOvertones(listOf(note(72, 0.0, 1.0, 100), note(60, 0.0, 1.0, 40))).size)
    }

    // ------------------------------------------------------------------ windows

    @Test
    fun theNumberOfWindowsMatchesWhatTheModelWillBeAskedFor() {
        assertEquals(1, BasicPitch.windowCount(1000))
        assertEquals(4, BasicPitch.windowCount(110250))
        var calls = 0
        BasicPitch.activations(FloatArray(110250), { calls++; ModelOutput(Array(172) { FloatArray(88) }, Array(172) { FloatArray(88) }) })
        assertEquals(4, calls)
    }

    @Test
    fun timesFollowTheAudioAcrossWindowsWithAModelThatListens() {
        // A stand-in network: key 39 is active in every frame whose audio is loud. The tone lasts 1.0 .. 3.6 s.
        val rate = BasicPitch.SAMPLE_RATE
        val audio = FloatArray(5 * rate) { i -> if (i in rate..(3.6 * rate).toInt()) 0.5f else 0f }
        val listener = ActivationModel { w ->
            val note = Array(172) { FloatArray(88) }
            val onset = Array(172) { FloatArray(88) }
            for (j in 0 until 172) {
                val a = j * 256
                val loud = a + 256 <= w.size && (a until a + 256).all { abs(w[it]) > 0.1f }
                if (loud) note[j][39] = 0.9f
                if (loud && j > 0 && !((j - 1) * 256 until j * 256).all { abs(w[it]) > 0.1f }) onset[j][39] = 0.9f
            }
            ModelOutput(note, onset)
        }
        val notes = BasicPitch.transcribe(audio, listener)
        val n = notes.single { it.midi == 60 }
        assertEquals(1.0, n.startSec, 0.03)
        assertEquals(3.6, n.endSec, 0.06)
    }

    private fun describe(notes: List<DetectedNote>) =
        notes.joinToString { "%d@%.2f+%.2f(v%d)".format(it.midi, it.startSec, it.duration, it.velocity) }
}
