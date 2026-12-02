package com.pintagrama.core.model

import kotlinx.serialization.Serializable

/**
 * Resolution of the internal time grid: 1680 = 2^4 * 3 * 5 * 7, so triplets, quintuplets and
 * septuplets of every written value land on whole ticks.
 */
const val TICKS_PER_QUARTER = 1680

@Serializable
enum class NoteType(val ticks: Int) {
    WHOLE(4 * TICKS_PER_QUARTER),
    HALF(2 * TICKS_PER_QUARTER),
    QUARTER(TICKS_PER_QUARTER),
    EIGHTH(TICKS_PER_QUARTER / 2),
    SIXTEENTH(TICKS_PER_QUARTER / 4),
}

/** The symbol of a clef: which note it fixes on which line. */
enum class ClefSign { G, F, C, PERCUSSION }

/**
 * Every clef in common use. [bottomIndex] is the diatonic index (7 per octave, C0 = 0, so E4 = 30) of the note on the
 * bottom line; the staff shows every pitch relative to it. [line] counts the staff lines from the bottom (1..5) and
 * [octaveShift] is -1/+1 for the clefs written with an 8 below/above. [label] is the name shown to the player.
 *
 * The names TREBLE and BASS are stored in saved scores and must keep their meaning.
 */
@Serializable
enum class Clef(
    val sign: ClefSign,
    val line: Int,
    val octaveShift: Int,
    val bottomIndex: Int,
    val label: String,
) {
    TREBLE(ClefSign.G, 2, 0, 30, "Sol"),
    BASS(ClefSign.F, 4, 0, 18, "Fa"),
    ALTO(ClefSign.C, 3, 0, 24, "Do en 3.ª (alto)"),
    TENOR(ClefSign.C, 4, 0, 22, "Do en 4.ª (tenor)"),
    SOPRANO(ClefSign.C, 1, 0, 28, "Do en 1.ª (soprano)"),
    MEZZO_SOPRANO(ClefSign.C, 2, 0, 26, "Do en 2.ª (mezzosoprano)"),
    BARITONE(ClefSign.F, 3, 0, 20, "Fa en 3.ª (barítono)"),
    TREBLE_8VB(ClefSign.G, 2, -1, 23, "Sol con 8 abajo"),
    TREBLE_8VA(ClefSign.G, 2, 1, 37, "Sol con 8 arriba"),
    BASS_8VB(ClefSign.F, 4, -1, 11, "Fa con 8 abajo"),
    PERCUSSION(ClefSign.PERCUSSION, 3, 0, 18, "Percusión");

    /**
     * Staff positions (0 = bottom line, 1 = first space...) of the accidentals of a key signature with [count] sharps
     * or flats, in the usual order (F C G D A E B / B E A D G C F). Each lands inside the staff, in the octave that the
     * engraving of that clef family uses.
     */
    fun keySignaturePositions(sharps: Boolean, count: Int): List<Int> {
        val steps = if (sharps) intArrayOf(3, 0, 4, 1, 5, 2, 6) else intArrayOf(6, 2, 5, 1, 4, 0, 3)
        val start = when (sign) {
            ClefSign.G -> if (sharps) 3 else 1
            ClefSign.F, ClefSign.PERCUSSION -> if (sharps) 1 else 0
            ClefSign.C -> if (sharps) 2 else 0
        }
        val bottomStep = Math.floorMod(bottomIndex, 7)
        return List(count.coerceIn(0, 7)) { k -> start + Math.floorMod(steps[k] - bottomStep - start, 7) }
    }
}

@Serializable
data class TimeSignature(val beats: Int, val beatType: Int) {
    /** Length of one measure in ticks. */
    val measureTicks: Int get() = beats * 4 * TICKS_PER_QUARTER / beatType

    /** Ticks per beat for beaming: compound meters (6/8, 9/8, 12/8) group by dotted quarter. */
    val beamGroupTicks: Int
        get() = if (beatType == 8 && beats % 3 == 0) 3 * TICKS_PER_QUARTER / 2
        else 4 * TICKS_PER_QUARTER / beatType
}

/**
 * [actual] notes are played in the time of [normal] (3:2 is a triplet). [group] identifies the
 * tuplet inside its measure (the start tick of its first member) so neighbours are not confused.
 */
@Serializable
data class Tuplet(val actual: Int, val normal: Int, val group: Int = 0)

/**
 * One pitch inside an event, always stored as *sounding* (concert) MIDI pitch.
 *
 * @property alter explicit accidental (-1, 0, 1); null means "spell from the key signature".
 * @property tieToNext the note is tied to the same pitch in the following event.
 */
@Serializable
data class NoteHead(
    val midi: Int,
    val alter: Int? = null,
    val tieToNext: Boolean = false,
    /**
     * String this note is played on (0 = bottom line of the tablature), chosen by the player when writing
     * in tablature. Null lets the app pick the string that keeps the hand moving least.
     */
    val string: Int? = null,
)

