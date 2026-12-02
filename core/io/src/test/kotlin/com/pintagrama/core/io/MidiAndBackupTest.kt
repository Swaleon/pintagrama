package com.pintagrama.core.io

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.Playback
import com.pintagrama.core.music.Timeline
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MidiAndBackupTest {
    private data class Ev(val track: Int, val tick: Int, val status: Int, val d1: Int, val d2: Int, val meta: ByteArray? = null)

    /** Minimal reader for the files we write (no running status). */
    private fun parse(b: ByteArray): Pair<Int, List<Ev>> {
        fun u16(i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        fun u32(i: Int) = (u16(i) shl 16) or u16(i + 2)
        assertEquals("MThd", String(b, 0, 4, Charsets.US_ASCII))
        val tracks = u16(10)
        val events = mutableListOf<Ev>()
        var pos = 14
        for (t in 0 until tracks) {
            assertEquals("MTrk", String(b, pos, 4, Charsets.US_ASCII))
            val len = u32(pos + 4)
            var p = pos + 8
            val end = p + len
            var tick = 0
            while (p < end) {
                var delta = 0
                while (true) {
                    val x = b[p++].toInt() and 0xFF
                    delta = (delta shl 7) or (x and 0x7F)
                    if (x and 0x80 == 0) break
                }
                tick += delta
                val status = b[p++].toInt() and 0xFF
                when {
                    status == 0xFF -> {
                        val type = b[p++].toInt() and 0xFF
                        var l = 0
                        while (true) {
                            val x = b[p++].toInt() and 0xFF
                            l = (l shl 7) or (x and 0x7F)
                            if (x and 0x80 == 0) break
                        }
                        events += Ev(t, tick, 0xFF, type, 0, b.copyOfRange(p, p + l))
                        p += l
                    }
                    status and 0xF0 == 0xC0 -> events += Ev(t, tick, status, b[p++].toInt() and 0xFF, 0)
                    else -> {
                        events += Ev(t, tick, status, b[p].toInt() and 0xFF, b[p + 1].toInt() and 0xFF)
                        p += 2
                    }
                }
            }
            assertEquals(end, p, "la pista $t no termina donde dice su longitud")
            pos = end
        }
        return tracks to events
    }

    @Test
    fun midiHasConductorPlusOneTrackPerStaff() {
        val score = TestScores.rich()
        val bytes = Midi.export(score)
        assertEquals(1, ((bytes[8].toInt() and 0xFF) shl 8) or (bytes[9].toInt() and 0xFF))   // format 1
        val (tracks, _) = parse(bytes)
        assertEquals(1 + score.parts.size, tracks)
    }

    @Test
    fun everyNoteOnHasMatchingNoteOffAndRepeatsArePlayedOut() {
        val score = TestScores.rich()
        val plan = Playback.plan(score)
        val (_, events) = parse(Midi.export(score))
        val on = events.filter { it.status and 0xF0 == 0x90 }
        val off = events.filter { it.status and 0xF0 == 0x80 }
        assertEquals(plan.notes.size, on.size)
        assertEquals(on.size, off.size)
        assertTrue(plan.order.size > score.measureCount, "las repeticiones deberían desplegarse")
        // Each staff on its own channel.
        assertEquals(setOf(0, 1), on.map { it.status and 0x0F }.toSet())
        assertTrue(off.all { o -> on.any { it.d1 == o.d1 && it.tick < o.tick } })
    }

    @Test
    fun midiCarriesProgramsVolumeAndTuning() {
        val (_, events) = parse(Midi.export(TestScores.rich()))
        assertTrue(events.any { it.status == 0xC1 && it.d1 == 71 })         // clarinet on channel 1
        assertTrue(events.any { it.status == 0xC0 && it.d1 == 0 })          // piano on channel 0
        assertTrue(events.any { it.status == 0xB0 && it.d1 == 7 })          // channel volume
        val bend = events.first { it.status and 0xF0 == 0xE0 }
        assertTrue(((bend.d2 shl 7) or bend.d1) > 8192)                     // 442 Hz is sharp of 440
    }

    @Test
    fun midiTempoMapFollowsMarks() {
        val (_, events) = parse(Midi.export(TestScores.rich()))
        val tempos = events.filter { it.status == 0xFF && it.d1 == 0x51 }.map {
            val m = it.meta!!
            60_000_000 / (((m[0].toInt() and 0xFF) shl 16) or ((m[1].toInt() and 0xFF) shl 8) or (m[2].toInt() and 0xFF))
        }
        assertEquals(listOf(120), tempos)       // the Allegro mark replaces the score tempo from measure 1
    }

    @Test
    fun variableLengthQuantities() {
        fun enc(v: Int) = ByteArrayOutputStream().also { Midi.writeVarLen(it, v) }.toByteArray()
        assertContentEquals(byteArrayOf(0x00), enc(0))
        assertContentEquals(byteArrayOf(0x7F), enc(127))
        assertContentEquals(byteArrayOf(0x81.toByte(), 0x00), enc(128))
        assertContentEquals(byteArrayOf(0xC0.toByte(), 0x00), enc(8192))
    }

    @Test
    fun backupRoundTripKeepsEverything() {
        val a = TestScores.rich()
        val b = Editing.newScore(title = "Otra", measures = 2).copy(composer = "Yo")
        assertEquals(listOf(a, b), Backup.decode(Backup.encode(listOf(a, b))))
    }

    @Test
    fun readsWebPrototypeBackup() {
        val text = """
            {"app":"pentagrama","v":1,"score":{"title":"Vieja","clef":"bass","fifths":-1,"beats":3,"beatType":4,"tempo":80,
              "notes":[{"m":60,"t":"q","dot":false,"rest":false},{"m":64,"t":"h","dot":true,"rest":false,"a":-1},{"m":60,"t":"e","rest":true}],"sel":2}}
        """.trimIndent()
        val s = Backup.decode(text).single()
        assertEquals("Vieja", s.title)
        assertEquals(Clef.BASS, s.parts[0].clef)
        assertEquals(-1, s.fifths)
        assertEquals(3, s.time.beats)
        assertEquals(80, s.tempo)
        val first = Timeline.events(s.parts[0].measures[0], s.time.measureTicks)
        assertEquals(NoteType.QUARTER, first[0].type)
        assertEquals(60, first[0].notes[0].midi)
        // The dotted half (3 beats) does not fit after a quarter in 3/4, so it is split across the barline.
        val tied = first.last { !it.isRest }
        assertEquals(64, tied.notes[0].midi)
        assertEquals(-1, tied.notes[0].alter)
        assertTrue(tied.notes[0].tieToNext)
    }

    @Test
    fun outOfRangeAndBrokenValuesAreRepaired() {
        val text = """{"app":"pintagrama","version":2,"scores":[{"fifths":40,"tempo":9000,"tuningHz":9000.0,
            "time":{"beats":3,"beatType":7},"parts":[{"measures":[{"events":[{"notes":[{"midi":500}]}]}]}],"marks":[]}]}"""
        val s = Backup.decode(text).single()
        assertEquals(7, s.fifths)
        assertEquals(300, s.tempo)
        assertEquals(480.0, s.tuningHz)
        assertEquals(4, s.time.beats)
        assertTrue(s.measureCount >= 1)
        assertEquals(s.measureCount, s.parts[0].measures.size)
        assertTrue(Timeline.events(s.parts[0].measures[0], s.time.measureTicks).all { it.isRest })
    }

    @Test
    fun rejectsGarbage() {
        assertFailsWith<IllegalArgumentException> { Backup.decode("hola") }
        assertFailsWith<IllegalArgumentException> { Backup.decode("[1,2]") }
        assertFailsWith<IllegalArgumentException> { Backup.decode("{}") }
    }

    @Test
    fun backupKeepsTablatureSettings() {
        var s = Editing.newScore(instruments = listOf(com.pintagrama.core.music.Instruments.byId("ukulele")!!), measures = 2)
        s = Editing.setCapo(s, 0, 3)
        s = Editing.writeTab(s, com.pintagrama.core.music.Cursor(0, 0, 0), 2, 4, com.pintagrama.core.music.Duration())!!.score
        val back = Backup.decode(Backup.encode(listOf(s))).single()
        assertEquals(s, back)
        assertEquals(3, back.parts[0].capo)
        assertEquals(2, back.parts[0].measures[0].events[0].notes[0].string)
    }
}