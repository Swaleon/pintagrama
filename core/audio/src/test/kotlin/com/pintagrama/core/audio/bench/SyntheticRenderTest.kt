package com.pintagrama.core.audio.bench

import com.pintagrama.core.audio.Wav
import kotlin.io.path.createTempDirectory
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyntheticRenderTest {
    private val font = File("../../app/src/main/assets/soundfont/GeneralUser-GS.sf2").absolutePath.replace('\\', '/')

    private fun spec(noiseDb: Int) = """
        {"soundfont": "$font", "sampleRate": 22050, "pieces": [{
          "id": "p1", "seed": 7, "tuningHz": 440.0, "noiseDb": $noiseDb,
          "tracks": [
            {"name": "piano", "program": 0, "gainDb": 0.0, "notes": [[0.2, 0.9, 60, 90], [1.0, 1.6, 64, 90]]},
            {"name": "drums", "program": 128, "gainDb": 0.0, "notes": [[0.2, 0.3, 36, 100], [1.0, 1.1, 38, 100]]}
          ]}]}
    """.trimIndent()

    @Test
    fun aPieceBecomesAMixWithItsNotesWhereTheSpecPutThem() {
        val dir = createTempDirectory("synth").toFile()
        val spec = File(dir, "spec.json").apply { writeText(spec(-120)) }
        SyntheticRender.run(spec, dir)
        val wav = Wav.read(File(dir, "p1/mix.wav").readBytes())
        assertEquals(22050, wav.sampleRate)
        assertTrue(wav.samples.size >= 22050 * 3, "dura lo que la pieza más la cola: ${wav.samples.size}")
        fun energy(from: Double, to: Double) = (from * 22050).toInt().let { a -> (a until (to * 22050).toInt()).sumOf { abs(wav.samples[it].toDouble()) } }
        assertTrue(energy(0.25, 0.45) > 50 * energy(0.0, 0.15), "silencio antes de la primera nota, sonido después")
    }

    @Test
    fun aFinishedMixIsNotRenderedAgain() {
        val dir = createTempDirectory("synth").toFile()
        val spec = File(dir, "spec.json").apply { writeText(spec(-120)) }
        SyntheticRender.run(spec, dir)
        val first = File(dir, "p1/mix.wav")
        first.writeBytes(byteArrayOf(1, 2, 3))
        SyntheticRender.run(spec, dir)
        assertEquals(3, first.length())
    }
}