/**
 * A rhythmic event of one staff: a rest (no [notes]) or a note/chord (several [notes] sounding together).
 *
 * @property grace small ornamental notes played just before this event; they take no written time.
 * @property dynamic marking such as "p", "mf", "ff" that applies from this event onward.
 * @property ottava -1/0/+1: the staff shows this event an octave higher (8va, -1 sounds lower) or lower.
 */
@Serializable
data class Event(
    val type: NoteType = NoteType.QUARTER,
    val dots: Int = 0,
    val tuplet: Tuplet? = null,
    val notes: List<NoteHead> = emptyList(),
    val grace: List<NoteHead> = emptyList(),
    val dynamic: String? = null,
    val ottava: Int = 0,
) {
    val isRest: Boolean get() = notes.isEmpty()

    /** Written duration, ignoring any tuplet. */
    val baseTicks: Int get() = type.ticks * ((1 shl (dots + 1)) - 1) / (1 shl dots)

    /** Real duration in ticks. */
    val ticks: Int get() = tuplet?.let { baseTicks * it.normal / it.actual } ?: baseTicks
}

/**
 * Events of one staff in one measure, in time order. They always add up to the measure length;
 * an empty list stands for a measure that is entirely rest (a freshly created, empty measure).
 */
@Serializable
data class Measure(val events: List<Event> = emptyList())

/** What a staff of an instrument with strings looks like: notation, tablature, or both stacked. */
@Serializable
enum class StaffDisplay { STAFF, BOTH, TAB }

@Serializable
data class Part(
    val name: String = "Piano",
    /** General MIDI program (0..127) used for playback. */
    val program: Int = 0,
    val clef: Clef = Clef.TREBLE,
    /** Semitones added to the sounding pitch to get the written pitch (Bb clarinet = +2). */
    val transposition: Int = 0,
    val volume: Int = 100,
    val measures: List<Measure> = emptyList(),
    /**
     * Open-string pitches (MIDI) from the bottom line of the tablature to the top one. Empty means the
     * instrument has no tablature. Not necessarily ascending: a ukulele's G string is higher than its C.
     */
    val tuning: List<Int> = emptyList(),
    /** Fret the capo is on (0 = none); every string sounds this many semitones higher. */
    val capo: Int = 0,
    val display: StaffDisplay = StaffDisplay.STAFF,
    /**
     * 0 for a part that owns a staff. 1..3 for an extra voice written on the staff of the nearest part before it that
     * has voice 0: it is a part of its own (its own events, edited and played like any other) that the score shows on
     * the same five lines, in its own colour. Voices copy the instrument, clef, tuning and capo of their staff.
     */
    val voice: Int = 0,
)

enum class Jump { DA_CAPO, DAL_SEGNO, DA_CAPO_AL_FINE, DA_CAPO_AL_CODA, DAL_SEGNO_AL_FINE, DAL_SEGNO_AL_CODA }

enum class Anchor { SEGNO, CODA, TO_CODA, FINE }

/**
 * How stems are directed. FORMAL follows the pitch rule only (notes below the middle line up, the others down).
 * AUTO does the same, but where two voices of a staff sound together the first one goes up and the others alternate
 * down/up so that their stems do not collide.
 */
enum class StemMode { AUTO, FORMAL }

/**
 * Things that belong to a measure of the whole score rather than to one staff.
 *
 * @property repeatTimes how many times a section ending here is played in total (2 or 3).
 * @property volta number of the ending (1st, 2nd...) this measure belongs to, 0 for none.
 * @property text expression or tempo word shown above the measure ("Allegro", "rit.").
 * @property tempo new tempo in quarter notes per minute starting at this measure.
 */
@Serializable
data class MeasureMark(
    val repeatStart: Boolean = false,
    val repeatEnd: Boolean = false,
    val repeatTimes: Int = 2,
    val volta: Int = 0,
    val jump: Jump? = null,
    val anchor: Anchor? = null,
    val text: String? = null,
    val tempo: Int? = null,
)

@Serializable
data class Score(
    val title: String = "Sin título",
    val composer: String = "",
    /** Frequency of A4 in Hz; 440 is standard, 442 is common in orchestras. */
    val tuningHz: Double = 440.0,
    /** Key signature of the sounding (concert) score: sharps positive, flats negative. */
    val fifths: Int = 0,
    val time: TimeSignature = TimeSignature(4, 4),
    val tempo: Int = 100,
    /** Fixed number of measures per line, or 0 to fill each line automatically. */
    val barsPerSystem: Int = 0,
    val stemMode: StemMode = StemMode.AUTO,
    val parts: List<Part> = listOf(Part()),
    /** One entry per measure. */
    val marks: List<MeasureMark> = emptyList(),
) {
    val measureCount: Int get() = marks.size
    fun mark(measure: Int): MeasureMark = marks.getOrElse(measure) { MeasureMark() }
}
