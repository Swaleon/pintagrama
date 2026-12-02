package com.pintagrama.core.io

import com.pintagrama.core.model.Score

/** A way to write a finished score to a file. */
interface Exporter {
    val id: String
    val extension: String
    val mimeType: String

    fun export(score: Score): ByteArray
}

class MusicXmlExporter : Exporter {
    override val id = "musicxml"
    override val extension = "musicxml"
    override val mimeType = "application/vnd.recordare.musicxml+xml"

    override fun export(score: Score): ByteArray = MusicXml.export(score).toByteArray(Charsets.UTF_8)
}

class MidiExporter : Exporter {
    override val id = "midi"
    override val extension = "mid"
    override val mimeType = "audio/midi"

    override fun export(score: Score): ByteArray = Midi.export(score)
}

/** The exporters of this module. The PDF one needs Android and is registered by the app. */
object Exporters {
    val ALL: List<Exporter> = listOf(MusicXmlExporter(), MidiExporter())

    fun byId(id: String): Exporter? = ALL.firstOrNull { it.id == id }
}
