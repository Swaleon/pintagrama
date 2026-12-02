package com.pintagrama.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.pintagrama.core.model.Score
import com.pintagrama.core.music.EventSpan
import com.pintagrama.core.music.Playback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Plays a score through [AudioTrack] and reports which events are sounding. */
class ScorePlayer(private val scope: CoroutineScope, private val audio: AudioEngine) {
    private var track: AudioTrack? = null
    private var job: Job? = null
    private var previewTrack: AudioTrack? = null

    val isPlaying: Boolean get() = job?.isActive == true

    /** Counts starts, so that a job that is being replaced does not release or report on its successor. */
    private var generation = 0

    /**
     * Starts playback at the beginning of [fromMeasure] (0 = the start of the piece). [onActive] receives the events
     * sounding now (empty at the end); [onFinished] is called once when playback ends or is stopped.
     */
    fun play(score: Score, fromMeasure: Int = 0, onActive: (List<EventSpan>) -> Unit, onFinished: () -> Unit) {
        val mine = ++generation
        stop()
        job = scope.launch {
            try {
                val engine = audio.get()
                val (plan, pcm) = withContext(Dispatchers.Default) {
                    val plan = Playback.plan(score)
                    plan to engine.render(plan, score.parts.map { it.program }, score.tuningHz)
                }
                val offsetSec = plan.startOfMeasure(fromMeasure)
                val from = (offsetSec * engine.sampleRate).toInt().coerceIn(0, pcm.size)
                val heard = if (from == 0) pcm else pcm.copyOfRange(from, pcm.size)
                if (heard.isEmpty()) return@launch
                val t = buildTrack(heard, engine.sampleRate)
                track = t
                t.play()
                var last: List<EventSpan> = emptyList()
                while (isActive) {
                    val frames = t.playbackHeadPosition
                    val active = plan.activeAt(offsetSec + frames.toDouble() / engine.sampleRate)
                    if (active != last) {
                        last = active
                        onActive(active)
                    }
                    if (frames >= heard.size) break
                    delay(30)
                }
            } finally {
                if (mine == generation) {
                    release()
                    onActive(emptyList())
                    onFinished()
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        release()
    }

    /** Short feedback sound when a note is written or moved. */
    fun preview(program: Int, midi: Int, tuningHz: Double) {
        scope.launch {
            val engine = audio.get()
            val pcm = withContext(Dispatchers.Default) { engine.renderNote(program, midi, 0.6, 90, tuningHz) }
            previewTrack?.runCatching { stop(); release() }
            previewTrack = buildTrack(pcm, engine.sampleRate).also { it.play() }
        }
    }

    fun close() {
        stop()
        previewTrack?.runCatching { stop(); release() }
        previewTrack = null
    }

    private fun buildTrack(pcm: ShortArray, sampleRate: Int): AudioTrack {
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes((pcm.size * 2).coerceAtLeast(4096))
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        t.write(pcm, 0, pcm.size)
        return t
    }

    private fun release() {
        track?.runCatching { stop(); release() }
        track = null
    }
}
