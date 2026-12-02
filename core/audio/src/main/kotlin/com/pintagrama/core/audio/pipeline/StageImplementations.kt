package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.ActivationModel
import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.DrumTranscriber
import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.Quantizer
import com.pintagrama.core.audio.SeparationClient
import com.pintagrama.core.audio.StemNotes
import com.pintagrama.core.audio.Stems
import com.pintagrama.core.audio.Transcription
import com.pintagrama.core.audio.Wav
import com.pintagrama.core.model.Score
import com.pintagrama.core.music.Instrument
import com.pintagrama.core.music.Instruments

// ----------------------------------------------------------------------------------------------- separators

/** Separation on the user's own computer through the service of tools/separation-server. */
class ServiceSeparator(
    private val client: SeparationClient,
    private val uploadRate: Int,
    private val isCancelled: () -> Boolean = { false },
    /** A model offered by the service (null = its default) and whether to also ask for the drum pieces. */
    private val model: String? = null,
    private val drumPieces: Boolean = false,
) : Separator {
    override fun separate(audio: Wav.Audio, onProgress: (Float, String) -> Unit): Map<String, Wav.Audio> =
        client.separate(Wav.write(audio.samples, uploadRate), model, drumPieces, isCancelled = isCancelled, onProgress = onProgress)
}

// ------------------------------------------------------------------------------------- instrument detectors

/** Assumes the classic four stems and names the instrument each one holds, as the configuration says. */
class FourStemDetector(private val instrumentOfStem: Map<String, Instrument>) : InstrumentDetector {
    override fun detect(stems: Map<String, Wav.Audio>): List<DetectedInstrument> =
        instrumentOfStem.mapNotNull { (stem, instrument) -> if (stem in stems) DetectedInstrument(instrument, stem) else null }
}

// ------------------------------------------------------------------------------------------- transcribers

/** One melody at a time: pYIN pitch track cut into notes, searched between [lowestHz] and [highestHz]. */
class PyinTranscriber(private val tuningHz: Double, private val lowestHz: Double, private val highestHz: Double) : Transcriber {
    override fun transcribe(audio: FloatArray, instrument: Instrument, onProgress: (Float) -> Unit): List<DetectedNote> =
        Transcription.monophonic(audio, tuningHz, onProgress, lowestHz, highestHz)
}

/** Chords and several voices: the Basic Pitch network. */
class BasicPitchTranscriber(private val model: ActivationModel) : Transcriber {
    override fun transcribe(audio: FloatArray, instrument: Instrument, onProgress: (Float) -> Unit): List<DetectedNote> =
        Transcription.polyphonic(audio, model, onProgress)
}

/** Drum hits found from the energy of the audio. */
class DrumHitTranscriber : Transcriber {
    override val pitched: Boolean get() = false

    override fun transcribe(audio: FloatArray, instrument: Instrument, onProgress: (Float) -> Unit): List<DetectedNote> =
        DrumTranscriber.transcribe(audio)
}

/**
 * Drums from a separated kit: each piece stem (`drums_kick`...) is searched for hits and written as the note the
 * configuration gives that piece. Without piece stems the pipeline uses [fallback] on the whole drum stem.
 */
class DrumPieceTranscriber(private val midiOfPiece: Map<String, Int>, private val fallback: Transcriber = DrumHitTranscriber()) : StemGroupTranscriber {
    override val pitched: Boolean get() = false
    override val stemPrefix: String get() = Stems.DRUM_PIECE_PREFIX

    override fun transcribeGroup(pieces: Map<String, FloatArray>, instrument: Instrument, onProgress: (Float) -> Unit): List<DetectedNote> {
        val known = pieces.filterKeys { it in midiOfPiece }
        val notes = ArrayList<DetectedNote>()
        known.entries.forEachIndexed { i, (piece, audio) ->
            notes += DrumTranscriber.transcribePiece(audio, midiOfPiece.getValue(piece))
            onProgress((i + 1f) / known.size)
        }
        return notes.sortedBy { it.startSec }
    }

    /** The whole drum stem, when no separate pieces came back. */
    override fun transcribe(audio: FloatArray, instrument: Instrument, onProgress: (Float) -> Unit): List<DetectedNote> =
        fallback.transcribe(audio, instrument, onProgress)
}

// ------------------------------------------------------------------------------------------------- fusion

/** Keeps every instrument's notes as they are. */
class NoFusion : Fusion {
    override fun fuse(parts: List<StemNotes>): List<StemNotes> = parts
}

// --------------------------------------------------------------------------------------------- quantizer

/** The current rhythm fitting: a tempo estimated from the onsets and a fixed grid. */
class GridQuantizer : ScoreQuantizer {
    override fun quantize(parts: List<StemNotes>, options: QuantizeOptions): Score = Quantizer.fromStems(parts, options)
}

// ----------------------------------------------------------------------------------------------- catalog

/** Instrument ids used in configuration files: the app's presets plus the drum kit of the drum transcriber. */
object InstrumentCatalog {
    fun resolve(id: String): Instrument =
        Instruments.byId(id) ?: DrumTranscriber.INSTRUMENT.takeIf { it.id == id }
            ?: throw PipelineConfigException("Instrumento desconocido en la configuración: «$id»")
}
