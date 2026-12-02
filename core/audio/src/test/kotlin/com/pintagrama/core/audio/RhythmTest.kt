package com.pintagrama.core.audio

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.music.Playback
import com.pintagrama.core.music.Timeline
import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RhythmTest {
    private val q = TICKS_PER_QUARTER

    /** A note starting at [beat] (in beats, at 120 bpm: 0.5 s per beat) lasting [beats]. */
    private fun n(midi: Int, beat: Double, beats: Double, offset: Double = 0.0, shorten: Double = 0.0) =
        DetectedNote(1.0 + beat * 0.5 + offset, 1.0 + (beat + beats) * 0.5 + offset - shorten, midi, 90)

    private fun events(score: Score, measure: Int = 0) =
        Timeline.events(score.parts[0].measures[measure], score.time.measureTicks)

    private val bpm120 = QuantizeOptions(bpm = 120)

    // ---------------------------------------------------------------- rhythm

    @Test
    fun quarterNotesBecomeQuarterNotes() {
        val s = Quantizer.toScore(listOf(n(60, 0.0, 1.0), n(62, 1.0, 1.0), n(64, 2.0, 1.0), n(65, 3.0, 1.0)), bpm120)
        assertEquals(120, s.tempo)
        val e = events(s).filter { !it.isRest }
        assertEquals(listOf(60, 62, 64, 65), e.map { it.notes[0].midi })
        assertTrue(e.all { it.type == NoteType.QUARTER && it.dots == 0 })
    }

    @Test
    fun humanTimingIsSnappedToTheGrid() {
        val rnd = Random(3)
        val notes = (0 until 8).map { i -> n(60 + i, i.toDouble(), 1.0, offset = rnd.nextGaussian() * 0.02, shorten = 0.04) }
        val s = Quantizer.toScore(notes, bpm120)
        val all = (0 until 2).flatMap { events(s, it) }.filter { !it.isRest }
        assertEquals(8, all.size)
        assertTrue(all.all { it.type == NoteType.QUARTER }, "ritmo: ${all.map { "${it.type}/${it.dots}" }}")
    }

    @Test
    fun eighthsAndDottedRhythmsAreRecognised() {
        // Dotted quarter + eighth, then two eighths and a quarter.
        val s = Quantizer.toScore(
            listOf(n(60, 0.0, 1.5), n(62, 1.5, 0.5), n(64, 2.0, 0.5), n(65, 2.5, 0.5), n(67, 3.0, 1.0)), bpm120,
        )
        val e = events(s).filter { !it.isRest }
        assertEquals(listOf(NoteType.QUARTER, NoteType.EIGHTH, NoteType.EIGHTH, NoteType.EIGHTH, NoteType.QUARTER), e.map { it.type })
        assertEquals(1, e[0].dots)
    }

    @Test
    fun gapsBecomeRests() {
        val s = Quantizer.toScore(listOf(n(60, 0.0, 1.0), n(62, 2.0, 1.0)), bpm120)
        val e = events(s)
        assertEquals(60, e[0].notes[0].midi)
        assertTrue(e[1].isRest && e[1].ticks == q)
        assertEquals(62, e[2].notes[0].midi)
    }

    @Test
    fun aNoteCrossingTheBarlineIsSplitAndTied() {
        // A dotted half starting on beat 3 of 4/4.
        val s = Quantizer.toScore(listOf(n(60, 0.0, 1.0), n(62, 1.0, 1.0), n(64, 2.0, 3.0)), bpm120)
        val m0 = events(s, 0).filter { !it.isRest }
        val m1 = events(s, 1).filter { !it.isRest }
        assertEquals(64, m0.last().notes[0].midi)
        assertTrue(m0.last().notes[0].tieToNext)
        assertEquals(64, m1.first().notes[0].midi)
        assertEquals(q, m1.first().ticks)
        assertTrue(!m1.first().notes[0].tieToNext)
    }

    @Test
    fun syncopationIsBrokenAtTheBeatsInsteadOfOneConfusingNote() {
        // A quarter note starting on the "and" of beat 1: eighth tied to eighth across the beat.
        val s = Quantizer.toScore(listOf(n(60, 0.0, 0.5), n(62, 0.5, 1.0), n(64, 1.5, 0.5)), bpm120)
        val e = events(s).filter { !it.isRest }
        assertEquals(listOf(NoteType.EIGHTH, NoteType.EIGHTH, NoteType.EIGHTH, NoteType.EIGHTH), e.map { it.type })
        assertTrue(e[1].notes[0].tieToNext)
        assertEquals(62, e[2].notes[0].midi)
    }

    @Test
    fun tripletsAreWrittenOnlyWhenAskedFor() {
        val third = 1.0 / 3.0
        val notes = listOf(n(60, 0.0, third), n(62, third, third), n(64, 2 * third, third), n(65, 1.0, 1.0))
        val with = Quantizer.toScore(notes, QuantizeOptions(bpm = 120, triplets = true))
        val e = events(with).filter { !it.isRest }
        assertEquals(3, e.count { it.tuplet != null })
        assertEquals(listOf(60, 62, 64), e.filter { it.tuplet != null }.map { it.notes[0].midi })
        assertEquals(1, e.filter { it.tuplet != null }.map { it.tuplet!!.group }.distinct().size)
        assertEquals(q, e.filter { it.tuplet != null }.sumOf { it.ticks })
        val without = Quantizer.toScore(notes, QuantizeOptions(bpm = 120, triplets = false))
        assertTrue(events(without).none { it.tuplet != null })
    }

    @Test
    fun chordsAndOverlapsKeepEveryNote() {
        val chord = Quantizer.toScore(listOf(n(60, 0.0, 2.0), n(64, 0.0, 2.0), n(67, 0.0, 2.0)), bpm120)
        val e = events(chord).first()
        assertEquals(listOf(60, 64, 67), e.notes.map { it.midi })
        assertEquals(2 * q, e.ticks)

        // C held for two beats with an E added on the second.
        val overlap = Quantizer.toScore(listOf(n(60, 0.0, 2.0), n(64, 1.0, 1.0)), bpm120)
        val ev = events(overlap).filter { !it.isRest }
        assertEquals(listOf(listOf(60), listOf(60, 64)), ev.map { it.notes.map { h -> h.midi } })
        assertTrue(ev[0].notes[0].tieToNext)
    }

    @Test
    fun repeatedNotesAreNotMergedIntoOne() {
        val s = Quantizer.toScore(listOf(n(60, 0.0, 1.0), n(60, 1.0, 1.0), n(60, 2.0, 1.0)), bpm120)
        val e = events(s).filter { !it.isRest }
        assertEquals(3, e.size)
        assertTrue(e.none { it.notes[0].tieToNext })
    }

    @Test
    fun theEighthGridIgnoresSixteenthDetail() {
        val notes = listOf(n(60, 0.0, 0.25), n(62, 0.25, 0.75), n(64, 1.0, 1.0))
        val sixteenth = Quantizer.toScore(notes, QuantizeOptions(bpm = 120, grid = Grid.SIXTEENTH))
        assertEquals(NoteType.SIXTEENTH, events(sixteenth).first().type)
        val eighth = Quantizer.toScore(notes, QuantizeOptions(bpm = 120, grid = Grid.EIGHTH))
        assertTrue(events(eighth).all { it.ticks % (q / 2) == 0 })
    }

    @Test
    fun otherMeterGroupsTheMeasures() {
        val notes = (0 until 6).map { n(60, it * 1.0, 1.0) }
        val s = Quantizer.toScore(notes, QuantizeOptions(bpm = 120, time = TimeSignature(3, 4)))
        assertEquals(3, events(s, 0).count { !it.isRest })
        assertEquals(3, events(s, 1).count { !it.isRest })
    }

    @Test
    fun theScoreIsAlwaysConsistent() {
        val s = Quantizer.toScore(listOf(n(60, 0.3, 4.7), n(72, 2.2, 0.4)), bpm120)
        s.parts[0].measures.forEachIndexed { i, _ ->
            assertEquals(s.time.measureTicks, events(s, i).sumOf { it.ticks }, "compás $i")
        }
        assertEquals(s.parts[0].measures.size, s.marks.size)
    }

    @Test
    fun noNotesGiveAnEmptyScoreReadyToEdit() {
        val s = Quantizer.toScore(emptyList())
        assertTrue(s.measureCount >= 1)
        assertTrue(s.parts[0].measures.all { it.events.isEmpty() })
    }

    @Test
    fun theWrittenScorePlaysBackWhereTheNotesWere() {
        val notes = listOf(n(60, 0.0, 1.0), n(62, 1.0, 1.0), n(64, 2.0, 2.0))
        val plan = Playback.plan(Quantizer.toScore(notes, bpm120))
        assertEquals(listOf(0.0, 0.5, 1.0), plan.notes.map { it.startSec })
        assertEquals(1.0, plan.notes.last().durationSec, 0.01)
    }

    // ---------------------------------------------------------- tempo and key

    @Test
    fun tempoIsFoundFromTheOnsets() {
        // Four-beat bars of quarter, two eighths, quarter, quarter, played with a little human unsteadiness.
        val bar = doubleArrayOf(1.0, 0.5, 0.5, 1.0, 1.0)
        for (bpm in listOf(70, 76, 92, 100, 112, 125)) {
            val beat = 60.0 / bpm
            val rnd = Random(bpm.toLong())
            val onsets = buildList {
                var t = 0.5
                repeat(6) { for (d in bar) { add(t + rnd.nextGaussian() * 0.012); t += d * beat } }
            }
            val found = TempoEstimator.estimate(onsets)
            assertNotNull(found)
            assertTrue(abs(found - bpm) <= 3, "tempo $bpm: $found")
        }
    }

    @Test
    fun tooFewOnsetsGiveNoTempo() {
        assertNull(TempoEstimator.estimate(listOf(0.0, 0.5, 1.0)))
    }

    @Test
    fun quantizingWithoutATempoUsesTheEstimatedOne() {
        val notes = (0 until 12).map { i -> DetectedNote(0.5 + i * 0.5, 0.5 + i * 0.5 + 0.4, 60 + i % 5, 90) }   // 120 bpm
        val s = Quantizer.toScore(notes)
        assertTrue(abs(s.tempo - 120) <= 4 || abs(s.tempo - 60) <= 2, "tempo ${s.tempo}")
    }

    @Test
    fun theKeySignatureComesFromTheNotesUsed() {
        fun melody(vararg pcs: Int) = pcs.mapIndexed { i, pc -> DetectedNote(i * 0.5, i * 0.5 + 0.4, 60 + pc, 90) }
        assertEquals(0, KeyEstimator.estimate(melody(0, 2, 4, 5, 7, 9, 11, 0, 4, 7, 0)))            // C major
        assertEquals(1, KeyEstimator.estimate(melody(7, 9, 11, 0, 2, 4, 6, 7, 11, 2, 7)))            // G major (F#)
        assertEquals(-3, KeyEstimator.estimate(melody(3, 5, 7, 8, 10, 0, 2, 3, 7, 10, 3)))           // Eb major
        assertEquals(-1, KeyEstimator.estimate(melody(2, 4, 5, 7, 9, 10, 1, 2, 5, 9, 2, 2, 9)))      // D minor: one flat
        assertEquals(0, KeyEstimator.estimate(emptyList()))
    }

    @Test
    fun lowMusicGetsTheBassClef() {
        val low = (0 until 6).map { n(40 + it, it.toDouble(), 1.0) }
        assertEquals(Clef.BASS, Quantizer.toScore(low, bpm120).parts[0].clef)
        val high = (0 until 6).map { n(72 + it, it.toDouble(), 1.0) }
        assertEquals(Clef.TREBLE, Quantizer.toScore(high, bpm120).parts[0].clef)
    }

    @Test
    fun alignedSplittingBreaksLongNotesAtTheBeats() {
        // Five beats starting on beat 2 of 4/4 cannot be one note: quarter, half, then the rest of the next measure.
        val cap = 4 * q
        val pieces = Quantizer.splitAligned(q, 3 * q, cap)
        assertEquals(listOf(q, 2 * q), pieces.map { it.ticks })
        assertEquals(listOf(3 * q), Quantizer.splitAligned(0, 3 * q, cap).map { it.ticks })    // dotted half from the barline
    }
}
