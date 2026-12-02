package com.pintagrama.transcribe

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pintagrama.core.audio.Grid
import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.Quantizer
import com.pintagrama.core.audio.Resampler
import com.pintagrama.core.audio.Transcription
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.music.Instrument
import com.pintagrama.core.music.Instruments
import com.pintagrama.data.ScoreRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

enum class TranscribeMode { VOICE, CHORDS }

enum class Phase { IDLE, RECORDING, WORKING }

data class TranscribeState(
    val mode: TranscribeMode = TranscribeMode.VOICE,
    val autoTempo: Boolean = true,
    val bpm: Int = 100,
    val grid: Grid = Grid.SIXTEENTH,
    val triplets: Boolean = false,
    val time: TimeSignature = TimeSignature(4, 4),
    val instrument: Instrument = Instruments.byId("piano")!!,
    val tuningHz: Double = 440.0,
    val phase: Phase = Phase.IDLE,
    val level: Float = 0f,
    val seconds: Double = 0.0,
    val progress: Float = 0f,
    val stage: String = "",
    val error: String? = null,
    /** Set when a score has been created; the screen opens it in the editor. */
    val resultId: Long? = null,
)

@HiltViewModel
class TranscribeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: ScoreRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(TranscribeState())
    val state: StateFlow<TranscribeState> = _state.asStateFlow()
    private val recorder = MicRecorder()

    fun update(f: (TranscribeState) -> TranscribeState) = _state.update(f)

    fun clearError() = _state.update { it.copy(error = null) }

    fun consumeResult() = _state.update { it.copy(resultId = null) }

    // ---------------------------------------------------------------- recording

    fun startRecording() {
        if (_state.value.phase != Phase.IDLE) return
        try {
            recorder.start { level, seconds -> _state.update { it.copy(level = level, seconds = seconds) } }
            _state.update { it.copy(phase = Phase.RECORDING, level = 0f, seconds = 0.0, error = null) }
        } catch (e: Exception) {
            _state.update { it.copy(error = e.message ?: "No se pudo empezar a grabar") }
        }
    }

    fun stopRecording() {
        if (!recorder.isRecording) return
        val samples = recorder.stop()
        val title = "Grabación " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())
        process(title) { _ -> samples to MicRecorder.SAMPLE_RATE }
    }

    /** Leaves the screen: throws away a recording in progress. */
    fun cancelRecording() {
        if (recorder.isRecording) recorder.cancel()
        _state.update { if (it.phase == Phase.RECORDING) it.copy(phase = Phase.IDLE) else it }
    }

    override fun onCleared() {
        if (recorder.isRecording) recorder.cancel()
    }

    // --------------------------------------------------------------------- files

    fun transcribeFile(uri: Uri) {
        if (_state.value.phase != Phase.IDLE) return
        val title = displayName(uri) ?: "Audio importado"
        process(title) { progress ->
            val decoded = AudioFileDecoder.decode(context, uri) { progress(it) }
            decoded.samples to decoded.sampleRate
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull()

    // ------------------------------------------------------------------ pipeline

    /** [source] yields the audio and its sample rate; [progress] reports 0..1 of the stage it is in. */
    private fun process(title: String, source: suspend ((Float) -> Unit) -> Pair<FloatArray, Int>) {
        val opts = _state.value
        _state.update { it.copy(phase = Phase.WORKING, progress = 0f, stage = "Preparando el audio…", error = null) }
        viewModelScope.launch {
            try {
                val id = withContext(Dispatchers.Default) {
                    fun stage(text: String, from: Float, to: Float): (Float) -> Unit = { p ->
                        _state.update { it.copy(stage = text, progress = from + (to - from) * p) }
                    }
                    val (raw, rate) = source(stage("Leyendo el audio…", 0f, 0.15f))
                    if (raw.size < rate / 2) error("La grabación es demasiado corta")
                    _state.update { it.copy(stage = "Preparando el audio…", progress = 0.15f) }
                    val mono = Resampler.normalise(Resampler.resample(raw, rate, 22050))

                    val notes = when (opts.mode) {
                        TranscribeMode.VOICE -> Transcription.monophonic(mono, opts.tuningHz, stage("Buscando las notas…", 0.2f, 0.9f))
                        TranscribeMode.CHORDS -> TfliteBasicPitch(context).use { model ->
                            Transcription.polyphonic(mono, model, stage("Buscando las notas (red neuronal)…", 0.2f, 0.9f))
                        }
                    }
                    if (notes.isEmpty()) {
                        error("No se ha detectado ninguna nota. Prueba con más volumen, más cerca del micrófono o con menos ruido.")
                    }
                    _state.update { it.copy(stage = "Escribiendo la partitura…", progress = 0.92f) }
                    val score = Quantizer.toScore(
                        notes,
                        QuantizeOptions(
                            bpm = if (opts.autoTempo) null else opts.bpm,
                            grid = opts.grid,
                            triplets = opts.triplets,
                            time = opts.time,
                            title = title,
                            instrument = opts.instrument,
                        ),
                    )
                    repo.create(score.copy(tuningHz = opts.tuningHz))
                }
                _state.update { it.copy(phase = Phase.IDLE, resultId = id, progress = 1f, stage = "") }
            } catch (e: Throwable) {
                _state.update { it.copy(phase = Phase.IDLE, error = e.message ?: "No se pudo transcribir el audio", stage = "") }
            }
        }
    }
}
