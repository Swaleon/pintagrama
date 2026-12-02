package com.pintagrama.core.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WavAndStemsTest {
    private fun sine(seconds: Double = 0.2, rate: Int = 22050) =
        FloatArray((seconds * rate).toInt()) { (0.5 * sin(2 * Math.PI * 440 * it / rate)).toFloat() }

    @Test
    fun aWavSurvivesWritingAndReading() {
        val x = sine()
        val back = Wav.read(Wav.write(x, 22050))
        assertEquals(22050, back.sampleRate)
        assertEquals(x.size, back.samples.size)
        assertTrue(x.indices.all { abs(x[it] - back.samples[it]) < 0.001f })
    }

    @Test
    fun theHeaderIsAStandardPcmWav() {
        val bytes = Wav.write(FloatArray(100), 44100)
        assertEquals("RIFF", String(bytes, 0, 4))
        assertEquals("WAVE", String(bytes, 8, 4))
        assertEquals(44 + 200, bytes.size)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, b.getShort(20).toInt())          // PCM
        assertEquals(1, b.getShort(22).toInt())          // mono
        assertEquals(44100, b.getInt(24))
        assertEquals(16, b.getShort(34).toInt())
    }

    @Test
    fun stereoIsMixedDownAndClippingIsAvoided() {
        val frames = 50
        val b = ByteBuffer.allocate(44 + frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + frames * 4).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44100).putInt(44100 * 4).putShort(4).putShort(16)
        b.put("data".toByteArray()).putInt(frames * 4)
        repeat(frames) { b.putShort(16384).putShort(-16384) }          // left +0.5, right -0.5
        val audio = Wav.read(b.array())
        assertEquals(frames, audio.samples.size)
        assertTrue(audio.samples.all { abs(it) < 1e-4f })
        assertEquals(1f, Wav.read(Wav.write(floatArrayOf(5f, -5f), 8000)).samples[0] * 1.00003f, 0.001f)
    }

    @Test
    fun extraChunksBeforeTheDataAreSkipped() {
        val plain = Wav.write(sine(0.05), 22050)
        val withList = ByteArrayOutputStream()
        withList.write(plain, 0, 36)
        val list = ByteBuffer.allocate(8 + 6).order(ByteOrder.LITTLE_ENDIAN).put("LIST".toByteArray()).putInt(6).put(ByteArray(6))
        withList.write(list.array())
        withList.write(plain, 36, plain.size - 36)
        assertEquals(sine(0.05).size, Wav.read(withList.toByteArray()).samples.size)
    }

    @Test
    fun badInputIsRefusedWithAMessage() {
        assertFailsWith<IllegalArgumentException> { Wav.read("esto no es un wav".toByteArray()) }
        assertFailsWith<IllegalArgumentException> { Wav.read(ByteArray(4)) }
        val float32 = Wav.write(sine(0.01), 22050).also { it[34] = 32 }            // pretend 32 bits
        assertFailsWith<IllegalArgumentException> { Wav.read(float32) }
    }

    private fun zip(vararg names: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            names.forEachIndexed { i, name ->
                z.putNextEntry(ZipEntry(name))
                z.write(Wav.write(FloatArray(100) { (i + 1) * 0.1f }, 22050))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun theFourStemsAreReadFromTheArchive() {
        val stems = Stems.readArchive(zip("vocals.wav", "bass.wav", "drums.wav", "other.wav"))
        assertEquals(Stems.ALL, stems.keys.toList())
        assertEquals(0.1f, stems.getValue("vocals").samples[0], 0.001f)
        assertEquals(0.4f, stems.getValue("other").samples[0], 0.001f)
        assertEquals(22050, stems.getValue("bass").sampleRate)
    }

    @Test
    fun foldersInsideTheArchiveAndUnknownFilesAreTolerated() {
        val stems = Stems.readArchive(zip("out/vocals.wav", "out/bass.wav", "out/drums.wav", "out/other.wav", "readme.txt"))
        assertEquals(4, stems.size)
    }

    @Test
    fun aMissingStemIsReported() {
        val e = assertFailsWith<IllegalArgumentException> { Stems.readArchive(zip("vocals.wav", "bass.wav")) }
        assertTrue("drums" in e.message!! && "other" in e.message!!)
    }
}
