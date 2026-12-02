package com.pintagrama.core.audio.bench

import com.pintagrama.core.audio.Wav
import com.pintagrama.core.music.PlayNote
import com.pintagrama.core.music.PlayPlan
import com.pintagrama.core.music.SoundFont
import com.pintagrama.core.music.SoundFontEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Random
import kotlin.math.max
import kotlin.math.pow

/**
 * Renders the pieces of tools/synthetic-data with the SoundFont engine of the app: `render <spec.json> <outDir>`.
 * The spec is `{"soundfont", "sampleRate", "pieces": [{"id", "seed", "tuningHz", "noiseDb", "tracks": [{"name",
 * "program", "gainDb", "notes": [[on, off, midi, velocity]...]}]}]}`; each piece becomes `<outDir>/<id>/mix.wav`.
 * Nothing about the music or the sound is decided here: it all comes from the spec.
 */
object SyntheticRender {
    fun run(spec: File, outDir: File) {
        val root = Json.parseToJsonElement(spec.readText()).jsonObject
        val rate = root.getValue("sampleRate").jsonPrimitive.int
        val engine = SoundFontEngine(SoundFont.parse(File(root.getValue("soundfont").jsonPrimitive.content).readBytes()), rate)
        for (piece in root.getValue("pieces").jsonArray.map { it.jsonObject }) {
            val id = piece.getValue("id").jsonPrimitive.content
            File(outDir, id).mkdirs()
            val wav = File(outDir, "$id/mix.wav")
            if (wav.exists()) continue                                  // resumable: a long batch can be interrupted
            wav.writeBytes(Wav.write(render(engine, piece, rate), rate))
            println("hecho $id")
        }
    }

    internal fun render(engine: SoundFontEngine, piece: JsonObject, rate: Int): FloatArray {
        val tracks = piece.getValue("tracks").jsonArray.map { it.jsonObject }
        val notes = ArrayList<PlayNote>()
        var end = 0.0
        tracks.forEachIndexed { part, t ->
            val gain = 10.0.pow(t.getValue("gainDb").jsonPrimitive.double / 20)
            for (row in t.getValue("notes").jsonArray) {
                val r = row.jsonArray
                val on = r[0].jsonPrimitive.double
                val off = r[1].jsonPrimitive.double
                val velocity = (r[3].jsonPrimitive.double * gain).toInt().coerceIn(1, 127)
                notes += PlayNote(part, r[2].jsonPrimitive.int, on, off - on, velocity, 0, 0)
                end = max(end, off)
            }
        }
        val programs = tracks.map { it.getValue("program").jsonPrimitive.int }
        val pcm = engine.render(PlayPlan(notes, emptyList(), listOf(0), end), programs, piece.getValue("tuningHz").jsonPrimitive.double)
        val noise = 10.0.pow(piece.getValue("noiseDb").jsonPrimitive.double / 20)
        val random = Random(piece.getValue("seed").jsonPrimitive.int.toLong())
        return FloatArray(pcm.size) { (pcm[it] / 32768.0 + random.nextGaussian() * noise).toFloat() }
    }
}
