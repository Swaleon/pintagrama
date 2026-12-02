package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SoundFontTest {
    private val file = File("../../app/src/main/assets/soundfont/GeneralUser-GS.sf2")

    private fun font(): SoundFont? = if (file.exists()) SoundFont.parse(file.readBytes()) else null

    @Test
    fun rejectsFilesThatAreNotSoundFonts() {
        assertFailsWith<IllegalArgumentException> { SoundFont.parse(ByteArray(100)) }
        assertFailsWith<IllegalArgumentException> { SoundFont.parse("RIFFxxxxWAVEfmt ".toByteArray()) }
    }

    @Test
    fun bundledFontHasTheGeneralMidiProgramsWeUse() {
        val f = font() ?: return
        for (inst in Instruments.ALL) assertTrue(f.hasProgram(inst.program), "falta el programa ${inst.program} (${inst.name})")
    }

    @Test
    fun everyInstrumentHasSamplesForMiddleC() {
        val f = font() ?: return
        for (inst in Instruments.ALL) {
            assertTrue(f.regions(inst.program, 60, 90).isNotEmpty(), "sin muestras para ${inst.name}")
        }
    }

    @Test
    fun renderedNoteHasSoundAndFadesOut() {
        val f = font() ?: return
        val engine = SoundFontEngine(f, 32000)
        val pcm = engine.renderNote(0, 69, 1.0, 90, 440.0)
        val peak = pcm.maxOf { abs(it.toInt()) }
        assertTrue(peak > 20000, "demasiado bajo: $peak")
        assertTrue(abs(pcm.last().toInt()) < 100, "no se apaga")
    }

    @Test
    fun pitchOfTheRenderedNoteMatchesTheTuning() {
        val f = font() ?: return
        val engine = SoundFontEngine(f, 32000)
        // Fundamental by autocorrelation over a steady stretch; the first strong peak is the period.
        fun measuredHz(tuning: Double): Double {
            val pcm = engine.renderNote(0, 69, 1.5, 100, tuning)
            val from = 8000
            val n = 6000
            val corr = DoubleArray(260) { lag ->
                if (lag < 20) 0.0 else (0 until n).sumOf { pcm[from + it].toDouble() * pcm[from + it + lag] }
            }
            val best = corr.max()
            val lag = (20 until corr.size).first { corr[it] >= 0.85 * best && corr[it] >= corr[it - 1] && corr[it] >= corr[it + 1] }
            return 32000.0 / lag
        }
        val a440 = measuredHz(440.0)
        val octaveUp = measuredHz(880.0)       // tuning A4 = 880 Hz is exactly one octave higher
        assertTrue(abs(a440 - 440.0) < 440.0 * 0.04, "A4 sonó a $a440 Hz")
        assertTrue(abs(octaveUp - 880.0) < 880.0 * 0.04, "con afinación 880 sonó a $octaveUp Hz")
    }

    @Test
    fun differentInstrumentsSoundDifferent() {
        val f = font() ?: return
        val engine = SoundFontEngine(f, 32000)
        val piano = engine.renderNote(0, 60, 0.8, 90, 440.0)
        val violin = engine.renderNote(40, 60, 0.8, 90, 440.0)
        val n = minOf(piano.size, violin.size)
        assertTrue((0 until n).any { abs(piano[it] - violin[it]) > 500 })
    }

    @Test
    fun wholePlanRendersWithEveryPart() {
        val f = font() ?: return
        var s = Editing.newScore(instruments = listOf(Instruments.byId("flute")!!, Instruments.byId("cello")!!), measures = 1, tempo = 160)
        s = Editing.write(s, Cursor(0, 0, 0), listOf(NoteHead(72)), Duration())!!.score
        s = Editing.write(s, Cursor(1, 0, 0), listOf(NoteHead(48)), Duration())!!.score
        val plan = Playback.plan(s)
        val pcm = SoundFontEngine(f, 32000).render(plan, s.parts.map { it.program }, 440.0)
        assertTrue(pcm.size > (plan.totalSeconds * 32000).toInt())
        assertEquals(2, plan.notes.size)
        assertTrue(pcm.any { abs(it.toInt()) > 1000 })
    }

    // ------------------------------------------------------------------ drums and the wider instrument list

    @Test
    fun theDrumKitHasADifferentSoundForEachDrumOfTheStaff() {
        val f = font() ?: return
        assertTrue(f.hasProgram(SoundFont.PERCUSSION))
        val engine = SoundFontEngine(f, 32000)
        val hits = listOf(36, 38, 40, 43, 46).map { engine.renderNote(SoundFont.PERCUSSION, it, 0.2, 100, 440.0) }
        hits.forEach { pcm -> assertTrue(pcm.maxOf { abs(it.toInt()) } > 5000, "un golpe sin sonido") }
        // Bass drum, snare and hi-hat are clearly different sounds.
        fun brightness(pcm: ShortArray) = (1 until pcm.size).sumOf { abs(pcm[it] - pcm[it - 1]).toDouble() } / pcm.sumOf { abs(it.toInt()).toDouble() }.coerceAtLeast(1.0)
        assertTrue(brightness(hits[3]) > 3 * brightness(hits[0]), "el charles debe ser mucho más brillante que el bombo")
    }

    @Test
    fun aDrumRingsOutEvenWhenItIsWrittenShort() {
        val f = font() ?: return
        val engine = SoundFontEngine(f, 32000)
        val crash = engine.renderNote(SoundFont.PERCUSSION, 46, 0.1, 100, 440.0)         // a crash cymbal written as a sixteenth
        val after = crash.drop((0.5 * 32000).toInt()).take(8000).maxOf { abs(it.toInt()) }
        assertTrue(after > 1000, "el plato se cortó con la nota escrita: $after")
    }

    @Test
    fun theDrumStaffNotesMapToGeneralMidiKeys() {
        assertEquals(36, DrumKit.gmKey(36))
        assertEquals(38, DrumKit.gmKey(40))
        assertEquals(42, DrumKit.gmKey(43))
        assertEquals(49, DrumKit.gmKey(46))
        assertEquals(45, DrumKit.gmKey(38))
        assertEquals(60, DrumKit.gmKey(60))                  // anything else plays the key of its own number
        assertEquals(35, DrumKit.gmKey(10))
        assertEquals(81, DrumKit.gmKey(100))
    }

    @Test
    fun theFallbackEngineAlsoPlaysDrumsAsShortBursts() {
        val plan = Playback.plan(Editing.newScore(instruments = listOf(Instruments.byId("drums")!!), measures = 1).let {
            Editing.write(it, Cursor(0, 0, 0), listOf(NoteHead(36)), Duration())!!.score
        })
        val pcm = BasicEngine().render(plan, listOf(SoundFont.PERCUSSION), 440.0)
        assertTrue(pcm.maxOf { abs(it.toInt()) } > 3000)
    }

    @Test
    fun everyInstrumentOfTheListIsPlayableAndMostAreReallyDifferent() {
        val f = font() ?: return
        val engine = SoundFontEngine(f, 32000)
        val seen = HashSet<Int>()
        for (inst in Instruments.ALL) {
            val pcm = engine.renderNote(inst.program, if (inst.program >= SoundFont.PERCUSSION) 38 else 64, 0.5, 90, 440.0)
            assertTrue(pcm.maxOf { abs(it.toInt()) } > 3000, "${inst.name} no suena")
            seen += pcm.take(8000).fold(1) { h, v -> 31 * h + v }
        }
        assertTrue(seen.size >= Instruments.ALL.map { it.program }.toSet().size, "instrumentos distintos con el mismo sonido")
    }
}
