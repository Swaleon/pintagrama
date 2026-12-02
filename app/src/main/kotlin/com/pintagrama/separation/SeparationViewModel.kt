package com.pintagrama.separation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pintagrama.core.audio.BeatGrid
import com.pintagrama.core.audio.Grid
import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.Quantizer
import com.pintagrama.core.audio.Resampler
import com.pintagrama.core.audio.SeparationClient
import com.pintagrama.core.audio.SeparationException
import com.pintagrama.core.audio.SongTranscription
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Wav
import com.pintagrama.core.audio.pipeline.HybridPipeline
import com.pintagrama.core.audio.pipeline.MixConfig
import com.pintagrama.core.audio.pipeline.MixPipeline
import com.pintagrama.core.audio.pipeline.ServiceMixTranscriber
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.data.ScoreRepository
import com.pintagrama.transcribe.AudioFileDecoder
import com.pintagrama.transcribe.TfliteBasicPitch
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SeparationState(
    val address: String = "",
    val token: String = "",
    val checking: Boolean = false,
    /** Result of the last connection test, ready to show. */
    val connection: String? = null,
    val connectionOk: Boolean = false,
    /** Whole-mix engines the service offers (empty until the connection is tested, or if it has none). */
    val engines: List<String> = emptyList(),
    /** The engine chosen to transcribe the mix directly, or null to separate the stems first. */
    val engine: String? = null,
    /** With an engine: place the notes against the beats the service tracked and take the meter from them. */
    val followBeats: Boolean = true,
    /** With an engine: also separate the stems and complete the engine's bass, drums and rest with them (about 10x the song's length). */
    val hybrid: Boolean = false,
    val autoTempo: Boolean = true,
    val bpm: Int = 100,
    val grid: Grid = Grid.SIXTEENTH,
    val triplets: Boolean = false,
    val time: TimeSignature = TimeSignature(4, 4),
    /** How much of the song is processed, in seconds (0 = all of it). Separating is slow without a graphics card. */
    val limitSeconds: Int = 60,
    val working: Boolean = false,
    val stage: String = "",
    val progress: Float = 0f,
    val error: String? = null,
    val resultId: Long? = null,
)

