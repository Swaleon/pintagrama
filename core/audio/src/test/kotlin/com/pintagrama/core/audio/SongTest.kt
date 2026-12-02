package com.pintagrama.core.audio

import com.pintagrama.core.model.Clef
import com.pintagrama.core.music.Timeline
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SongTest {
    private val rate = Pyin.SAMPLE_RATE

    // ------------------------------------------------------------------ drums

    /** Synthetic drum hits: a kick is a low decaying sine, a snare is a noise burst, a hat is bright short noise. */
    private fun drumTrack(vararg hits: Pair<Double, Char>, seconds: Double = 4.0): FloatArray {
        val x = FloatArray((seconds * rate).toInt())
        val rnd = Random(5)
        for ((time, kind) in hits) {
            val start = (time * rate).toInt()
            val length = when (kind) { 'k' -> 0.25; 's' -> 0.18; else -> 0.06 }
            var prev = 0.0
            for (i in 0 until (length * rate).toInt()) {
                val idx = start + i
                if (idx >= x.size) break
                val t = i.toDouble() / rate
                x[idx] += when (kind) {
                    'k' -> (0.8 * exp(-t * 16) * sin(2 * PI * 58 * t)).toFloat()
                    's' -> (0.5 * exp(-t * 22) * rnd.nextGaussian()).toFloat()
                    else -> {
                        val n = rnd.nextGaussian()
                        val bright = n - prev                                 // high-passed noise
                        prev = n
                        (0.25 * exp(-t * 60) * bright).toFloat()
                    }
                }
            }
        }
        return x
    }

    @Test
    fun drumHitsAreFoundAndToldApart() {
        val track = drumTrack(0.5 to 'k', 1.0 to 'h', 1.5 to 's', 2.0 to 'k', 2.5 to 'h', 3.0 to 's')
        val hits = DrumTranscriber.transcribe(track)
        assertEquals(6, hits.size, "golpes: ${hits.map { "%.2f:%d".format(it.startSec, it.midi) }}")
        listOf(0.5, 1.0, 1.5, 2.0, 2.5, 3.0).zip(hits).forEach { (t, h) -> assertTrue(abs(h.startSec - t) < 0.03, "esperado $t, hubo ${h.startSec}") }
        assertEquals(
            listOf(DrumTranscriber.KICK, DrumTranscriber.HAT, DrumTranscriber.SNARE, DrumTranscriber.KICK, DrumTranscriber.HAT, DrumTranscriber.SNARE),
            hits.map { it.midi },
        )
    }

    @Test
    fun silenceHasNoDrumHits() {
        assertTrue(DrumTranscriber.transcribe(FloatArray(rate * 2)).isEmpty())
        assertTrue(DrumTranscriber.transcribe(FloatArray(100)).isEmpty())
    }

    @Test
    fun hitsCloserThanAFewMillisecondsCountOnce() {
        val track = drumTrack(0.5 to 's', 0.53 to 's', seconds = 2.0)
        assertEquals(1, DrumTranscriber.transcribe(track).size)
    }

    // ------------------------------------------------------------------- bass

    @Test
    fun theLowestBassNotesAreFoundOnceTheRangeReachesThem() {
        val tones = listOf(
            TestAudio.Tone(28.0, 0.2, 0.7),      // E1, 41 Hz: below the default search range
            TestAudio.Tone(33.0, 1.0, 0.7),      // A1
            TestAudio.Tone(38.0, 1.8, 0.7),      // D2
        )
        val x = TestAudio.render(tones, 2.8)
        val low = Transcription.monophonic(x, lowestHz = 35.0, highestHz = 400.0)
        assertEquals(listOf(28, 33, 38), low.map { it.midi }, "notas: ${low.map { "${it.midi}@${it.startSec}" }}")
    }

    // ------------------------------------------------------------------- song

    private fun audio(samples: FloatArray) = Wav.Audio(samples, rate)

    @Test
    fun aSongBecomesOneStaffPerInstrumentInTheSameMeasures() {
        val beat = 0.6                                              // 100 bpm
        fun at(b: Double) = 0.3 + b * beat
        val vocals = TestAudio.render(
            listOf(
                TestAudio.Tone(69.0, at(0.0), beat - 0.05), TestAudio.Tone(71.0, at(1.0), beat - 0.05),
                TestAudio.Tone(72.0, at(2.0), beat - 0.05), TestAudio.Tone(71.0, at(3.0), beat - 0.05),
                TestAudio.Tone(69.0, at(4.0), 2 * beat - 0.05),
            ),
            at(7.0),
        )
        val bass = TestAudio.render(
            listOf(
                TestAudio.Tone(33.0, at(0.0), 2 * beat - 0.05), TestAudio.Tone(38.0, at(2.0), 2 * beat - 0.05),
                TestAudio.Tone(33.0, at(4.0), 2 * beat - 0.05),
            ),
            at(7.0),
        )
        val drums = drumTrack(*(0 until 6).map { at(it.toDouble()) to (if (it % 2 == 0) 'k' else 's') }.toTypedArray(), seconds = at(7.0))
        val other = FloatArray((at(7.0) * rate).toInt())

        val stems = SongTranscription.transcribe(
            mapOf("vocals" to audio(vocals), "bass" to audio(bass), "drums" to audio(drums), "other" to audio(other)),
            polyphonicModel = null,
        )
        assertEquals(listOf("Voz", "Bajo eléctrico", "Batería"), stems.map { it.instrument.name })

        val score = Quantizer.fromStems(stems, QuantizeOptions(bpm = 100, title = "Canción"))
        assertEquals(3, score.parts.size)
        assertTrue(score.parts.all { it.measures.size == score.measureCount })
        assertEquals(100, score.tempo)
        assertEquals(Clef.BASS, score.parts[1].clef)
        assertEquals(Clef.PERCUSSION, score.parts[2].clef)

        fun pitches(part: Int) = score.parts[part].measures.flatMap { Timeline.events(it, score.time.measureTicks) }
            .filter { !it.isRest }.map { it.notes[0].midi }
        assertEquals(listOf(69, 71, 72, 71, 69), pitches(0))
        assertEquals(listOf(33, 38, 33), pitches(1).let { l -> l.filterIndexed { i, v -> i == 0 || v != l[i - 1] } })
        val drumNotes = pitches(2)
        assertEquals(6, drumNotes.size, "batería: $drumNotes")
        assertEquals(listOf(DrumTranscriber.KICK, DrumTranscriber.SNARE), drumNotes.take(2))
    }

    @Test
    fun silentStemsAreLeftOutInsteadOfWritingEmptyStaves() {
        val silence = Wav.Audio(FloatArray(rate * 2), rate)
        val tone = Wav.Audio(TestAudio.render(listOf(TestAudio.Tone(64.0, 0.2, 1.0)), 1.6), rate)
        val stems = SongTranscription.transcribe(
            mapOf("vocals" to tone, "bass" to silence, "drums" to silence, "other" to silence), null,
        )
        assertEquals(listOf("Voz"), stems.map { it.instrument.name })
    }

    @Test
    fun theStemsOfADifferentSampleRateAreBroughtToTheWorkingRate() {
        val high = 44100
        val x = FloatArray(high * 2) { (0.4 * sin(2 * PI * 440 * it / high)).toFloat() }
        val silence = Wav.Audio(FloatArray(high), high)
        val stems = SongTranscription.transcribe(
            mapOf("vocals" to Wav.Audio(x, high), "bass" to silence, "drums" to silence, "other" to silence), null,
        )
        val note = stems.single().notes.single()
        assertEquals(69, note.midi)
        assertTrue(abs(note.duration - 2.0) < 0.2)
    }

    @Test
    fun progressGoesFromZeroToOneInOrder() {
        val tone = Wav.Audio(TestAudio.render(listOf(TestAudio.Tone(64.0, 0.2, 1.0)), 1.6), rate)
        val silence = Wav.Audio(FloatArray(rate), rate)
        val seen = ArrayList<Float>()
        SongTranscription.transcribe(
            mapOf("vocals" to tone, "bass" to silence, "drums" to silence, "other" to silence), null,
        ) { p, _ -> seen += p }
        assertEquals(0f, seen.first())
        assertEquals(1f, seen.last())
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a - 1e-6f })
    }

    // ----------------------------------------------------------- multi-stem rhythm

    @Test
    fun everyStaffGetsTheSameTempoAndPulse() {
        fun n(midi: Int, beat: Double, beats: Double) = DetectedNote(1.0 + beat * 0.5, 1.0 + (beat + beats) * 0.5, midi, 90)
        val a = StemNotes(com.pintagrama.core.music.Instruments.byId("flute")!!, listOf(n(72, 0.0, 1.0), n(74, 1.0, 1.0), n(76, 2.0, 2.0)))
        val b = StemNotes(com.pintagrama.core.music.Instruments.byId("cello")!!, listOf(n(48, 0.0, 2.0), n(43, 2.0, 2.0), n(48, 4.0, 4.0)))
        val s = Quantizer.fromStems(listOf(a, b), QuantizeOptions(bpm = 120))
        assertEquals(2, s.parts.size)
        assertEquals(2, s.measureCount)                              // the longer stem decides
        assertTrue(s.parts.all { it.measures.size == 2 })
        val flute = Timeline.events(s.parts[0].measures[0], s.time.measureTicks).filter { !it.isRest }
        assertEquals(listOf(72, 74, 76), flute.map { it.notes[0].midi })
        // The flute is silent in the second measure; the cello plays on.
        assertTrue(Timeline.events(s.parts[0].measures[1], s.time.measureTicks).all { it.isRest })
        assertTrue(Timeline.events(s.parts[1].measures[1], s.time.measureTicks).any { !it.isRest })
    }

    @Test
    fun percussionDoesNotChangeTheKey() {
        fun n(midi: Int, i: Int) = DetectedNote(i * 0.5, i * 0.5 + 0.4, midi, 90)
        val tune = (0 until 8).map { n(listOf(67, 69, 71, 72, 74, 72, 71, 67)[it], it) }          // G major, F# never used here
        val g = StemNotes(com.pintagrama.core.music.Instruments.byId("piano")!!, tune + (0 until 4).map { n(66, it + 8) })
        val withDrums = Quantizer.fromStems(
            listOf(g, StemNotes(DrumTranscriber.INSTRUMENT, (0 until 40).map { n(DrumTranscriber.HAT, it) }, pitched = false)),
            QuantizeOptions(bpm = 120),
        )
        val without = Quantizer.fromStems(listOf(g), QuantizeOptions(bpm = 120))
        assertEquals(without.fifths, withDrums.fifths)
    }
}
