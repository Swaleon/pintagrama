package com.pintagrama.core.render

import com.pintagrama.core.model.NoteType
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.Instruments
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InkRecognizerTest {
    private val sp = 10f
    private val layout = ScoreLayouter.layout(
        Editing.newScore(instruments = listOf(Instruments.byId("piano")!!), measures = 4), 480f, sp,
    )

    // Pen strokes ------------------------------------------------------------------------------------

    private fun stroke(vararg p: Pair<Float, Float>) = InkStroke(p.map { it.first }.toFloatArray(), p.map { it.second }.toFloatArray())

    /** A closed ring, like an open notehead. */
    private fun ring(cx: Float, cy: Float, w: Float = 1.3f * sp, h: Float = 0.95f * sp): InkStroke {
        val n = 24
        return InkStroke(
            FloatArray(n + 1) { cx + w / 2 * cos(2 * PI * it / n).toFloat() },
            FloatArray(n + 1) { cy + h / 2 * sin(2 * PI * it / n).toFloat() },
        )
    }

    /** A back-and-forth scribble filling an ellipse, like a filled notehead. */
    private fun blob(cx: Float, cy: Float, w: Float = 1.3f * sp, h: Float = 0.95f * sp): InkStroke {
        val pts = ArrayList<Pair<Float, Float>>()
        for (i in 0..9) {
            val t = i / 9f
            val y = cy - h / 2 + h * t
            pts += (cx - w / 2 * 0.9f) to y
            pts += (cx + w / 2 * 0.9f) to y + 0.2f * sp / 3
        }
        return stroke(*pts.toTypedArray())
    }

    private fun stem(x: Float, fromY: Float, toY: Float) = stroke(x to fromY, x to (fromY + toY) / 2, x to toY)

    private fun slot(measure: Int) = layout.systems[0].slots.first { it.part == 0 && it.measure == measure && it.event == 0 }

    private fun yAt(position: Int) = layout.yOfPosition(0, 0, position)

    private fun recognize(vararg strokes: InkStroke) = InkRecognizer.recognize(layout, strokes.toList())

    private fun noteAt(position: Int, measure: Int = 1) = slot(measure).centerX to yAt(position)

    // Tests ------------------------------------------------------------------------------------------

    @Test
    fun filledHeadWithStemIsAQuarterNoteAtItsPitch() {
        val (x, y) = noteAt(0)                          // bottom line = E4
        val result = recognize(blob(x, y), stem(x + 0.65f * sp, y, y - 3.5f * sp))
        val note = result.single() as InkNote
        assertEquals(NoteType.QUARTER, note.type)
        assertEquals(layout.row(0, 0).bottomIndex, note.pitchIndex)
        assertEquals(1, note.measure)
        assertEquals(0, note.dots)
    }

    @Test
    fun pitchFollowsHeightOnTheStaff() {
        val (x, y) = noteAt(4)                          // middle line
        val note = recognize(blob(x, y), stem(x + 0.65f * sp, y, y - 3.5f * sp)).single() as InkNote
        assertEquals(layout.row(0, 0).bottomIndex + 4, note.pitchIndex)
        val (x2, y2) = noteAt(5)                        // space above the middle line
        val above = recognize(blob(x2, y2), stem(x2 + 0.65f * sp, y2, y2 - 3.5f * sp)).single() as InkNote
        assertEquals(note.pitchIndex + 1, above.pitchIndex)
    }

    @Test
    fun openHeadWithStemIsAHalfNoteAndWithoutStemAWholeNote() {
        val (x, y) = noteAt(2)
        val half = recognize(ring(x, y), stem(x + 0.65f * sp, y, y - 3.5f * sp)).single() as InkNote
        assertEquals(NoteType.HALF, half.type)
        val whole = recognize(ring(x, y)).single() as InkNote
        assertEquals(NoteType.WHOLE, whole.type)
    }

    @Test
    fun flagsMakeEighthsAndSixteenths() {
        val (x, y) = noteAt(2)
        val sx = x + 0.65f * sp
        val top = y - 3.5f * sp
        val flag = stroke(sx to top, (sx + 0.8f * sp) to (top + 1.0f * sp))
        val flag2 = stroke(sx to top + 0.8f * sp, (sx + 0.8f * sp) to (top + 1.8f * sp))
        assertEquals(NoteType.EIGHTH, (recognize(blob(x, y), stem(sx, y, top), flag).single() as InkNote).type)
        assertEquals(NoteType.SIXTEENTH, (recognize(blob(x, y), stem(sx, y, top), flag, flag2).single() as InkNote).type)
    }

    @Test
    fun aDotToTheRightProlongsTheNote() {
        val (x, y) = noteAt(2)
        val dot = blob(x + 1.9f * sp, y - 0.3f * sp, 0.3f * sp, 0.3f * sp)
        val note = recognize(blob(x, y), stem(x + 0.65f * sp, y, y - 3.5f * sp), dot).single() as InkNote
        assertEquals(1, note.dots)
    }

    @Test
    fun aLoneTinyMarkIsAQuickQuarterNote() {
        val (x, y) = noteAt(3)
        val note = recognize(blob(x, y, 0.4f * sp, 0.4f * sp)).single() as InkNote
        assertEquals(NoteType.QUARTER, note.type)
    }

    @Test
    fun aSharpToTheLeftRaisesTheNote() {
        val (x, y) = noteAt(2)
        val ax = x - 2.2f * sp
        val sharp = listOf(
            stroke((ax - 0.3f * sp) to (y - 1.2f * sp), (ax - 0.3f * sp) to (y + 1.2f * sp)),
            stroke((ax + 0.3f * sp) to (y - 1.3f * sp), (ax + 0.3f * sp) to (y + 1.1f * sp)),
            stroke((ax - 0.7f * sp) to (y + 0.3f * sp), (ax + 0.7f * sp) to (y - 0.2f * sp)),
            stroke((ax - 0.7f * sp) to (y - 0.4f * sp), (ax + 0.7f * sp) to (y - 0.9f * sp)),
        )
        val strokes = sharp + listOf(blob(x, y), stem(x + 0.65f * sp, y, y - 3.5f * sp))
        val note = InkRecognizer.recognize(layout, strokes).filterIsInstance<InkNote>().single()
        assertEquals(1, note.accidental)
    }

    @Test
    fun aFlatIsOneVerticalWithABelly() {
        val (x, y) = noteAt(2)
        val ax = x - 2.0f * sp
        val flat = listOf(
            stroke(ax to (y - 1.7f * sp), ax to (y + 0.6f * sp)),
            stroke(ax to y, (ax + 0.7f * sp) to (y + 0.3f * sp), (ax + 0.1f * sp) to (y + 0.9f * sp)),
        )
        val strokes = flat + listOf(blob(x, y), stem(x + 0.65f * sp, y, y - 3.5f * sp))
        assertEquals(-1, InkRecognizer.recognize(layout, strokes).filterIsInstance<InkNote>().single().accidental)
    }

    @Test
    fun aZigzagIsAQuarterRestAndABarIsAHalfOrWholeRest() {
        val x = slot(2).centerX
        val yMid = yAt(4)
        val zig = stroke(
            (x - 0.4f * sp) to (yMid - 1.5f * sp), (x + 0.4f * sp) to (yMid - 0.8f * sp),
            (x - 0.4f * sp) to (yMid - 0.1f * sp), (x + 0.4f * sp) to (yMid + 0.6f * sp), (x) to (yMid + 1.4f * sp),
        )
        assertEquals(NoteType.QUARTER, (recognize(zig).single() as InkRest).type)

        val halfBar = stroke((x - 0.7f * sp) to (yAt(4) - 0.25f * sp), (x + 0.7f * sp) to (yAt(4) - 0.25f * sp))
        assertEquals(NoteType.HALF, (recognize(halfBar).single() as InkRest).type)
        val wholeBar = stroke((x - 0.7f * sp) to (yAt(6) + 0.25f * sp), (x + 0.7f * sp) to (yAt(6) + 0.25f * sp))
        assertEquals(NoteType.WHOLE, (recognize(wholeBar).single() as InkRest).type)
    }

    @Test
    fun anArcStartingOnANoteIsATie() {
        val a = slot(1)
        val y = yAt(0) + 1.0f * sp
        val arc = stroke(
            (a.centerX) to y, (a.centerX + 1.0f * sp) to (y + 0.7f * sp), (a.centerX + 2.2f * sp) to (y + 1.0f * sp),
            (a.centerX + 3.4f * sp) to (y + 0.7f * sp), (a.centerX + 4.4f * sp) to y,
        )
        val tie = recognize(arc).single() as InkTie
        assertEquals(1, tie.measure)
        assertEquals(0, tie.event)
    }

    @Test
    fun scribblesThatMatchNothingAreIgnored() {
        val x = slot(1).centerX
        val line = stroke(x to yAt(0), (x + 0.5f * sp) to (yAt(0) + 12f * sp))   // a long diagonal
        assertTrue(recognize(line).isEmpty())
    }
}
