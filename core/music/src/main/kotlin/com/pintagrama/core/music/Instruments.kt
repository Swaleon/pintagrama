package com.pintagrama.core.music

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.Part
import com.pintagrama.core.model.StaffDisplay

/** An instrument preset: how it is written (clef, transposition) and which General MIDI sound plays it. */
data class Instrument(
    val id: String,
    val name: String,
    val program: Int,
    val clef: Clef = Clef.TREBLE,
    /** Semitones added to the sounding pitch to obtain the written pitch. */
    val transposition: Int = 0,
    /** Comfortable sounding range (MIDI), used to warn about notes outside it. */
    val low: Int = 21,
    val high: Int = 108,
    /** Open strings for instruments that are also read in tablature (empty = none). */
    val tuning: List<Int> = emptyList(),
) {
    fun toPart(measureCount: Int = 0) = Part(
        name = name,
        program = program,
        clef = clef,
        transposition = transposition,
        measures = List(measureCount) { com.pintagrama.core.model.Measure() },
        tuning = tuning,
        display = if (tuning.isEmpty()) StaffDisplay.STAFF else StaffDisplay.BOTH,
    )
}

object Instruments {
    val ALL: List<Instrument> = listOf(
        Instrument("piano", "Piano", 0, Clef.TREBLE, 0, 21, 108),
        Instrument("piano-bass", "Piano (clave de Fa)", 0, Clef.BASS, 0, 21, 108),
        Instrument("organ", "Órgano", 19, Clef.TREBLE, 0, 36, 96),
        Instrument("guitar-nylon", "Guitarra clásica", 24, Clef.TREBLE, 12, 40, 88, Tunings.byId("guitar-standard")!!.strings),
        Instrument("guitar-steel", "Guitarra acústica", 25, Clef.TREBLE, 12, 40, 88, Tunings.byId("guitar-standard")!!.strings),
        Instrument("guitar-electric", "Guitarra eléctrica", 27, Clef.TREBLE, 12, 40, 88, Tunings.byId("guitar-standard")!!.strings),
        Instrument("ukulele", "Ukelele", 24, Clef.TREBLE, 0, 60, 81, Tunings.byId("ukulele")!!.strings),
        Instrument("bass-electric", "Bajo eléctrico", 33, Clef.BASS, 12, 28, 67, Tunings.byId("bass-4")!!.strings),
        Instrument("double-bass", "Contrabajo", 32, Clef.BASS, 12, 28, 67, Tunings.byId("bass-4")!!.strings),
        Instrument("violin", "Violín", 40, Clef.TREBLE, 0, 55, 103),
        Instrument("viola", "Viola", 41, Clef.TREBLE, 0, 48, 91),
        Instrument("cello", "Violonchelo", 42, Clef.BASS, 0, 36, 81),
        Instrument("harp", "Arpa", 46, Clef.TREBLE, 0, 24, 103),
        Instrument("flute", "Flauta", 73, Clef.TREBLE, 0, 60, 96),
        Instrument("piccolo", "Flautín", 72, Clef.TREBLE, -12, 74, 108),
        Instrument("oboe", "Oboe", 68, Clef.TREBLE, 0, 58, 91),
        Instrument("clarinet-bb", "Clarinete en Si♭", 71, Clef.TREBLE, 2, 50, 94),
        Instrument("clarinet-a", "Clarinete en La", 71, Clef.TREBLE, 3, 49, 93),
        Instrument("bassoon", "Fagot", 70, Clef.BASS, 0, 34, 75),
        Instrument("sax-soprano", "Saxo soprano en Si♭", 64, Clef.TREBLE, 2, 56, 87),
        Instrument("sax-alto", "Saxo alto en Mi♭", 65, Clef.TREBLE, 9, 49, 81),
        Instrument("sax-tenor", "Saxo tenor en Si♭", 66, Clef.TREBLE, 14, 44, 76),
        Instrument("sax-baritone", "Saxo barítono en Mi♭", 67, Clef.TREBLE, 21, 37, 69),
        Instrument("trumpet-bb", "Trompeta en Si♭", 56, Clef.TREBLE, 2, 52, 82),
        Instrument("horn-f", "Trompa en Fa", 60, Clef.TREBLE, 7, 34, 77),
        Instrument("trombone", "Trombón", 57, Clef.BASS, 0, 40, 72),
        Instrument("tuba", "Tuba", 58, Clef.BASS, 0, 28, 58),
        Instrument("voice", "Voz", 52, Clef.TREBLE, 0, 48, 84),
        Instrument("xylophone", "Xilófono", 13, Clef.TREBLE, 0, 65, 108),
        Instrument("piano-electric", "Piano eléctrico", 4, Clef.TREBLE, 0, 28, 103),
        Instrument("guitar-distorted", "Guitarra con distorsión", 30, Clef.TREBLE, 12, 40, 88, Tunings.byId("guitar-standard")!!.strings),
        Instrument("string-ensemble", "Cuerdas (conjunto)", 48, Clef.TREBLE, 0, 36, 103),
        Instrument("brass-section", "Metales (conjunto)", 61, Clef.TREBLE, 0, 40, 82),
        Instrument("english-horn", "Corno inglés", 69, Clef.TREBLE, 7, 52, 91),
        Instrument("timpani", "Timbales", 47, Clef.BASS, 0, 40, 60),
        Instrument("vibraphone", "Vibráfono", 11, Clef.TREBLE, 0, 53, 89),
        Instrument("glockenspiel", "Glockenspiel (campanillas)", 9, Clef.TREBLE, -24, 79, 108),
        Instrument("tubular-bells", "Campanas tubulares", 14, Clef.TREBLE, 0, 60, 77),
        Instrument("celesta", "Celesta", 8, Clef.TREBLE, -12, 60, 108),
        Instrument("accordion", "Acordeón", 21, Clef.TREBLE, 0, 53, 89),
        Instrument("harmonica", "Armónica", 22, Clef.TREBLE, 0, 60, 96),
        Instrument("recorder", "Flauta dulce", 74, Clef.TREBLE, 0, 60, 96),
        Instrument("synth-lead", "Sintetizador (melodía)", 80, Clef.TREBLE, 0, 36, 96),
        Instrument("synth-pad", "Sintetizador (colchón)", 89, Clef.TREBLE, 0, 36, 96),
        Instrument("drums", "Batería", SoundFont.PERCUSSION, Clef.PERCUSSION, 0, 35, 81),
    )

    fun byId(id: String): Instrument? = ALL.firstOrNull { it.id == id }

    /** Closest preset for a part, matched by General MIDI program and transposition. */
    fun forPart(part: Part): Instrument? =
        ALL.firstOrNull { it.program == part.program && it.transposition == part.transposition && it.clef == part.clef }
            ?: ALL.firstOrNull { it.program == part.program && it.transposition == part.transposition }
}
