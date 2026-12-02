package com.pintagrama.core.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class BeatGridTest {
    // 8 beats that slow down: 0.5 s apart, then 0.6 s apart.
    private val beats = listOf(0.0, 0.5, 1.0, 1.5, 2.0, 2.6, 3.2, 3.8)
    private val grid = BeatGrid(beats, beatsPerBar = 4, firstDownbeat = 1.0, bpm = 110.0)

    @Test
    fun positionsInterpolateBetweenTheTrackedBeats() {
        assertEquals(0.0, grid.beatAt(0.0), 1e-9)
        assertEquals(2.5, grid.beatAt(1.25), 1e-9)
        assertEquals(4.5, grid.beatAt(2.3), 1e-9)
        assertEquals(7.0, grid.beatAt(3.8), 1e-9)
    }

    @Test
    fun timeIsTheInverseOfPositionAlsoOutsideTheTrackedBeats() {
        for (t in listOf(-0.4, 0.0, 0.7, 2.3, 3.8, 4.4)) assertEquals(t, grid.timeAt(grid.beatAt(t)), 1e-9)
        assertEquals(-0.5, grid.beatAt(-0.25), 1e-9)       // the first beat length is extended backwards
        assertEquals(8.0, grid.beatAt(4.4), 1e-9)          // and the last one forwards
    }

    @Test
    fun barsAreCountedFromTheFirstBarLineInBothDirections() {
        assertEquals(2, grid.downbeatIndex)
        assertEquals(2.0, grid.barStartBefore(1.0), 1e-9)   // exactly on the bar line
        assertEquals(2.0, grid.barStartBefore(2.0), 1e-9)   // still in that bar (beat 4 is index 4)
        assertEquals(-2.0, grid.barStartBefore(0.2), 1e-9)  // a pick-up before the first bar line belongs to the bar before it
        assertEquals(6.0, grid.barStartBefore(3.5), 1e-9)
    }

    @Test
    fun withoutAMeterABarStartIsTheBeat() {
        val g = BeatGrid(beats, null, 1.0, 110.0)
        assertEquals(4.0, g.barStartBefore(2.2), 1e-9)
    }

    @Test
    fun invalidGridsAreRejected() {
        assertFailsWith<IllegalArgumentException> { BeatGrid(listOf(1.0), 4, 1.0, 100.0) }
        assertFailsWith<IllegalArgumentException> { BeatGrid(listOf(1.0, 0.5, 2.0), 4, 1.0, 100.0) }
    }

    @Test
    fun jsonFromTheServiceIsReadAndBrokenJsonGivesNull() {
        val ok = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"bpm":100.0,"beatsPerBar":null,"firstDownbeat":0.5,"beats":[0.5,1.1,1.7],"steady":false,"onsetDelay":null}""",
        ) as kotlinx.serialization.json.JsonObject
        val g = BeatGrid.fromJson(ok)!!
        assertNull(g.beatsPerBar)
        assertEquals(false, g.steady)
        assertNull(g.onsetDelay)
        assertNull(BeatGrid.fromJson(null))
        assertNull(BeatGrid.fromJson(kotlinx.serialization.json.JsonObject(emptyMap())))
    }
}
