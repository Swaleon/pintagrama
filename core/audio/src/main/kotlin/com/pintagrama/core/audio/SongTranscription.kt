package com.pintagrama.core.audio

import com.pintagrama.core.audio.pipeline.PipelineConfig
import com.pintagrama.core.audio.pipeline.PipelineFactory
import com.pintagrama.core.audio.pipeline.Providers

/**
 * Turns the four stems of a separated song into one set of notes per instrument. Which transcriber handles which
 * instrument is decided by the shipped configuration (`pipeline/song-default.json`); this object keeps the entry
 * point the app already uses.
 */
object SongTranscription {
    fun transcribe(
        stems: Map<String, Wav.Audio>,
        polyphonicModel: ActivationModel?,
        tuningHz: Double = 440.0,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): List<StemNotes> =
        PipelineFactory.create(PipelineConfig.default().withTuning(tuningHz), Providers(activationModel = polyphonicModel))
            .transcribe(stems, onProgress)
}
