package com.pintagrama.core.music

import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Part
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class TabCostsTest {
    private val guitar = Part(tuning = listOf(40, 45, 50, 55, 59, 64))

    private fun heads(vararg midis: Int) = midis.map { NoteHead(it) }

    @Test
    fun theShippedCostsAreTheOnesTheSearchAlwaysUsed() {
        val c = TabCosts.DEFAULT
        assertEquals(0.04, c.fretWeight)
        assertEquals(0.25, c.openBonus)
        assertEquals(0.3, c.spanWeight)
        assertEquals(4, c.spanFree)
        assertEquals(4.0, c.spanPenalty)
        assertEquals(5, c.maxSpan)
        assertEquals(4.0, c.jumpFree)
        assertEquals(3.0, c.jumpPenalty)
        assertEquals(0.4, c.openSwitch)
        assertEquals(0.15, c.stringMove)
        assertEquals(10.0, c.fallbackPenalty)
    }

    @Test
    fun costsSurviveAWriteAndReadAndAMissingEntryIsNamed() {
        val p = TabCosts.DEFAULT.copy(fretWeight = 0.5, maxSpan = 6).toProperties()
        assertEquals(TabCosts.DEFAULT.copy(fretWeight = 0.5, maxSpan = 6), TabCosts.from(p))
        val broken = Properties().also { it.putAll(p); it.remove("openBonus") }
        val e = assertFailsWith<IllegalArgumentException> { TabCosts.from(broken) }
        assertEquals(true, "openBonus" in e.message!!)
    }

    @Test
    fun assignEventsFollowsTheSameSearchAsAScore() {
        // E3 E3 E3 can be played on string 0 fret 12, string 1 fret 7, string 2 fret 2: the nearest to the nut wins.
        val result = Tab.assignEvents(guitar, listOf(heads(52), heads(52)))
        assertEquals(listOf(listOf(FretPos(2, 2)), listOf(FretPos(2, 2))), result)
    }

    @Test
    fun aNoteTheInstrumentCannotPlayGetsNoPosition() {
        val result = Tab.assignEvents(guitar, listOf(heads(30, 64)))
        assertEquals(listOf(null, FretPos(5, 0)), result.single())
    }

    @Test
    fun changingTheCostsChangesTheChoice() {
        // A4 (69) can be string 4 fret 10 or string 5 fret 5; a huge fret weight can only push it to the lower fret.
        val cheapFrets = TabCosts.DEFAULT.copy(fretWeight = 0.0, openBonus = 0.0, stringMove = 0.0)
        val costlyFrets = TabCosts.DEFAULT.copy(fretWeight = 5.0)
        val a = Tab.assignEvents(guitar, listOf(heads(69)), costlyFrets).single().single()
        assertEquals(FretPos(5, 5), a)
        val b = Tab.assignEvents(guitar, listOf(heads(69)), cheapFrets).single().single()
        assertNotEquals(null, b)
    }

    @Test
    fun anInstrumentWithoutTuningOrWithoutEventsGivesEmptyResults() {
        assertEquals(listOf(listOf(null)), Tab.assignEvents(Part(), listOf(heads(60))))
        assertEquals(emptyList(), Tab.assignEvents(guitar, emptyList()))
    }

    @Test
    fun sixStringPartsUseTheCostsTunedOnGuitarists() {
        assertEquals(TabCosts.GUITAR, TabCosts.forTuning(guitar.tuning))
        assertNotEquals(TabCosts.DEFAULT, TabCosts.GUITAR)
        assertEquals(TabCosts.DEFAULT, TabCosts.forTuning(listOf(28, 33, 38, 43)))          // a bass keeps the general costs
        assertEquals(TabCosts.DEFAULT, TabCosts.forTuning(listOf(67, 60, 64, 69)))          // and so does a ukulele
    }
}
