package com.pintagrama.core.audio

import com.pintagrama.core.music.Timeline
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Talks to a real separation service. It only runs when these environment variables are set, so the normal
 * test run (and CI) never needs Demucs:
 *   PINTAGRAMA_SEP_URL, PINTAGRAMA_SEP_TOKEN, PINTAGRAMA_SEP_WAV (44.1 kHz mono 16-bit), PINTAGRAMA_SEP_OUT (report file)
 */
class SeparationLiveTest {
    @Test
    fun aRealSeparationRoundTripProducesStemsAndAScore() {
        val url = System.getenv("PINTAGRAMA_SEP_URL") ?: return
        val token = System.getenv("PINTAGRAMA_SEP_TOKEN").orEmpty()
        val wavPath = System.getenv("PINTAGRAMA_SEP_WAV") ?: error("Falta PINTAGRAMA_SEP_WAV")
        val report = StringBuilder()

        val client = SeparationClient(url, token)
        val health = client.health()
        report.appendLine("servicio: ${health.separator} en ${health.device}")

        val started = System.currentTimeMillis()
        val steps = ArrayList<String>()
        val stems = client.separate(File(wavPath).readBytes(), pollMillis = 1000) { p, m ->
            val line = "%3d%% %s".format((p * 100).toInt(), m)
            if (steps.lastOrNull() != line) steps += line
        }
        report.appendLine("separación: ${(System.currentTimeMillis() - started) / 1000} s")
        steps.forEach { report.appendLine("  $it") }

        assertEquals(Stems.ALL, stems.keys.toList())
        for ((name, audio) in stems) {
            val peak = audio.samples.maxOf { kotlin.math.abs(it) }
            val rms = kotlin.math.sqrt(audio.samples.sumOf { (it * it).toDouble() } / audio.samples.size)
            report.appendLine("pista %-7s %5.1f s a %d Hz, pico %.2f, rms %.3f".format(name, audio.samples.size.toDouble() / audio.sampleRate, audio.sampleRate, peak, rms))
            assertEquals(Pyin.SAMPLE_RATE, audio.sampleRate)
            assertTrue(audio.samples.size > audio.sampleRate * 20, "la pista $name es demasiado corta")
        }

        val transcribed = SongTranscription.transcribe(stems, polyphonicModel = null) { _, _ -> }
        for (s in transcribed) report.appendLine("transcrito %-18s %3d notas".format(s.instrument.name, s.notes.size))
        val score = Quantizer.fromStems(transcribed, QuantizeOptions(title = "Prueba (borrador)"))
        report.appendLine("partitura: ${score.parts.size} pentagramas, ${score.measureCount} compases, tempo ${score.tempo}, armadura ${score.fifths}")
        score.parts.forEach { p ->
            val e = p.measures.flatMap { Timeline.events(it, score.time.measureTicks) }
            report.appendLine("  ${p.name}: ${e.count { !it.isRest }} eventos con notas, ${e.count { it.isRest }} silencios")
        }

        System.getenv("PINTAGRAMA_SEP_OUT")?.let { File(it).writeText(report.toString()) }
        assertTrue(transcribed.isNotEmpty(), "no se transcribió ninguna pista")
    }
}
