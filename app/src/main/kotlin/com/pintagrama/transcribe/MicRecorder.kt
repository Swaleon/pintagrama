package com.pintagrama.transcribe

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.abs
import kotlin.math.max

/** Records the microphone as mono 16-bit at 44.1 kHz (supported on every device). The caller must hold RECORD_AUDIO. */
class MicRecorder {
    companion object {
        const val SAMPLE_RATE = 44100
        /** Safety limit so a forgotten recording cannot fill the memory. */
        const val MAX_SECONDS = 600
    }

    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false
    private var chunks = ArrayList<ShortArray>()
    private var total = 0

    /** [onLevel] gets the peak level (0..1) and the seconds recorded so far, on the recording thread. */
    @SuppressLint("MissingPermission")
    fun start(onLevel: (Float, Double) -> Unit) {
        check(!running) { "Ya se está grabando" }
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        require(minBuffer > 0) { "Este dispositivo no puede grabar audio" }
        // The unprocessed source avoids automatic gain and noise suppression, which blur pitch and loudness.
        val source = runCatching {
            AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2)
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            ?: AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2)
        check(source.state == AudioRecord.STATE_INITIALIZED) { "No se pudo abrir el micrófono" }

        chunks = ArrayList()
        total = 0
        record = source
        running = true
        source.startRecording()
        thread = Thread {
            val buffer = ShortArray(minBuffer)
            while (running) {
                val n = source.read(buffer, 0, buffer.size)
                if (n <= 0) continue
                chunks += buffer.copyOf(n)
                total += n
                var peak = 0
                for (i in 0 until n) peak = max(peak, abs(buffer[i].toInt()))
                onLevel(peak / 32768f, total.toDouble() / SAMPLE_RATE)
                if (total >= MAX_SECONDS * SAMPLE_RATE) running = false
            }
        }.also { it.start() }
    }

    val isRecording: Boolean get() = running

    /** Stops and returns what was recorded as floats in -1..1 (empty if nothing was recorded). */
    fun stop(): FloatArray {
        running = false
        thread?.join(1000)
        runCatching { record?.stop() }
        record?.release()
        record = null
        val out = FloatArray(total)
        var pos = 0
        for (c in chunks) {
            for (i in c.indices) out[pos + i] = c[i] / 32768f
            pos += c.size
        }
        chunks = ArrayList()
        total = 0
        return out
    }

    /** Throws the recording away. */
    fun cancel() {
        stop()
    }
}
