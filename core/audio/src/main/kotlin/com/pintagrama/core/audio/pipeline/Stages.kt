package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Wav
import com.pintagrama.core.model.Score
import com.pintagrama.core.music.Instrument

/**
 * The stages of the audio -> notation engine. Each one is replaceable: the implementation is chosen by name in a
 * [PipelineConfig] and built by [PipelineFactory], so a new model is a new class plus a line in the config.
 *
 * Audio flows Separator -> InstrumentDetector -> Transcriber (one per instrument) -> Fusion -> ScoreQuantizer, and
 * the finished score leaves through an Exporter (see core:io).
 */

/** Splits a mix into named stems (for example vocals, bass, drums, other). */
interface Separator {
    fun separate(audio: Wav.Audio, onProgress: (Float, String) -> Unit = { _, _ -> }): Map<String, Wav.Audio>
}

/** An instrument found in the audio, with the stem its sound lives in. */
data class DetectedInstrument(val instrument: Instrument, val stem: String, val confidence: Float = 1f)

/** Says which instruments are present and where, given the stems of a song. */
interface InstrumentDetector {
    fun detect(stems: Map<String, Wav.Audio>): List<DetectedInstrument>
}

/** Turns the audio of one instrument into notes. [audio] is mono at the pipeline's sample rate. */
interface Transcriber {
    /** False for percussion: its notes carry rhythm, not pitch. */
    val pitched: Boolean get() = true

    fun transcribe(audio: FloatArray, instrument: Instrument, onProgress: (Float) -> Unit = {}): List<DetectedNote>
}

/**
 * A transcriber that needs several stems of one instrument at once (the pieces of a drum kit, say). The pipeline hands
 * it every stem whose name starts with [stemPrefix], keyed by the part of the name after the prefix.
 */
interface StemGroupTranscriber : Transcriber {
    val stemPrefix: String

    fun transcribeGroup(pieces: Map<String, FloatArray>, instrument: Instrument, onProgress: (Float) -> Unit = {}): List<DetectedNote>

}

/** Reconciles the notes of all instruments (drops duplicates and leakage, weighs confidence). */
interface Fusion {
    fun fuse(parts: List<StemNotes>): List<StemNotes>
}

/** Fits detected notes to a rhythmic grid and builds the editable score. */
interface ScoreQuantizer {
    fun quantize(parts: List<StemNotes>, options: QuantizeOptions): Score
}
