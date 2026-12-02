package com.pintagrama.core.audio

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/** Minimal PCM WAV reading and writing, enough to talk to the separation service. */
object Wav {
    class Audio(val samples: FloatArray, val sampleRate: Int)

    /** Writes mono 16-bit PCM. */
    fun write(samples: FloatArray, sampleRate: Int): ByteArray {
        val data = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) data.putShort((s.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        val out = ByteArrayOutputStream(44 + samples.size * 2)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        header.putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        header.put("data".toByteArray()).putInt(samples.size * 2)
        out.write(header.array())
        out.write(data.array())
        return out.toByteArray()
    }

    /** Reads 16-bit PCM WAV (any number of channels, mixed down to mono). Throws on anything else. */
    fun read(bytes: ByteArray): Audio {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") { "No es un archivo WAV" }
        var pos = 12
        var channels = 0
        var rate = 0
        var bits = 0
        var format = 0
        var dataStart = -1
        var dataSize = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = b.getInt(pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    format = b.getShort(body).toInt() and 0xFFFF
                    channels = b.getShort(body + 2).toInt()
                    rate = b.getInt(body + 4)
                    bits = b.getShort(body + 14).toInt()
                }
                "data" -> {
                    dataStart = body
                    dataSize = minOf(size.toLong() and 0xFFFFFFFFL, (bytes.size - body).toLong()).toInt()
                }
            }
            if (dataStart >= 0 && id == "data") break
            pos = body + size + (size and 1)
        }
        require(dataStart >= 0 && channels > 0) { "El WAV está incompleto" }
        require(format == 1 && bits == 16) { "Solo se admite WAV de 16 bits" }
        val frames = dataSize / (2 * channels)
        val out = FloatArray(frames)
        for (f in 0 until frames) {
            var s = 0f
            for (c in 0 until channels) s += b.getShort(dataStart + (f * channels + c) * 2) / 32768f
            out[f] = s / channels
        }
        return Audio(out, rate)
    }
}

/** The four stems the separation service returns. */
object Stems {
    const val VOCALS = "vocals"
    const val BASS = "bass"
    const val DRUMS = "drums"
    const val OTHER = "other"
    val ALL = listOf(VOCALS, BASS, DRUMS, OTHER)

    /** Prefix of the optional per-piece drum stems (`drums_kick`, `drums_snare`...) the service adds when asked. */
    const val DRUM_PIECE_PREFIX = "drums_"

    /**
     * Reads the zip of stems (`vocals.wav`, `bass.wav`, ...) into audio keyed by stem name. Drum pieces
     * (`drums_*.wav`) are kept too when present; they are optional.
     */
    fun readArchive(zip: ByteArray): Map<String, Wav.Audio> {
        val out = LinkedHashMap<String, Wav.Audio>()
        ZipInputStream(ByteArrayInputStream(zip)).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                val name = entry.name.substringAfterLast('/').substringBeforeLast('.')
                if (name in ALL || name.startsWith(DRUM_PIECE_PREFIX)) out[name] = Wav.read(z.readBytes())
            }
        }
        val missing = ALL.filter { it !in out }
        require(missing.isEmpty()) { "Faltan pistas en la respuesta: ${missing.joinToString()}" }
        return out
    }
}