@HiltViewModel
class SeparationViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: ScoreRepository,
    private val settings: SeparationSettings,
) : ViewModel() {

    private val _state = MutableStateFlow(SeparationState(address = settings.address, token = settings.token))
    val state: StateFlow<SeparationState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false

    fun update(f: (SeparationState) -> SeparationState) = _state.update(f)

    fun setConnection(address: String, token: String) {
        settings.address = address
        settings.token = token
        _state.update { it.copy(address = address, token = token, connection = null, connectionOk = false) }
    }

    fun consumeResult() = _state.update { it.copy(resultId = null) }

    fun clearError() = _state.update { it.copy(error = null) }

    /** Asks the service whether it is there and speaks our protocol. */
    fun testConnection() {
        val st = _state.value
        _state.update { it.copy(checking = true, connection = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { SeparationClient(st.address, st.token).health() }
            }
            _state.update {
                result.fold(
                    onSuccess = { h ->
                        it.copy(
                            checking = false, connectionOk = true, connection = "Conectado (${h.separator}, ${h.device}).",
                            engines = h.engines, engine = it.engine?.takeIf { e -> e in h.engines },
                        )
                    },
                    onFailure = { e -> it.copy(checking = false, connectionOk = false, connection = e.message ?: "No se pudo conectar.") },
                )
            }
        }
    }

    fun cancel() {
        cancelled = true
    }

    /** Decodes the chosen song, has the computer separate it, transcribes every stem and stores the draft score. */
    fun start(uri: Uri) {
        val st = _state.value
        if (st.working) return
        cancelled = false
        _state.update { it.copy(working = true, progress = 0f, stage = "Leyendo la canción…", error = null) }
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    val client = SeparationClient(st.address, st.token)
                    fun stage(text: String, p: Float) = _state.update { it.copy(stage = text, progress = p) }

                    val decoded = AudioFileDecoder.decode(context, uri) { stage("Leyendo la canción…", 0.05f * it) }
                    if (decoded.samples.size < decoded.sampleRate * 3) error("La canción es demasiado corta")
                    val whole = if (decoded.sampleRate == UPLOAD_RATE) decoded.samples
                    else Resampler.resample(decoded.samples, decoded.sampleRate, UPLOAD_RATE)
                    val mono = if (st.limitSeconds > 0 && whole.size > st.limitSeconds * UPLOAD_RATE) {
                        whole.copyOf(st.limitSeconds * UPLOAD_RATE)
                    } else whole

                    val notes: List<StemNotes>
                    var beats: BeatGrid? = null
                    if (st.engine != null) {
                        // One pass over the whole mix: the engine hears the instruments itself (measured: the best of the bench).
                        val mix = MixPipeline(
                            MixConfig.default(),
                            ServiceMixTranscriber(client, st.engine, UPLOAD_RATE) { cancelled },
                        )
                        val mixAudio = Wav.Audio(mono, UPLOAD_RATE)
                        val result = if (st.hybrid) {
                            // The same pass, completed with the notes of the separated stems (measured on the bench: 49.3 -> 51.8 %).
                            HybridPipeline(mix, { _, progress -> transcribeStems(client, mono, progress) })
                                .transcribe(mixAudio, emptyMap()) { p, message -> stage(message, 0.05f + 0.9f * p) }
                        } else {
                            mix.transcribe(mixAudio) { p, message -> stage(message, 0.05f + 0.9f * p) }
                        }
                        notes = result.parts
                        if (st.followBeats) beats = result.beats
                    } else {
                        notes = transcribeStems(client, mono) { p, message -> stage(message, 0.05f + 0.9f * p) }
                    }
                    if (notes.isEmpty()) error("No se ha detectado ninguna nota en ninguna pista")

                    stage("Escribiendo la partitura…", 0.96f)
                    val name = displayName(uri) ?: "Canción"
                    val score = Quantizer.fromStems(
                        notes,
                        QuantizeOptions(
                            bpm = if (st.autoTempo) null else st.bpm,
                            grid = st.grid,
                            triplets = st.triplets,
                            time = st.time,
                            beats = beats,
                            title = "$name (borrador)",
                        ),
                    )
                    repo.create(score)
                }
                _state.update { it.copy(working = false, resultId = id, progress = 1f, stage = "") }
            } catch (e: SeparationException) {
                _state.update { it.copy(working = false, error = e.message, stage = "") }
            } catch (e: Throwable) {
                android.util.Log.e("Pintagrama", "Fallo al procesar la canción", e)
                // Which line of our code failed, so a report of "Cannot round NaN value" says where.
                val where = e.stackTrace.firstOrNull { it.className.startsWith("com.pintagrama") }
                    ?.let { " (en ${it.className.substringAfterLast('.')}.${it.methodName}, línea ${it.lineNumber})" }.orEmpty()
                _state.update { it.copy(working = false, error = (e.message ?: "No se pudo procesar la canción") + where, stage = "") }
            }
        }
    }

    /** Has the computer separate [mono] and transcribes every stem; [progress] gets 0..1 over the whole job. */
    private fun transcribeStems(client: SeparationClient, mono: FloatArray, progress: (Float, String) -> Unit): List<StemNotes> {
        // Drum pieces when the service has a model for them (measured: drums 48 -> 57 % on the bench).
        val drumPieces = runCatching { client.health().drumPieces }.getOrDefault(false)
        val stems = client.separate(
            Wav.write(mono, UPLOAD_RATE),
            drumPieces = drumPieces,
            isCancelled = { cancelled },
        ) { p, message -> progress(.6f * p, message) }
        val model = runCatching { TfliteBasicPitch(context) }.getOrNull()
        return try {
            SongTranscription.transcribe(stems, model) { p, message -> progress(.6f + .4f * p, message) }
        } finally {
            model?.close()
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull()

    private companion object {
        /** The service separates at 44.1 kHz; a mono WAV at that rate keeps the upload reasonably small. */
        const val UPLOAD_RATE = 44100
    }
}
