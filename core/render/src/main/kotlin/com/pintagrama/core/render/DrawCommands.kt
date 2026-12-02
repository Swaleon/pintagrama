package com.pintagrama.core.render

/**
 * Platform-independent drawing primitives. The layout produces these once; the Android painter
 * replays them on a screen Canvas and on a PdfDocument page, so both outputs are identical.
 * Colors are symbolic: ink is the dark notation color, paper is the page background.
 */
sealed interface Cmd

enum class Fill { NONE, INK, PAPER }

/**
 * From here on, ink is the colour of voice number [voice] (1 = the first voice of a staff that has several, 2 = the
 * second...; 0 = the ordinary ink). With [ghost] the commands that follow are
 * drawn faintly and are meant for the screen only: the rests of a voice with nothing written yet, which stay in sight
 * so that they can be tapped, but are not printed.
 */
data class InkCmd(val voice: Int, val ghost: Boolean = false) : Cmd

enum class Align { LEFT, CENTER, RIGHT }

data class LineCmd(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val width: Float) : Cmd

data class EllipseCmd(
    val cx: Float,
    val cy: Float,
    val rx: Float,
    val ry: Float,
    /** Rotation in degrees around the center. */
    val rotation: Float,
    val fill: Fill,
    /** Stroke width in ink color; 0 means no outline. */
    val strokeWidth: Float = 0f,
) : Cmd

data class RectCmd(val x: Float, val y: Float, val w: Float, val h: Float, val fill: Fill = Fill.INK) : Cmd

sealed interface PathOp {
    data class Move(val x: Float, val y: Float) : PathOp
    data class Line(val x: Float, val y: Float) : PathOp
    data class Quad(val x1: Float, val y1: Float, val x: Float, val y: Float) : PathOp
    data class Cubic(
        val x1: Float, val y1: Float,
        val x2: Float, val y2: Float,
        val x: Float, val y: Float,
    ) : PathOp
}

data class PathCmd(val ops: List<PathOp>, val strokeWidth: Float, val fill: Boolean = false) : Cmd

/** Serif text (time signature digits, tempo words, dynamics, names). [y] is the baseline. */
data class TextCmd(
    val x: Float,
    val y: Float,
    val size: Float,
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val align: Align = Align.CENTER,
) : Cmd

/**
 * One character of the music font (Bravura, SMuFL code points). [size] is four staff spaces, as SMuFL prescribes, and [y] is the
 * glyph's own origin: the line or pitch it is anchored to (G line for the treble clef, note centre for heads and accidentals...).
 */
data class GlyphCmd(val x: Float, val y: Float, val size: Float, val text: String, val align: Align = Align.CENTER) : Cmd

/** A tappable symbol: one notehead (or a rest) of event [event] in measure [measure] of staff [part]. */
data class Hit(
    val part: Int,
    val measure: Int,
    val event: Int,
    /** Index of the note inside its chord, or -1 for a rest. */
    val head: Int,
    val x: Float,
    val y: Float,
    val isRest: Boolean,
    /** True for a fret number on the tablature staff; [string] (0 = bottom line) and [fret] are then set. */
    val tab: Boolean = false,
    val string: Int = -1,
    val fret: Int = -1,
)

/** The horizontal band of one event on one staff, used to decide where a tap writes. */
data class Slot(
    val part: Int,
    val measure: Int,
    val event: Int,
    val left: Float,
    val right: Float,
    val centerX: Float,
    val tab: Boolean = false,
)

/** Horizontal extent of a measure inside a system. */
data class MeasureSpan(val measure: Int, val left: Float, val right: Float)

/** Builder for path operations. */
class PathBuilder {
    val ops = mutableListOf<PathOp>()
    fun move(x: Float, y: Float) = apply { ops += PathOp.Move(x, y) }
    fun line(x: Float, y: Float) = apply { ops += PathOp.Line(x, y) }
    fun quad(x1: Float, y1: Float, x: Float, y: Float) = apply { ops += PathOp.Quad(x1, y1, x, y) }
    fun cubic(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) =
        apply { ops += PathOp.Cubic(x1, y1, x2, y2, x, y) }
}

inline fun path(width: Float, fill: Boolean = false, build: PathBuilder.() -> Unit): PathCmd =
    PathCmd(PathBuilder().apply(build).ops.toList(), width, fill)
