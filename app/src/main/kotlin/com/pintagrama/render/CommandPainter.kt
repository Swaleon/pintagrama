package com.pintagrama.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.pintagrama.core.render.Align
import com.pintagrama.core.render.Cmd
import com.pintagrama.core.render.EllipseCmd
import com.pintagrama.core.render.GlyphCmd
import com.pintagrama.core.render.Fill
import com.pintagrama.core.render.InkCmd
import com.pintagrama.core.render.LineCmd
import com.pintagrama.core.render.PathCmd
import com.pintagrama.core.render.PathOp
import com.pintagrama.core.render.RectCmd
import com.pintagrama.core.render.TextCmd

/**
 * Replays layout commands on an Android [Canvas]. The same code draws the screen and the PDF pages,
 * so what you see is exactly what gets printed (the PDF canvas keeps everything as vectors).
 */
class CommandPainter(
    private val ink: Int,
    private val paper: Int,
    /** Colour of each voice of a staff that has several (index 1 = first voice); null prints every voice in ink. */
    private val voiceColors: IntArray? = null,
    /** Draw the faint rests of voices that have nothing written yet. They help on screen and are left out of the PDF. */
    private val showGhosts: Boolean = true,
) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ink }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = ink }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
    private val rect = RectF()
    private val path = Path()

    private val music get() = MusicFont.typeface
    private val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val serifItalic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    private val serifBoldItalic = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)

    fun draw(canvas: Canvas, commands: List<Cmd>) {
        var cur = ink
        var faint = false
        var skipping = false
        stroke.color = ink
        fill.color = ink
        text.color = ink
        for (c in commands) {
            if (c is InkCmd) {
                cur = voiceColors?.getOrNull(c.voice)?.takeIf { c.voice > 0 } ?: ink
                faint = c.ghost
                skipping = c.ghost && !showGhosts
                val alpha = if (faint) 90 else 255
                stroke.color = cur; fill.color = cur; text.color = cur
                stroke.alpha = alpha; fill.alpha = alpha; text.alpha = alpha
                continue
            }
            if (skipping) continue
            paint(canvas, c, cur)
        }
        stroke.color = ink; fill.color = ink; text.color = ink
        stroke.alpha = 255; fill.alpha = 255; text.alpha = 255
    }

    private fun paint(canvas: Canvas, c: Cmd, cur: Int) {
        when (c) {
            is InkCmd -> {}
            is LineCmd -> {
                stroke.strokeWidth = c.width
                stroke.strokeCap = Paint.Cap.BUTT
                canvas.drawLine(c.x1, c.y1, c.x2, c.y2, stroke)
            }
            is EllipseCmd -> {
                canvas.save()
                if (c.rotation != 0f) canvas.rotate(c.rotation, c.cx, c.cy)
                rect.set(c.cx - c.rx, c.cy - c.ry, c.cx + c.rx, c.cy + c.ry)
                if (c.fill != Fill.NONE) {
                    val keep = fill.color
                    if (c.fill == Fill.PAPER) fill.color = paper
                    canvas.drawOval(rect, fill)
                    fill.color = keep
                }
                if (c.strokeWidth > 0f) {
                    stroke.strokeWidth = c.strokeWidth
                    canvas.drawOval(rect, stroke)
                }
                canvas.restore()
            }
            is RectCmd -> {
                val keep = fill.color
                if (c.fill == Fill.PAPER) fill.color = paper
                canvas.drawRect(c.x, c.y, c.x + c.w, c.y + c.h, fill)
                fill.color = keep
            }
            is PathCmd -> {
                path.reset()
                for (op in c.ops) when (op) {
                    is PathOp.Move -> path.moveTo(op.x, op.y)
                    is PathOp.Line -> path.lineTo(op.x, op.y)
                    is PathOp.Quad -> path.quadTo(op.x1, op.y1, op.x, op.y)
                    is PathOp.Cubic -> path.cubicTo(op.x1, op.y1, op.x2, op.y2, op.x, op.y)
                }
                if (c.fill) {
                    canvas.drawPath(path, fill)
                } else {
                    stroke.strokeWidth = c.strokeWidth
                    stroke.strokeCap = Paint.Cap.ROUND
                    stroke.strokeJoin = Paint.Join.ROUND
                    canvas.drawPath(path, stroke)
                    stroke.strokeJoin = Paint.Join.MITER
                }
            }
            is GlyphCmd -> {
                text.textSize = c.size
                text.typeface = music
                text.textAlign = when (c.align) {
                    Align.LEFT -> Paint.Align.LEFT
                    Align.CENTER -> Paint.Align.CENTER
                    Align.RIGHT -> Paint.Align.RIGHT
                }
                canvas.drawText(c.text, c.x, c.y, text)
            }
            is TextCmd -> {
                text.textSize = c.size
                text.typeface = when {
                    c.bold && c.italic -> serifBoldItalic
                    c.bold -> serifBold
                    c.italic -> serifItalic
                    else -> serif
                }
                text.textAlign = when (c.align) {
                    Align.LEFT -> Paint.Align.LEFT
                    Align.CENTER -> Paint.Align.CENTER
                    Align.RIGHT -> Paint.Align.RIGHT
                }
                canvas.drawText(c.text, c.x, c.y, text)
            }
        }
    }
}
