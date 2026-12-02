package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DrumTranscriber
import com.pintagrama.core.audio.Pyin
import com.pintagrama.core.audio.Wav
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class DrumPiecesTest {
    private val rate = Pyin.SAMPLE_RATE

    /** A decaying low sine at each of [times]. */
    private fun thumps(vararg times: Double, seconds: Double = 3.0, hz: Double = 58.0): FloatArray {
        val x = FloatArray((seconds * rate).toInt())
        for (time in times) for (i in 0 until (0.25 * rate).toInt()) {
            val idx = (time * rate).toInt() + i
            if (idx < x.size) x[idx] += (0.8 * exp(-i.toDouble() / rate * 16) * sin(2 * PI * hz * i / rate)).toFloat()
        }
        return x
    }

    private fun noiseBursts(vararg times: Double, seconds: Double = 3.0): FloatArray {
        val x = FloatArray((seconds * rate).toInt())
        val rnd = Random(3)
        for (time in times) for (i in 0 until (0.1 * rate).toInt()) {
            val idx = (time * rate).toInt() + i
            if (idx < x.size) x[idx] += (0.5 * exp(-i.toDouble() / rate * 25) * rnd.nextGaussian()).toFloat()
        }
        return x
    }

    private fun audio(x: FloatArray) = Wav.Audio(x, rate)
    private val silence get() = Wav.Audio(FloatArray(rate), rate)

    @Test
    fun aPieceStemIsWrittenAsTheNoteTheConfigurationGivesIt() {
        val notes = DrumTranscriber.transcribePiece(thumps(0.5, 1.5), midi = 99)
        assertEquals(listOf(99, 99), notes.map { it.midi })
    }

    @Test
    fun wholeStemTranscriptionIsUnchanged() {
        val notes = DrumTranscriber.transcribe(thumps(0.5, 1.5))
        assertEquals(listOf(DrumTranscriber.KICK, DrumTranscriber.KICK), notes.map { it.midi })
    }

    @Test
    fun theDrumPieceTranscriberMergesPiecesInTimeOrder() {
        val t = DrumPieceTranscriber(mapOf("kick" to 36, "snare" to 40))
        val notes = t.transcribeGroup(mapOf("kick" to thumps(0.5, 2.0), "snare" to noiseBursts(1.2), "unknown" to thumps(0.3)), DrumTranscriber.INSTRUMENT)
        assertEquals(listOf(36, 40, 36), notes.map { it.midi })
    }

    @Test
    fun theDefaultConfigurationUsesPieceStemsWhenTheyArrive() {
        val pipeline = PipelineFactory.create()
        val base = mapOf("vocals" to silence, "bass" to silence, "other" to silence)
        val whole = pipeline.transcribe(base + ("drums" to audio(noiseBursts(0.5, 1.5))))
        val pieces = pipeline.transcribe(
            base + mapOf("drums" to audio(noiseBursts(0.5, 1.5)), "drums_kick" to audio(thumps(0.5)), "drums_cymbals" to audio(noiseBursts(1.5))),
        )
        assertEquals(DrumTranscriber.SNARE, whole.single().notes.first().midi)
        assertEquals(listOf(36, 46), pieces.single().notes.map { it.midi })      // kick and crash cymbal lines of the drum staff
        assertEquals(false, pieces.single().pitched)
    }
}
