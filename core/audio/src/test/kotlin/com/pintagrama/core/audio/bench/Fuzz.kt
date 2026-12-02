package com.pintagrama.core.audio.bench

import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.Quantizer
import com.pintagrama.core.audio.SongTranscription
import com.pintagrama.core.audio.Wav
import java.io.File

/**
 * Looks for inputs that make the song pipeline throw: real separated stems with the kinds of damage a real song brings
 * (exact digital silence inside a stem, a DC offset, clipping, a very short or empty stem).
 */
object Fuzz {
    fun run(dir: File) {
        val base = (listOf("vocals", "bass", "drums", "other") + dir.listFiles { f -> f.name.startsWith("drums_") }.orEmpty().map { it.nameWithoutExtension })
            .associateWith { Wav.read(File(dir, "$it.wav").readBytes()) }
        fun edit(name: String, f: (String, FloatArray) -> FloatArray) = name to base.mapValues { (k, a) -> Wav.Audio(f(k, a.samples.copyOf()), a.sampleRate) }
        val cases = listOf(
            "intacto" to base,
            edit("huecos de silencio exacto") { _, x -> x.also { for (i in x.indices) if ((i / 22050) % 3 == 1) x[i] = 0f } },
            edit("desplazamiento de continua") { _, x -> x.also { for (i in x.indices) x[i] += 0.2f } },
            edit("recortado") { _, x -> x.also { for (i in x.indices) x[i] = (x[i] * 20f).coerceIn(-1f, 1f) } },
            edit("muy corto") { _, x -> x.copyOf(5000) },
            edit("vacío") { _, _ -> FloatArray(0) },
            edit("constante") { _, x -> FloatArray(x.size) { 0.3f } },
            edit("ruido blanco") { _, x -> java.util.Random(1).let { r -> FloatArray(x.size) { (r.nextGaussian() * 0.2).toFloat() } } },
        )
        // The pitch tracker alone, on tones outside its range and on sweeps (a voice goes there: sibilants, falsetto, breath).
        val rate = com.pintagrama.core.audio.Pyin.SAMPLE_RATE
        fun tone(hz: Double, noise: Double = 0.0) = java.util.Random(3).let { r -> FloatArray(rate * 2) { (0.4 * kotlin.math.sin(2 * Math.PI * hz * it / rate) + noise * r.nextGaussian()).toFloat() } }
        val sweep = FloatArray(rate * 4) { i -> val t = i.toDouble() / rate; (0.4 * kotlin.math.sin(2 * Math.PI * (60 * t + 900 * t * t))).toFloat() }
        val signals = (listOf(20.0, 40.0, 1100.0, 1500.0, 2200.0, 3300.0, 5000.0, 9000.0).flatMap { hz -> listOf("tono $hz Hz" to tone(hz), "tono $hz Hz + ruido" to tone(hz, 0.05)) } + ("barrido" to sweep))
        for ((name, x) in signals) {
            try {
                val notes = com.pintagrama.core.audio.Transcription.monophonic(x, 440.0)
                println("OK    pYIN $name: ${notes.size} notas")
            } catch (e: Throwable) {
                println("FALLA pYIN $name: ${e.javaClass.simpleName}: ${e.message}")
                e.stackTrace.take(5).forEach { println("        en $it") }
            }
        }
        for ((name, stems) in cases) {
            try {
                val parts = SongTranscription.transcribe(stems, null)
                val score = if (parts.isEmpty()) null else Quantizer.fromStems(parts, QuantizeOptions())
                println("OK    $name: ${parts.size} instrumentos, ${score?.measureCount ?: 0} compases")
            } catch (e: Throwable) {
                println("FALLA $name: ${e.javaClass.simpleName}: ${e.message}")
                e.stackTrace.take(6).forEach { println("        en $it") }
            }
        }
    }
}
