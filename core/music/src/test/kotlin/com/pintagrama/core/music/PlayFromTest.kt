package com.pintagrama.core.music

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.MeasureMark
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayFromTest {
    private fun score(measures: Int, tempo: Int = 120) = Editing.newScore(measures = measures, tempo = tempo)

    @Test
    fun everyMeasureStartsWhereTheOnesBeforeItEnd() {
        val plan = Playback.plan(score(6))                   // 4/4 at 120: two seconds per measure
        assertEquals(0.0, plan.startOfMeasure(0), 1e-9)
        assertEquals(2.0, plan.startOfMeasure(1), 1e-9)
        assertEquals(10.0, plan.startOfMeasure(5), 1e-9)
        assertEquals(plan.totalSeconds, plan.startOfMeasure(6), 1e-9)       // past the end
        assertEquals(plan.totalSeconds, plan.startOfMeasure(99), 1e-9)
    }

    @Test
    fun aTempoChangeIsFollowed() {
        val s = score(4).let { base ->
            base.copy(marks = base.marks.mapIndexed { i, m -> if (i == 2) m.copy(tempo = 60) else m })
        }
        val plan = Playback.plan(s)
        assertEquals(4.0, plan.startOfMeasure(2), 1e-9)
        assertEquals(8.0, plan.startOfMeasure(3), 1e-9)             // the third measure lasts four seconds at 60
    }

    @Test
    fun aRepeatedMeasureStartsWhereItIsFirstPlayed() {
        val s = score(4).let { base ->
            base.copy(marks = base.marks.mapIndexed { i, m -> if (i == 1) m.copy(repeatStart = true) else if (i == 2) m.copy(repeatEnd = true) else m })
        }
        val plan = Playback.plan(s)
        assertEquals(listOf(0, 1, 2, 1, 2, 3).take(plan.order.size), plan.order.take(6))
        assertEquals(2.0, plan.startOfMeasure(1), 1e-9)
        assertTrue(plan.orderStartSec.size == plan.order.size)
    }

    @Test
    fun theClefOfAStaffCanBeChangedWithoutTouchingTheNotes() {
        val s = score(2)
        val bass = Editing.setClef(s, 0, Clef.BASS)
        assertEquals(Clef.BASS, bass.parts[0].clef)
        assertEquals(s.parts[0].measures, bass.parts[0].measures)
        assertEquals(Clef.TREBLE, Editing.setClef(bass, 0, Clef.TREBLE).parts[0].clef)
    }
}
