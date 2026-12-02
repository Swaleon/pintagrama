package com.pintagrama.ui

import android.content.Context
import android.net.Uri
import com.pintagrama.core.model.TimeSignature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object Options {
    val METERS = listOf(
        TimeSignature(2, 4), TimeSignature(3, 4), TimeSignature(4, 4), TimeSignature(5, 4), TimeSignature(6, 4),
        TimeSignature(3, 8), TimeSignature(6, 8), TimeSignature(9, 8), TimeSignature(12, 8),
        TimeSignature(2, 2), TimeSignature(3, 2),
    )

    private val MAJORS = listOf("Do♭", "Sol♭", "Re♭", "La♭", "Mi♭", "Si♭", "Fa", "Do", "Sol", "Re", "La", "Mi", "Si", "Fa♯", "Do♯")

    fun keyName(fifths: Int): String {
        val count = if (fifths == 0) "" else " (${kotlin.math.abs(fifths)}${if (fifths > 0) "♯" else "♭"})"
        return MAJORS[fifths + 7] + " mayor" + count
    }

    val DYNAMICS = listOf("ppp", "pp", "p", "mp", "mf", "f", "ff", "fff")

    /** Expression words; the tempo, when present, is applied together with the word. */
    val EXPRESSIONS: List<Pair<String, Int?>> = listOf(
        "Largo" to 50, "Adagio" to 66, "Andante" to 80, "Moderato" to 108,
        "Allegro" to 132, "Vivace" to 160, "Presto" to 180,
        "rit." to null, "a tempo" to null, "dolce" to null, "cantabile" to null,
    )

    val TUNINGS = listOf(432.0, 440.0, 442.0, 443.0, 444.0)

    fun meterName(t: TimeSignature) = "${t.beats}/${t.beatType}"
}

suspend fun Context.writeUri(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
    contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("No se pudo abrir el archivo")
}

suspend fun Context.readUriText(uri: Uri): String = withContext(Dispatchers.IO) {
    contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("No se pudo leer el archivo")
}
