package com.pintagrama.core.render

import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.StemMode
import com.pintagrama.core.music.Cursor
import com.pintagrama.core.music.Duration
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.Instruments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ScoreLayoutTest {
    private fun layout(score: Score, width: Float = 360f, sp: Float = 10f) = ScoreLayouter.layout(score, width, sp)

    private fun blank(measures: Int = 4, vararg ids: String) =
        Editing.newScore(
            instruments = (ids.ifEmpty { arrayOf("piano") }).map { Instruments.byId(it)!! },
            measures = measures,
        )

    private fun write(s: Score, part: Int, measure: Int, event: Int, midis: List<Int>, d: Duration = Duration()) =
        Editing.write(s, Cursor(part, measure, event), midis.map { NoteHead(it) }, d)!!.score

    private fun staffLines(l: ScoreLayout, sys: Int = 0) =
        l.systems[sys].commands.filterIsInstance<LineCmd>().filter { it.y1 == it.y2 && abs(it.x1 - 11f) < 0.01f }

    @Test
    fun emptyStaffIsDrawnBeforeAnyNote() {
        val l = layout(blank())
        assertEquals(1, l.systems.size)
        assertEquals(5, staffLines(l).size)
        assertTrue(l.systems[0].hits.all { it.isRest })
        assertEquals(1, l.systems[0].hits.count { it.measure == 0 })      // one whole-measure rest each
        assertEquals(4, l.systems[0].measures.size)
    }

    @Test
    fun orchestralScoreStacksStavesAndNamesThem() {
        val s = blank(4, "flute", "clarinet-bb", "cello")
        val l = layout(s)
        assertEquals(15, staffLines(l).size)
        assertEquals(3, l.systems[0].rows.size)
        assertTrue(l.systems[0].rows.map { it.bottom }.zipWithNext().all { (a, b) -> b > a })
        val texts = l.systems[0].commands.filterIsInstance<TextCmd>().map { it.text }
        assertTrue("Flauta" in texts && "Clarinete en Si♭" in texts && "Violonchelo" in texts)
        assertEquals(setOf(0, 1, 2), l.systems[0].slots.map { it.part }.toSet())
        assertTrue(layout(blank(4)).systems[0].height < l.systems[0].height)
    }

    @Test
    fun everyNoteAndEveryChordHeadGetsAHit() {
        var s = blank()
        s = write(s, 0, 0, 0, listOf(60, 64, 67))
        val hits = layout(s).systems[0].hits.filter { !it.isRest }
        assertEquals(3, hits.size)
        assertEquals(setOf(0, 1, 2), hits.map { it.head }.toSet())
        assertTrue(hits.map { it.y }.distinct().size == 3)
    }

    @Test
    fun higherPitchIsDrawnHigher() {
        var s = blank()
        s = write(s, 0, 0, 0, listOf(60))
        s = write(s, 0, 0, 1, listOf(72))
        val hits = layout(s).systems[0].hits.filter { !it.isRest }
        assertTrue(hits[1].y < hits[0].y)
    }

    @Test
    fun e4SitsOnTheBottomLineInTrebleAndG2InBass() {
        val treble = layout(write(blank(), 0, 0, 0, listOf(64))).systems[0]
        assertEquals(treble.rows[0].bottom, treble.hits.first { !it.isRest }.y, 0.01f)
        val bass = layout(write(blank(2, "cello"), 0, 0, 0, listOf(43))).systems[0]
        assertEquals(bass.rows[0].bottom, bass.hits.first { !it.isRest }.y, 0.01f)
    }

    @Test
    fun transposingInstrumentIsDrawnAtItsWrittenPitch() {
        // Sounding Bb3 is written C4 for a Bb clarinet: one ledger line below the treble staff.
        val s = write(blank(2, "clarinet-bb"), 0, 0, 0, listOf(58))
        val sys = layout(s).systems[0]
        assertEquals(sys.rows[0].bottom + 10f, sys.hits.first { !it.isRest }.y, 0.01f)
    }

    @Test
    fun tapHeightMapsBackToPitchAndStaff() {
        val s = write(blank(2, "piano", "cello"), 0, 0, 0, listOf(71))        // B4: middle line of the first staff
        val l = layout(s)
        val hit = l.systems[0].hits.first { !it.isRest }
        assertEquals(34, l.pitchIndexAt(0, 0, hit.y))
        assertEquals(0, l.rowAt(0, hit.y))
        assertEquals(1, l.rowAt(0, l.systems[0].rows[1].bottom - 10f))
        assertEquals(0, l.staffPosition(0, 0, l.systems[0].rows[0].bottom))
        assertEquals(ScoreLayout.MAX_POSITION, l.staffPosition(0, 0, -5000f))
        assertEquals(ScoreLayout.MIN_POSITION, l.staffPosition(0, 0, 5000f))
    }

    @Test
    fun slotsFindTheColumnUnderTheFinger() {
        var s = blank()
        s = write(s, 0, 0, 0, listOf(60))
        val l = layout(s)
        val slot = l.slotAt(0, 0, l.systems[0].hits.first { !it.isRest }.x)!!
        assertEquals(0, slot.measure)
        assertEquals(0, slot.event)
        val rest = l.slotAt(0, 0, l.systems[0].slots.filter { it.measure == 0 }.maxOf { it.right } - 1f)!!
        assertEquals(0, rest.measure)
        assertTrue(rest.event > 0)
        assertEquals(2, l.measureAt(0, l.systems[0].measures[2].left + 2f))
    }

    @Test
    fun fixedBarsPerSystemGiveMeasuresOfEqualWidth() {
        val s = blank(8).copy(barsPerSystem = 3)
        val l = layout(s, width = 600f)
        assertEquals(listOf(3, 3, 2), l.systems.map { it.measures.size })
        val first = l.systems[0].measures.map { it.right - it.left }
        assertTrue(first.all { abs(it - first[0]) < 0.01f })
        // Every system after the first has the same measure width, and the short last one keeps it.
        val second = l.systems[1].measures.map { it.right - it.left }
        val third = l.systems[2].measures.map { it.right - it.left }
        assertTrue(second.all { abs(it - second[0]) < 0.01f })
        assertEquals(second[0], third[0], 0.01f)
    }

    @Test
    fun barsPerSystemIsReducedWhenTheyDoNotFit() {
        val s = blank(8).copy(barsPerSystem = 8)
        val l = layout(s, width = 300f)
        assertTrue(l.systems.all { it.measures.isNotEmpty() })
        assertTrue(l.systems.size > 1)
        assertEquals(8, l.systems.sumOf { it.measures.size })
    }

    @Test
    fun automaticModeWrapsAndKeepsTheMeasureOrder() {
        val l = layout(blank(40), width = 360f)
        assertTrue(l.systems.size > 3)
        assertEquals((0 until 40).toList(), l.systems.flatMap { it.measures.map { m -> m.measure } })
        assertEquals(0, l.systemAt(1f))
        assertEquals(1, l.systemAt(l.systems[0].height + 1f))
        assertEquals(-1, l.systemAt(l.totalHeight + 5f))
    }

    @Test
    fun tinyPagesDoNotLoopForever() {
        val l = layout(blank(6), width = 60f)
        assertEquals(6, l.systems.sumOf { it.measures.size })
    }

    @Test
    fun beamedEighthsShareOneBeamAndQuartersHaveNone() {
        // Full measures, so no rests (which are also drawn as rectangles) get in the way of the count.
        fun fill(type: NoteType, count: Int): Score {
            var s = blank(1)
            var c = Cursor(0, 0, 0)
            repeat(count) {
                val e = Editing.write(s, c, listOf(NoteHead(67)), Duration(type))!!
                s = e.score
                c = e.cursor
            }
            return s
        }
        // Eight eighths in 4/4: one beam per half measure (beats 1-2 and 3-4).
        assertEquals(2, layout(fill(NoteType.EIGHTH, 8)).systems[0].commands.filterIsInstance<RectCmd>().size)
        assertEquals(0, layout(fill(NoteType.QUARTER, 4)).systems[0].commands.filterIsInstance<RectCmd>().size)
    }

    @Test
    fun adjacentChordNotesAreDisplacedSideways() {
        val s = write(blank(), 0, 0, 0, listOf(60, 62))                 // C4 and D4 are a second apart
        val hits = layout(s).systems[0].hits.filter { !it.isRest }
        assertEquals(2, hits.size)
        assertTrue(abs(hits[0].x - hits[1].x) > 8f)
        val third = write(blank(), 0, 0, 0, listOf(60, 64))
        val thirds = layout(third).systems[0].hits.filter { !it.isRest }
        assertEquals(thirds[0].x, thirds[1].x, 0.01f)
    }

    @Test
    fun tupletsShowTheirNumber() {
        val s = write(blank(), 0, 0, 0, listOf(60), Duration(NoteType.EIGHTH, tuplet = 3))
        val texts = layout(s).systems[0].commands.filterIsInstance<TextCmd>().map { it.text }
        assertTrue("3" in texts)
    }

    @Test
    fun marksAreDrawnAboveTheStaff() {
        var s = blank()
        s = Editing.setMark(s, 0, MeasureMark(repeatStart = true, text = "Allegro", tempo = 132))
        s = Editing.setMark(s, 1, MeasureMark(volta = 1, repeatEnd = true, repeatTimes = 3))
        s = Editing.setMark(s, 2, MeasureMark(volta = 2))
        val sys = layout(s).systems[0]
        val texts = sys.commands.filterIsInstance<TextCmd>().map { it.text }
        assertTrue("Allegro" in texts)
        assertTrue("= 132" in texts)
        assertTrue("1." in texts && "2." in texts && "3×" in texts)
        // Repeat dots: two per sign per staff, and the plain score has none besides note heads.
        val plain = layout(blank()).systems[0].commands.filterIsInstance<EllipseCmd>().size
        assertEquals(plain + 4, sys.commands.filterIsInstance<EllipseCmd>().size)
    }

    @Test
    fun dynamicsAndOttavaAreDrawn() {
        var s = blank()
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(84)), Duration(), ottava = 1, dynamic = "ff")!!.score
        val commands = layout(s).systems[0].commands
        assertTrue(commands.filterIsInstance<GlyphCmd>().any { it.text == Glyphs.dynamic("ff") }, "ff en la fuente musical")
        assertTrue("8va" in commands.filterIsInstance<TextCmd>().map { it.text })
    }

    @Test
    fun tieAcrossSystemsIsDrawnOnBothEnds() {
        var s = blank(6).copy(barsPerSystem = 2)
        s = Editing.write(s, Cursor(0, 1, 0), listOf(NoteHead(60)), Duration(NoteType.WHOLE))!!.score    // m1
        s = Editing.toggleTie(s, Cursor(0, 1, 0))!!.score
        s = Editing.write(s, Cursor(0, 2, 0), listOf(NoteHead(60)), Duration(NoteType.WHOLE))!!.score    // m2, next system
        val l = layout(s, width = 600f)
        assertEquals(listOf(2, 2, 2), l.systems.map { it.measures.size })
        val ties0 = l.systems[0].commands.filterIsInstance<PathCmd>().count { it.ops.any { op -> op is PathOp.Quad } }
        val ties1 = l.systems[1].commands.filterIsInstance<PathCmd>().count { it.ops.any { op -> op is PathOp.Quad } }
        assertEquals(1, ties0)
        assertEquals(1, ties1)
    }

    private fun tieCount(l: ScoreLayout) =
        l.systems.sumOf { sys -> sys.commands.filterIsInstance<PathCmd>().count { it.ops.any { op -> op is PathOp.Quad } } }

    @Test
    fun anEighthAtTheEndOfAMeasureCanBeTiedToAWholeNoteInTheNext() {
        var s = blank(3)
        s = write(s, 0, 0, 0, listOf(60), Duration(NoteType.HALF, 1))     // 3 beats
        s = write(s, 0, 0, 1, listOf(60), Duration(NoteType.QUARTER))     // beat 4
        s = Editing.write(s, Cursor(0, 1, 0), listOf(NoteHead(60)), Duration(NoteType.WHOLE))!!.score
        val before = tieCount(layout(s, width = 600f))
        s = Editing.toggleTie(s, Cursor(0, 0, 1))!!.score
        assertEquals(before + 1, tieCount(layout(s, width = 600f)))
    }

    @Test
    fun anEighthThenAWholeNoteInTheSameMeasureTieTogether() {
        var s = blank(3)
        s = write(s, 0, 0, 0, listOf(60), Duration(NoteType.EIGHTH))
        val e = Editing.write(s, Cursor(0, 0, 1), listOf(NoteHead(60)), Duration(NoteType.WHOLE))!!
        s = Editing.toggleTie(e.score, Cursor(0, 0, 0))!!.score
        // eighth -> first piece of the whole note, and the pieces tie on into the next measure
        assertTrue(tieCount(layout(s, width = 600f)) >= 2)
    }

    private fun stemsUp(l: ScoreLayout) =
        l.systems[0].commands.filterIsInstance<LineCmd>().filter { it.x1 == it.x2 && abs(it.width - 1.3f) < .01f }.map { it.y2 < it.y1 }

    /** G5 in the first voice and E4 in the second; with [late] the second voice goes on alone with another E4. */
    private fun twoVoices(mode: StemMode, late: Boolean = false): Score {
        var s = Editing.addVoice(blank(2), 0)!!.copy(stemMode = mode)
        s = write(s, 0, 0, 0, listOf(79))                          // G5: above the middle line
        s = write(s, 1, 0, 0, listOf(64))                          // E4: below it
        if (late) s = write(s, 1, 0, 1, listOf(64))                // and again on beat 2, when the first voice has stopped
        return s
    }

    @Test
    fun aSingleVoiceFollowsThePitchRule() {
        var s = blank(2)
        s = write(s, 0, 0, 0, listOf(79))
        s = write(s, 0, 0, 1, listOf(64))
        assertEquals(listOf(false, true), stemsUp(layout(s)))
    }

    @Test
    fun formalModeKeepsThePitchRuleInEveryVoice() {
        assertEquals(listOf(false, true), stemsUp(layout(twoVoices(StemMode.FORMAL))))
    }

    @Test
    fun autoModeOpposesTheVoicesOnlyWhereTheySoundTogether() {
        assertEquals(listOf(true, false), stemsUp(layout(twoVoices(StemMode.AUTO))))
        // The second note of the lower voice sounds alone, so it follows its pitch (up) instead of the voice.
        assertEquals(listOf(true, false, true), stemsUp(layout(twoVoices(StemMode.AUTO, late = true))))
    }

    @Test
    fun linesKeepTheirBreaksWhileANoteWidensAMeasure() {
        var s = blank(8)
        val first = layout(s, width = 420f)
        val hint = first.lines
        assertTrue(hint.size > 1)
        // Fill the last measure of the first line with eighths: its natural width grows a little.
        val (start, count) = hint.first()
        val last = start + count - 1
        repeat(4) { s = write(s, 0, last, it, listOf(60), Duration(NoteType.EIGHTH)) }
        val kept = ScoreLayouter.layout(s, 420f, 10f, lineHint = hint)
        val loose = ScoreLayouter.layout(s, 420f, 10f)
        assertTrue(kept.lines.first().second >= loose.lines.first().second)
        assertEquals(hint.first(), kept.lines.first())
    }

    private fun sharps(l: ScoreLayout) = l.systems.sumOf { s -> s.commands.filterIsInstance<GlyphCmd>().count { it.text == "" } }

    @Test
    fun anAccidentalHoldsForEveryVoiceOfTheStaff() {
        var s = Editing.addVoice(blank(2), 0)!!
        s = write(s, 0, 0, 0, listOf(66))                          // F#4 on beat 1, first voice
        s = write(s, 1, 0, 0, listOf(55))                          // G3 on beat 1, second voice
        s = write(s, 1, 0, 1, listOf(66))                          // F#4 on beat 2, second voice: no sharp again
        assertEquals(1, sharps(layout(s)))
    }

    @Test
    fun aNoteTiedIntoAMeasureDoesNotCarryItsAccidentalToTheNextNotes() {
        var s = blank(3)
        s = write(s, 0, 0, 0, listOf(66), Duration(NoteType.WHOLE))
        s = Editing.toggleTie(s, Cursor(0, 0, 0))!!.score
        s = write(s, 0, 1, 0, listOf(66))                          // tied: no sharp
        s = write(s, 0, 1, 1, listOf(66))                          // the sharp is written again
        assertEquals(2, sharps(layout(s, width = 600f)))
    }

    @Test
    fun locateFindsAnEventForScrolling() {
        var s = blank(40)
        s = write(s, 0, 30, 0, listOf(60))
        val l = layout(s)
        val (sys, y) = assertNotNull(l.locate(0, 30, 0))
        assertTrue(sys > 0 && y > l.systemTop(sys))
    }

    // ----------------------------------------------------------- tablature

    private fun guitarScore(display: com.pintagrama.core.model.StaffDisplay? = null): Score {
        var s = Editing.newScore(instruments = listOf(Instruments.byId("guitar-steel")!!), measures = 2)
        if (display != null) s = Editing.setStaffDisplay(s, 0, display)
        return s
    }

    @Test
    fun guitarShowsNotationAndTablatureWithSixStrings() {
        val l = layout(guitarScore())
        val rows = l.systems[0].rows
        assertEquals(listOf(false, true), rows.map { it.tab })
        assertEquals(listOf(5, 6), rows.map { it.lines })
        assertTrue(rows[1].top > rows[0].bottom)
        assertEquals(11, staffLines(l).size)               // 5 staff lines + 6 strings
        val letters = l.systems[0].commands.filterIsInstance<TextCmd>().map { it.text }
        assertTrue(listOf("T", "A", "B").all { it in letters })
    }

    @Test
    fun fretNumbersSitOnTheirStringsAndMatchTheNotation() {
        var s = guitarScore()
        s = write(s, 0, 0, 0, listOf(64))                                  // E4: the open high string
        val sys = layout(s).systems[0]
        val fret = sys.hits.first { it.tab && !it.isRest }
        assertEquals(5, fret.string)
        assertEquals(0, fret.fret)
        assertEquals(sys.rows[1].bottom - 5 * sys.rows[1].lineGap, fret.y, 0.01f)
        val staffHit = sys.hits.first { !it.tab && !it.isRest }
        assertEquals(fret.x, staffHit.x, 0.01f)                           // same column as the notehead
        assertTrue(sys.commands.filterIsInstance<TextCmd>().any { it.text == "0" })
    }

    @Test
    fun tablatureOnlyShowsRhythmWithStems() {
        var s = guitarScore(com.pintagrama.core.model.StaffDisplay.TAB)
        s = write(s, 0, 0, 0, listOf(55), Duration(NoteType.EIGHTH))
        val sys = layout(s).systems[0]
        assertEquals(listOf(true), sys.rows.map { it.tab })
        val stems = sys.commands.filterIsInstance<LineCmd>().filter { it.x1 == it.x2 && it.y2 > sys.rows[0].bottom }
        assertTrue(stems.isNotEmpty())
    }

    @Test
    fun staffOnlyHidesTheTablature() {
        val sys = layout(guitarScore(com.pintagrama.core.model.StaffDisplay.STAFF)).systems[0]
        assertEquals(listOf(false), sys.rows.map { it.tab })
    }

    @Test
    fun tabRowsMapTapsToStringsAndSlots() {
        val l = layout(write(guitarScore(), 0, 0, 0, listOf(64)))
        val tabRow = l.systems[0].rows.indexOfFirst { it.tab }
        val y3 = l.yOfString(0, tabRow, 3)
        assertEquals(tabRow, l.rowAt(0, y3))
        assertEquals(3, l.tabStringAt(0, tabRow, y3))
        assertEquals(5, l.tabStringAt(0, tabRow, -500f))
        assertEquals(0, l.tabStringAt(0, tabRow, 5000f))
        val slot = l.slotAt(0, tabRow, l.systems[0].hits.first { it.tab && !it.isRest }.x)!!
        assertTrue(slot.tab)
        assertEquals(0, slot.event)
        // A notation row answers with notation slots only.
        assertTrue(!l.slotAt(0, 0, 100f)!!.tab)
    }

    @Test
    fun orchestraWithGuitarStacksRowsInOrder() {
        val s = Editing.newScore(
            instruments = listOf(Instruments.byId("guitar-steel")!!, Instruments.byId("flute")!!, Instruments.byId("bass-electric")!!),
            measures = 2,
        )
        val rows = layout(s).systems[0].rows
        assertEquals(listOf(0 to false, 0 to true, 1 to false, 2 to false, 2 to true), rows.map { it.part to it.tab })
        assertEquals(listOf(5, 6, 5, 5, 4), rows.map { it.lines })
        assertTrue(rows.zipWithNext().all { (a, b) -> b.top > a.bottom })
    }

    @Test
    fun locateFindsTheNotationStaffFirst() {
        val l = layout(write(guitarScore(), 0, 1, 0, listOf(64)))
        val (_, y) = assertNotNull(l.locate(0, 1, 0))
        val sys = l.systems[0]
        assertEquals(sys.hits.first { it.measure == 1 && !it.tab }.y, y - l.systemTop(0), 0.01f)
    }

    @Test
    fun everyClefIsDrawnAndPutsTheNotesWhereItsBottomLineSays() {
        for (clef in com.pintagrama.core.model.Clef.entries) {
            var s = Editing.setClef(blank(), 0, clef)
            // The note on the bottom line of this clef.
            val bottomMidi = (clef.bottomIndex / 7 + 1) * 12 + intArrayOf(0, 2, 4, 5, 7, 9, 11)[clef.bottomIndex % 7]
            s = write(s, 0, 0, 0, listOf(bottomMidi))
            val l = layout(s)
            assertTrue(l.systems[0].commands.isNotEmpty(), clef.name)
            val head = l.systems[0].hits.first { !it.isRest }
            val bottomLineY = l.systems[0].rows[0].bottom
            assertEquals(bottomLineY, head.y, 0.6f, "${clef.name}: la nota debe estar sobre la línea inferior")
        }
    }

    @Test
    fun theGapBetweenStavesGrowsWithNotesOnManyLedgerLines() {
        fun gap(s: Score): Float {
            val rows = layout(s).systems[0].rows
            return rows[1].top - rows[0].bottom
        }
        val plain = write(write(blank(2, "flute", "flute"), 0, 0, 0, listOf(72)), 1, 0, 0, listOf(72))
        val high = write(plain, 1, 0, 0, listOf(100))       // far above the lower staff: its ledger lines reach the upper one
        val low = write(plain, 0, 0, 0, listOf(40))         // far below the upper staff
        assertTrue(gap(high) > gap(plain) + 10f, "arriba: ${gap(high)} frente a ${gap(plain)}")
        assertTrue(gap(low) > gap(plain) + 10f, "abajo: ${gap(low)} frente a ${gap(plain)}")
    }

    @Test
    fun theClefGlyphsDifferByFamily() {
        val g = Glyphs.clef(com.pintagrama.core.model.Clef.TREBLE, 0f, 40f, 10f)
        val c = Glyphs.clef(com.pintagrama.core.model.Clef.ALTO, 0f, 40f, 10f)
        val f = Glyphs.clef(com.pintagrama.core.model.Clef.BASS, 0f, 40f, 10f)
        val p = Glyphs.clef(com.pintagrama.core.model.Clef.PERCUSSION, 0f, 40f, 10f)
        assertEquals(4, listOf(g, c, f, p).distinct().size)
        // Octave clefs use the glyph with the small 8.
        val octave = Glyphs.clef(com.pintagrama.core.model.Clef.TREBLE_8VB, 0f, 40f, 10f)
        assertTrue(octave.single() is GlyphCmd && octave != g)
    }

    // ------------------------------------------------------------------ voices

    private fun twoVoices(): Score {
        var s = Editing.addVoice(blank(2, "piano", "flute"), 0)!!             // piano (parts 0 and 1), flute (part 2)
        s = write(s, 0, 0, 0, listOf(72))                                      // upper voice: C5
        s = write(s, 1, 0, 0, listOf(60))                                      // lower voice: C4
        return s
    }

    @Test
    fun voicesShareTheStaffOfTheirInstrument() {
        val l = layout(twoVoices())
        assertEquals(2, l.systems[0].rows.size, "una pauta para el piano y otra para la flauta")
        assertEquals(listOf(0, 1), l.systems[0].rows[0].voices)
        assertEquals(listOf(2), l.systems[0].rows[1].voices)
        assertEquals(10, staffLines(l).size)
    }

    @Test
    fun everyVoiceHasItsOwnNotesColourAndStemDirection() {
        val l = layout(twoVoices())
        val cmds = l.systems[0].commands
        assertTrue(cmds.any { it is InkCmd && it.voice == 1 }, "la primera voz lleva su color")
        assertTrue(cmds.any { it is InkCmd && it.voice == 2 }, "y la segunda el suyo")
        assertTrue(cmds.any { it is InkCmd && it.voice == 0 }, "y se vuelve a la tinta normal")
        val noteHits = l.systems[0].hits.filter { !it.isRest && it.measure == 0 }
        assertEquals(setOf(0, 1), noteHits.map { it.part }.toSet())
        // Upper voice stems go up from the head, lower voice stems go down.
        val up = noteHits.first { it.part == 0 }
        val down = noteHits.first { it.part == 1 }
        val stems = cmds.filterIsInstance<LineCmd>().filter { it.x1 == it.x2 && Math.abs(it.y2 - it.y1) > 2.5f * l.sp }
        assertTrue(stems.any { Math.abs(it.y1 - up.y) < 0.1f * l.sp && it.y2 < up.y }, "plica hacia arriba")
        assertTrue(stems.any { Math.abs(it.y1 - down.y) < 0.1f * l.sp && it.y2 > down.y }, "plica hacia abajo")
    }

    @Test
    fun anEmptyVoiceKeepsFaintRestsThatCanBeTapped() {
        var s = Editing.addVoice(blank(2, "piano"), 0)!!
        s = write(s, 0, 0, 0, listOf(72))
        val l = layout(s)
        assertTrue(l.systems[0].commands.any { it is InkCmd && it.ghost && it.voice == 2 })
        val rest = l.systems[0].hits.first { it.part == 1 && it.isRest && it.measure == 1 }
        val near = l.hitNear(0, 0, rest.x, rest.y, 3f * l.sp)
        assertNotNull(near)
    }

    @Test
    fun aTapIsAssignedToTheVoiceThatWasAskedFor() {
        val l = layout(twoVoices())
        val x = l.systems[0].slots.first { it.part == 1 && it.measure == 1 }.centerX
        assertEquals(1, l.slotAt(0, 0, x, part = 1)!!.part)
        assertEquals(0, l.slotAt(0, 0, x)!!.part)
        assertEquals(0, l.slotAt(0, 0, x, part = 2)!!.part, "una parte de otro pentagrama no vale")
    }

    @Test
    fun theNamesOfTheStavesIgnoreVoices() {
        val l = layout(Editing.addVoice(blank(2, "piano"), 0)!!)
        val names = l.systems[0].commands.filterIsInstance<TextCmd>().filter { it.text == "Piano" }
        assertEquals(0, names.size, "con un solo pentagrama no se escribe el nombre")
    }
}
