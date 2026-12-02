package com.pintagrama.core.audio

import com.pintagrama.core.model.NoteType
import com.pintagrama.core.music.Timeline
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EndToEndTest {
    /** Plays [notes] (midi, beats) one after another at [bpm], each a little shorter than written (a human touch). */
    private fun audio(bpm: Int, vararg notes: Pair<Int, Double>): Pair<FloatArray, Double> {
        val beat = 60.0 / bpm
        var t = 0.3
        val tones = notes.map { (midi, beats) ->
            TestAudio.Tone(midi.toDouble(), t, beats * beat - 0.05, amplitude = 0.4).also { t += beats * beat }
        }
        return TestAudio.render(tones, t + 0.5) to beat
    }

    @Test
    fun aSungMelodyBecomesTheScoreThatWasPlayed() {
        // One full 4/4 measure (1 + 1 + 1/2 + 1/2 + 1 beats), then a half note that starts the next one.
        val (x, _) = audio(100, 60 to 1.0, 62 to 1.0, 64 to 0.5, 65 to 0.5, 67 to 1.0, 69 to 2.0)
        val score = Quantizer.toScore(Transcription.monophonic(x), QuantizeOptions(bpm = 100))
        val first = Timeline.events(score.parts[0].measures[0], score.time.measureTicks).filter { !it.isRest }
        assertEquals(listOf(60, 62, 64, 65, 67), first.map { it.notes[0].midi })
        assertEquals(
            listOf(NoteType.QUARTER, NoteType.QUARTER, NoteType.EIGHTH, NoteType.EIGHTH, NoteType.QUARTER),
            first.map { it.type },
        )
        val second = Timeline.events(score.parts[0].measures[1], score.time.measureTicks).filter { !it.isRest }
        assertEquals(69, second[0].notes[0].midi)
        assertEquals(NoteType.HALF, second[0].type)
        assertEquals(100, score.tempo)
    }
    @Test
    fun theTempoCanBeLeftForTheAppToFind() {
        val (x, _) = audio(90, 60 to 1.0, 64 to 1.0, 67 to 1.0, 64 to 1.0, 60 to 1.0, 64 to 1.0, 67 to 1.0, 72 to 1.0, 67 to 1.0, 64 to 1.0)
        val score = Quantizer.toScore(Transcription.monophonic(x), QuantizeOptions())
        assertTrue(abs(score.tempo - 90) <= 4, "tempo ${score.tempo}")
        val pitches = score.parts[0].measures.flatMap { Timeline.events(it, score.time.measureTicks) }
            .filter { !it.isRest }.map { it.notes[0].midi }
        assertEquals(listOf(60, 64, 67, 64, 60, 64, 67, 72, 67, 64), pitches)
    }

    @Test
    fun aDetunedInstrumentIsFollowedWhenTheReferenceIsGiven() {
        val beat = 0.6
        val tones = listOf(
            TestAudio.Tone(60.0, 0.3, beat - 0.05, tuning = 442.0),
            TestAudio.Tone(64.0, 0.3 + beat, beat - 0.05, tuning = 442.0),
            TestAudio.Tone(67.0, 0.3 + 2 * beat, beat - 0.05, tuning = 442.0),
        )
        val x = TestAudio.render(tones, 2.5)
        val notes = Transcription.monophonic(x, tuningHz = 442.0)
        assertEquals(listOf(60, 64, 67), notes.map { it.midi })
    }
}
