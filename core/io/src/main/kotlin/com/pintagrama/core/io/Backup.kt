package com.pintagrama.core.io

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.music.Cursor
import com.pintagrama.core.music.Duration
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.Instruments
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** JSON backup of one or many scores. Also reads the single-score files of the first web prototype. */
object Backup {
    private const val APP = "pintagrama"
    private const val VERSION = 2

    @Serializable
    private class Envelope(val app: String, val version: Int, val scores: List<Score>)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(scores: List<Score>): String =
        json.encodeToString(Envelope.serializer(), Envelope(APP, VERSION, scores))

    /** Throws [IllegalArgumentException] when the text is not a recognizable backup. */
    fun decode(text: String): List<Score> {
        val root: JsonElement = try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw IllegalArgumentException("El archivo no es una copia de seguridad válida", e)
        }
        val obj = root as? JsonObject ?: throw IllegalArgumentException("El archivo no es una copia de seguridad válida")
        return when {
            obj["scores"] is JsonArray -> try {
                json.decodeFromJsonElement(Envelope.serializer(), obj).scores.map { Editing.repair(it) }
            } catch (e: Exception) {
                throw IllegalArgumentException("La copia de seguridad está dañada", e)
            }
            obj["score"] is JsonObject -> listOf(fromPrototype(obj["score"]!!.jsonObject))
            obj["notes"] is JsonArray -> listOf(fromPrototype(obj))
            else -> throw IllegalArgumentException("El archivo no es una copia de seguridad válida")
        }
    }

    /** Format of pentagrama.html: one flat melody, notes as {m, t, dot, rest, a} with t in w/h/q/e/s. */
    private fun fromPrototype(o: JsonObject): Score {
        fun int(key: String, default: Int) = o[key]?.jsonPrimitive?.intOrNull ?: default
        val time = TimeSignature(int("beats", 4).coerceIn(1, 32), int("beatType", 4).takeIf { it in listOf(1, 2, 4, 8, 16) } ?: 4)
        val clef = if (o["clef"]?.jsonPrimitive?.contentOrNull == "bass") Clef.BASS else Clef.TREBLE
        val written = (o["notes"] as? JsonArray).orEmpty().mapNotNull { n ->
            val no = n as? JsonObject ?: return@mapNotNull null
            val type = when (no["t"]?.jsonPrimitive?.contentOrNull) {
                "w" -> NoteType.WHOLE
                "h" -> NoteType.HALF
                "q" -> NoteType.QUARTER
                "e" -> NoteType.EIGHTH
                "s" -> NoteType.SIXTEENTH
                else -> return@mapNotNull null
            }
            val dur = Duration(type, if (no["dot"]?.jsonPrimitive?.booleanOrNull == true) 1 else 0)
            val rest = no["rest"]?.jsonPrimitive?.booleanOrNull ?: false
            val midi = (no["m"]?.jsonPrimitive?.intOrNull ?: 60).coerceIn(Editing.MIN_MIDI, Editing.MAX_MIDI)
            val heads: List<NoteHead> =
                if (rest) emptyList() else listOf(NoteHead(midi, no["a"]?.jsonPrimitive?.intOrNull?.coerceIn(-1, 1)))
            Pair(dur, heads)
        }
        val total = written.sumOf { it.first.baseTicks }
        val measures = total / time.measureTicks + 2
        val instrument = Instruments.byId(if (clef == Clef.BASS) "piano-bass" else "piano")!!
        var score = Editing.newScore(
            title = o["title"]?.jsonPrimitive?.contentOrNull ?: "Sin título",
            instruments = listOf(instrument),
            measures = measures,
            time = time,
            fifths = int("fifths", 0).coerceIn(-7, 7),
            tempo = int("tempo", 100).coerceIn(30, 260),
        )
        var cursor = Cursor(0, 0, 0)
        written.forEach { (dur, heads) ->
            Editing.write(score, cursor, heads, dur)?.let {
                score = it.score
                cursor = it.cursor
            }
        }
        return Editing.repair(score)
    }
}
