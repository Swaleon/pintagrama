package com.pintagrama.core.io

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.NoteType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MusicXmlTest {
    @Test
    fun richScoreSurvivesARoundTrip() {
        val original = TestScores.rich()
        val back = MusicXml.import(MusicXml.export(original))
        val a = TestScores.signature(original)
        val b = TestScores.signature(back)
        assertEquals(a.size, b.size, "distinto número de líneas")
        a.zip(b).forEach { (x, y) ->
            // Tuning is not part of MusicXML, so it is excluded from the header comparison.
            if (!x.startsWith("tuning=")) assertEquals(x, y)
        }
        assertEquals(original.parts.size, back.parts.size)
    }

    @Test
    fun exportDeclaresTranspositionAndStructure() {
        val xml = MusicXml.export(TestScores.rich())
        assertTrue("<transpose><chromatic>-2</chromatic></transpose>" in xml)
        assertTrue("<repeat direction=\"forward\"/>" in xml)
        assertTrue("<repeat direction=\"backward\" times=\"3\"/>" in xml)
        assertTrue("<ending number=\"1\" type=\"start\"/>" in xml)
        assertTrue("<time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes>" in xml)
        assertTrue("<chord/>" in xml)
        assertTrue("<grace slash=\"yes\"/>" in xml)
        assertTrue("<dynamics><mf/></dynamics>" in xml)
        assertTrue("<octave-shift type=\"down\" size=\"8\"/>" in xml)
        assertTrue("<tie type=\"start\"/>" in xml && "<tie type=\"stop\"/>" in xml)
        assertTrue("Prueba &amp; &lt;test&gt;" in xml)
    }

    @Test
    fun clarinetIsWrittenAWholeToneAboveItsSoundingPitch() {
        val xml = MusicXml.export(TestScores.rich())
        val clarinetPart = xml.substringAfter("<part id=\"P2\">")
        // Sounding Bb3 (58) is written C4 for the Bb clarinet.
        assertTrue("<step>C</step><octave>4</octave>" in clarinetPart)
    }

    @Test
    fun importUsesDurationsAcrossDivisionsAndKeepsKeyAndClef() {
        val xml = """
            <score-partwise version="3.1">
              <part-list><score-part id="P1"><part-name>Flauta</part-name>
                <midi-instrument id="x"><midi-program>74</midi-program></midi-instrument></score-part></part-list>
              <part id="P1"><measure number="1">
                <attributes><divisions>1</divisions><key><fifths>1</fifths></key>
                  <time><beats>4</beats><beat-type>4</beat-type></time><clef><sign>F</sign><line>4</line></clef></attributes>
                <note><pitch><step>F</step><alter>1</alter><octave>3</octave></pitch><duration>2</duration><type>half</type></note>
                <note><rest/><duration>1</duration><type>quarter</type></note>
                <note><pitch><step>C</step><octave>4</octave></pitch><duration>1</duration><type>quarter</type></note>
              </measure></part>
            </score-partwise>
        """.trimIndent()
        val s = MusicXml.import(xml)
        assertEquals(1, s.fifths)
        assertEquals(Clef.BASS, s.parts[0].clef)
        assertEquals(73, s.parts[0].program)
        assertEquals("Flauta", s.parts[0].name)
        val ev = s.parts[0].measures[0].events
        assertEquals(NoteType.HALF, ev[0].type)
        assertEquals(54, ev[0].notes[0].midi)
        assertTrue(ev[1].isRest)
        assertEquals(60, ev[2].notes[0].midi)
    }

    @Test
    fun chordsGraceNotesAndSecondVoicesAreHandled() {
        val xml = """
            <score-partwise><part-list/><part id="P1"><measure number="1">
              <attributes><divisions>2</divisions></attributes>
              <note><grace/><pitch><step>D</step><octave>4</octave></pitch><type>eighth</type></note>
              <note><pitch><step>C</step><octave>4</octave></pitch><duration>2</duration><voice>1</voice><type>quarter</type></note>
              <note><chord/><pitch><step>E</step><octave>4</octave></pitch><duration>2</duration><voice>1</voice></note>
              <note><pitch><step>G</step><octave>3</octave></pitch><duration>2</duration><voice>2</voice><type>quarter</type></note>
            </measure></part></score-partwise>
        """.trimIndent()
        val e = MusicXml.import(xml).parts[0].measures[0].events
        assertEquals(listOf(60, 64), e[0].notes.map { it.midi })
        assertEquals(listOf(62), e[0].grace.map { it.midi })
        assertEquals(NoteType.QUARTER, e[0].type)
        assertTrue(e.drop(1).all { it.isRest })        // the voice-2 note was ignored; the measure is padded with rests
    }

    @Test
    fun tripletsAndTiesAreImported() {
        val xml = """
            <score-partwise><part-list/><part id="P1"><measure number="1">
              <attributes><divisions>12</divisions></attributes>
              <note><pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><type>eighth</type>
                <time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification></note>
              <note><pitch><step>D</step><octave>4</octave></pitch><duration>4</duration><type>eighth</type>
                <time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification></note>
              <note><pitch><step>E</step><octave>4</octave></pitch><duration>4</duration><type>eighth</type>
                <time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification></note>
              <note><pitch><step>G</step><octave>4</octave></pitch><duration>24</duration><tie type="start"/><type>half</type></note>
            </measure><measure number="2">
              <note><pitch><step>G</step><octave>4</octave></pitch><duration>12</duration><tie type="stop"/><type>quarter</type></note>
            </measure></part></score-partwise>
        """.trimIndent()
        val s = MusicXml.import(xml)
        val m0 = s.parts[0].measures[0].events
        assertEquals(3, m0.count { it.tuplet != null })
        assertEquals(1, m0.filter { it.tuplet != null }.map { it.tuplet!!.group }.distinct().size)
        assertTrue(m0.first { it.type == NoteType.HALF }.notes[0].tieToNext)
        assertEquals(67, s.parts[0].measures[1].events[0].notes[0].midi)
    }

    @Test
    fun jumpMarksAreRecognized() {
        val xml = """
            <score-partwise><part-list/><part id="P1">
              <measure number="1"><attributes><divisions>1</divisions></attributes>
                <direction><direction-type><segno/></direction-type><sound segno="segno"/></direction>
                <note><rest measure="yes"/><duration>4</duration></note></measure>
              <measure number="2">
                <direction><direction-type><words>D.S. al Coda</words></direction-type><sound dalsegno="segno"/></direction>
                <note><rest measure="yes"/><duration>4</duration></note></measure>
            </part></score-partwise>
        """.trimIndent()
        val s = MusicXml.import(xml)
        assertEquals(com.pintagrama.core.model.Anchor.SEGNO, s.marks[0].anchor)
        assertEquals(com.pintagrama.core.model.Jump.DAL_SEGNO_AL_CODA, s.marks[1].jump)
        assertEquals(null, s.marks[1].text)       // jump words are not kept as free text
    }

    @Test
    fun rejectsGarbageAndTimewise() {
        assertFailsWith<IllegalArgumentException> { MusicXml.import("esto no es xml") }
        assertFailsWith<IllegalArgumentException> { MusicXml.import("<score-timewise/>") }
    }

    @Test
    fun brokenMeasuresAreRepaired() {
        val xml = """
            <score-partwise><part-list/><part id="P1"><measure number="1">
              <attributes><divisions>1</divisions><time><beats>4</beats><beat-type>4</beat-type></time></attributes>
              <note><pitch><step>C</step><octave>4</octave></pitch><duration>6</duration><type>half</type></note>
            </measure></part></score-partwise>
        """.trimIndent()
        val s = MusicXml.import(xml)
        val total = com.pintagrama.core.music.Timeline.events(s.parts[0].measures[0], s.time.measureTicks).sumOf { it.ticks }
        assertEquals(s.time.measureTicks, total)
    }

    @Test
    fun externalEntitiesAreNotResolved() {
        val xml = """
            <?xml version="1.0"?>
            <!DOCTYPE score-partwise [<!ENTITY x SYSTEM "file:///C:/Windows/win.ini">]>
            <score-partwise><work><work-title>&x;</work-title></work>
              <part-list/><part id="P1"><measure number="1"/></part></score-partwise>
        """.trimIndent()
        val title = runCatching { MusicXml.import(xml).title }.getOrDefault("")
        assertTrue("[fonts]" !in title && "for 16-bit" !in title)
    }

    // ----------------------------------------------------------- tablature

    private fun guitarScore(): com.pintagrama.core.model.Score {
        var s = com.pintagrama.core.music.Editing.newScore(
            title = "Tab",
            instruments = listOf(com.pintagrama.core.music.Instruments.byId("guitar-steel")!!),
            measures = 2,
        )
        s = com.pintagrama.core.music.Editing.setTuning(s, 0, com.pintagrama.core.music.Tunings.byId("guitar-dadgad")!!.strings)
        s = com.pintagrama.core.music.Editing.setCapo(s, 0, 2)
        val d = com.pintagrama.core.music.Duration()
        s = com.pintagrama.core.music.Editing.writeTab(s, com.pintagrama.core.music.Cursor(0, 0, 0), 3, 5, d)!!.score
        s = com.pintagrama.core.music.Editing.writeTab(s, com.pintagrama.core.music.Cursor(0, 0, 1), 0, 0, d)!!.score
        s = com.pintagrama.core.music.Editing.writeTab(s, com.pintagrama.core.music.Cursor(0, 0, 1), 4, 2, d, chord = true)!!.score
        return s
    }

    @Test
    fun tablatureIsExportedWithStringsFretsAndTuning() {
        val xml = MusicXml.export(guitarScore())
        assertTrue("name=\"pintagrama-tuning-P1\">38 45 50 55 57 62<" in xml)
        assertTrue("name=\"pintagrama-capo-P1\">2<" in xml)
        // First note: string index 3 of 6 is the 3rd string from the top; fret 5.
        assertTrue("<technical><string>3</string><fret>5</fret></technical>" in xml)
        assertTrue("<fret>0</fret>" in xml)
    }

    @Test
    fun tablatureSurvivesAMusicXmlRoundTrip() {
        val original = guitarScore()
        val back = MusicXml.import(MusicXml.export(original))
        val part = back.parts[0]
        assertEquals(original.parts[0].tuning, part.tuning)
        assertEquals(2, part.capo)
        assertEquals(original.parts[0].display, part.display)
        val a = original.parts[0].measures[0].events.filter { !it.isRest }.flatMap { e -> e.notes.map { it.midi to it.string } }
        val b = part.measures[0].events.filter { !it.isRest }.flatMap { e -> e.notes.map { it.midi to it.string } }
        assertEquals(a, b)
    }

    @Test
    fun stringsAreIgnoredWhenTheFileDoesNotSayWhichTuningTheyBelongTo() {
        val xml = """
            <score-partwise><part-list/><part id="P1"><measure number="1">
              <attributes><divisions>1</divisions></attributes>
              <note><pitch><step>E</step><octave>4</octave></pitch><duration>4</duration><type>whole</type>
                <notations><technical><string>1</string><fret>0</fret></technical></notations></note>
            </measure></part></score-partwise>
        """.trimIndent()
        val note = MusicXml.import(xml).parts[0].measures[0].events[0].notes[0]
        assertEquals(64, note.midi)
        assertEquals(null, note.string)
    }

    @Test
    fun instrumentsWithoutStringsHaveNoTablatureFields() {
        val xml = MusicXml.export(TestScores.rich())
        assertTrue("pintagrama-tuning" !in xml)
        assertTrue("<technical>" !in xml)
    }

    @Test
    fun everyClefSurvivesARoundTrip() {
        for (clef in Clef.entries) {
            val score = com.pintagrama.core.music.Editing.setClef(com.pintagrama.core.music.Editing.newScore(measures = 2), 0, clef)
            val back = MusicXml.import(MusicXml.export(score))
            assertEquals(clef, back.parts[0].clef, "clave ${clef.name}")
        }
    }

    @Test
    fun clefsFromOtherProgramsAreRecognised() {
        assertEquals(Clef.ALTO, MusicXml.clefOf("C", 3, 0))
        assertEquals(Clef.TENOR, MusicXml.clefOf("C", 4, 0))
        assertEquals(Clef.TREBLE_8VB, MusicXml.clefOf("G", 2, -1))
        assertEquals(Clef.BARITONE, MusicXml.clefOf("F", 3, 0))
        assertEquals(Clef.PERCUSSION, MusicXml.clefOf("percussion", null, 0))
        assertEquals(Clef.TREBLE, MusicXml.clefOf("TAB", null, 0))
    }

    @Test
    fun voicesOfAStaffTravelAsVoicesOfOnePart() {
        var score = com.pintagrama.core.music.Editing.newScore(measures = 2)
        score = com.pintagrama.core.music.Editing.addVoice(score, 0)!!
        score = com.pintagrama.core.music.Editing.write(score, com.pintagrama.core.music.Cursor(0, 0, 0), listOf(com.pintagrama.core.model.NoteHead(72)), com.pintagrama.core.music.Duration())!!.score
        score = com.pintagrama.core.music.Editing.write(score, com.pintagrama.core.music.Cursor(1, 0, 0), listOf(com.pintagrama.core.model.NoteHead(55)), com.pintagrama.core.music.Duration(com.pintagrama.core.model.NoteType.HALF))!!.score
        val xml = MusicXml.export(score)
        assertEquals(1, Regex("<part id=").findAll(xml).count(), "una sola parte con dos voces")
        assertTrue("<backup><duration>" in xml)
        assertTrue("<voice>2</voice>" in xml)
        val back = MusicXml.import(xml)
        assertEquals(listOf(0, 1), back.parts.map { it.voice })
        assertEquals(score.parts[0].measures[0].events.first().notes.map { it.midi }, back.parts[0].measures[0].events.first().notes.map { it.midi })
        val lower = back.parts[1].measures[0].events.first()
        assertEquals(listOf(55), lower.notes.map { it.midi })
        assertEquals(com.pintagrama.core.model.NoteType.HALF, lower.type)
    }

    @Test
    fun aFileWithoutVoiceNumbersStillReadsAsOneVoice() {
        val back = MusicXml.import(MusicXml.export(TestScores.rich()))
        assertTrue(back.parts.all { it.voice == 0 })
    }
}
