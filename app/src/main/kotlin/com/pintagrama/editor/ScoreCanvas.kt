package com.pintagrama.editor

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.pintagrama.core.model.Score
import com.pintagrama.core.music.Cursor
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.EventSpan
import com.pintagrama.core.music.NoteRef
import com.pintagrama.core.music.Spelling
import com.pintagrama.core.render.Align
import com.pintagrama.core.render.Cmd
import com.pintagrama.core.render.InkRecognizer
import com.pintagrama.core.render.InkStroke
import com.pintagrama.core.render.InkSymbol
import com.pintagrama.core.render.ScoreLayout
import com.pintagrama.core.render.ScoreLayouter
import com.pintagrama.core.render.Slot
import com.pintagrama.core.render.TextCmd
import com.pintagrama.render.CommandPainter
import com.pintagrama.ui.HighlightColor
import com.pintagrama.ui.InkColor
import com.pintagrama.ui.PaperColor
import com.pintagrama.ui.VoiceColors

/** How long the pen must rest before the drawing is turned into notation. */
private const val INK_REST_MS = 900L

/** What a touch points at: a row of a system, the event column under it and the pitch or string at that height. */
private class Target(
    val system: Int,
    val row: Int,
    val part: Int,
    val tab: Boolean,
    val slot: Slot,
    val pitchIndex: Int,
    val string: Int,
    val finger: Offset,
)

@Composable
fun ScoreCanvas(
    score: Score,
    cursor: Cursor?,
    playing: List<EventSpan>,
    mode: EditMode,
    staffSpaceDp: Float,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    /** Notes outside their instrument's range, drawn with a red halo. */
    warnings: Set<NoteRef> = emptySet(),
    /** Tablature entry point: where the next fret number will go. */
    tabTarget: TabTarget? = null,
    onWrite: (part: Int, measure: Int, event: Int, pitchIndex: Int) -> Unit,
    onTabTarget: (part: Int, measure: Int, event: Int, string: Int) -> Unit,
    onSelect: (Cursor) -> Unit,
    /** Pen drawing mode: the symbols recognized from the strokes, once the pen has rested for a moment. */
    onInk: (List<InkSymbol>) -> Unit = {},
    /** Voice of the tapped staff that taps write into (0 = the first). */
    activeVoice: Int = 0,
    /** Changes when the lines should be filled afresh (another score, or the user asked for it). */
    layoutKey: Any = Unit,
) {
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val haptic = LocalHapticFeedback.current
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val widthPx = constraints.maxWidth.toFloat()
        val viewportPx = constraints.maxHeight.toFloat()
        val sp = with(density) { staffSpaceDp.dp.toPx() }
        // Editing keeps the line breaks: a note that widens a measure squeezes it before it jumps to the next line.
        val lineHint = remember(widthPx, sp, score.barsPerSystem, layoutKey) { arrayOfNulls<List<Pair<Int, Int>>>(1) }
        val layout = remember(score, widthPx, sp, layoutKey, activeVoice) {
            ScoreLayouter.layout(score, widthPx, sp, lineHint = lineHint[0], frontVoice = activeVoice).also { lineHint[0] = it.lines }
        }
        val headerPx = sp * 7f
        val totalPx = headerPx + layout.totalHeight + sp * 3f
        val painter = remember { CommandPainter(InkColor.toArgb(), PaperColor.toArgb(), VoiceColors.map { it.toArgb() }.toIntArray()) }
        var preview by remember { mutableStateOf<Target?>(null) }

        // Pen drawing: finished strokes (page coordinates, header removed) and the one being drawn (canvas coordinates).
        val strokes = remember { mutableStateListOf<InkStroke>() }
        val live = remember { mutableStateListOf<Offset>() }
        var inking by remember { mutableStateOf(false) }
        val inkPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND } }
        LaunchedEffect(strokes.size, inking, mode, activeVoice) {
            if (mode != EditMode.DRAW) { strokes.clear(); return@LaunchedEffect }
            if (strokes.isEmpty() || inking) return@LaunchedEffect
            delay(INK_REST_MS)
            val symbols = InkRecognizer.recognize(layout, strokes.toList(), activeVoice)
            strokes.clear()
            onInk(symbols)
        }

        val bandPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
        val haloPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
        val ringPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
        val ghostPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
        val labelPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }

        // Keep the selected event in view.
        LaunchedEffect(cursor, layout) {
            val c = cursor ?: return@LaunchedEffect
            val loc = layout.locate(c.part, c.measure, c.event) ?: return@LaunchedEffect
            val y = headerPx + loc.second
            val top = scrollState.value
            if (y < top + sp * 3f || y > top + viewportPx - sp * 6f) {
                scrollState.animateScrollTo((y - viewportPx / 3f).toInt().coerceAtLeast(0))
            }
        }
        // Follow the music while it plays.
        val firstPlaying = playing.firstOrNull { it.part == 0 } ?: playing.firstOrNull()
        LaunchedEffect(firstPlaying?.measure, layout) {
            val p = firstPlaying ?: return@LaunchedEffect
            val loc = layout.locate(p.part, p.measure, p.event) ?: return@LaunchedEffect
            val y = headerPx + loc.second
            val top = scrollState.value
            if (y < top + sp * 3f || y > top + viewportPx - sp * 6f) {
                scrollState.animateScrollTo((y - viewportPx / 3f).toInt().coerceAtLeast(0))
            }
        }

        fun targetAt(pos: Offset): Target? {
            val y = pos.y - headerPx
            if (y < 0f) return null
            val sys = layout.systemAt(y)
            if (sys < 0) return null
            val row = layout.rowAt(sys, y)
            val info = layout.row(sys, row)
            // On a notation staff the tap goes to the chosen voice of that staff, when it has one.
            val part = if (info.tab) info.part else info.voices.getOrNull(activeVoice) ?: info.part
            val slot = layout.slotAt(sys, row, pos.x, part) ?: return null
            return if (info.tab) {
                Target(sys, row, info.part, true, slot, 0, layout.tabStringAt(sys, row, y), pos)
            } else {
                Target(sys, row, part, false, slot, layout.pitchIndexAt(sys, row, y), 0, pos)
            }
        }

        Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
            Canvas(
                Modifier
                    .width(with(density) { widthPx.toDp() })
                    .height(with(density) { totalPx.toDp() })
                    .background(PaperColor)
                    .pointerInput(layout, mode) {
                        if (mode != EditMode.DRAW) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            inking = true
                            live.clear()
                            live.add(down.position)
                            var cancelled = false
                            while (true) {
                                val event = awaitPointerEvent()
                                // A second finger means "scroll": drop the stroke and let the page move.
                                if (event.changes.count { it.pressed } > 1) { cancelled = true; break }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                live.add(change.position)
                                if (!change.pressed) break
                            }
                            if (!cancelled && live.size >= 2) {
                                val pts = live.toList()
                                strokes.add(InkStroke(FloatArray(pts.size) { pts[it].x }, FloatArray(pts.size) { pts[it].y - headerPx }))
                            } else if (!cancelled && live.size == 1) {
                                // A tap is a tiny filled mark: a quick quarter note.
                                val p = live[0]
                                strokes.add(InkStroke(floatArrayOf(p.x, p.x + 0.1f), floatArrayOf(p.y - headerPx, p.y - headerPx + 0.1f)))
                            }
                            live.clear()
                            inking = false
                        }
                    }
                    .pointerInput(layout, mode) {
                        if (mode == EditMode.DRAW) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val long = awaitLongPressOrCancellation(down.id)
                            if (long == null) {
                                val up = currentEvent.changes.firstOrNull { it.id == down.id }
                                val isTap = up != null && !up.pressed &&
                                    (up.position - down.position).getDistance() < viewConfiguration.touchSlop * 2f
                                if (isTap) {
                                    val t = targetAt(down.position) ?: return@awaitEachGesture
                                    if (mode == EditMode.WRITE) {
                                        if (t.tab) onTabTarget(t.part, t.slot.measure, t.slot.event, t.string)
                                        else onWrite(t.part, t.slot.measure, t.slot.event, t.pitchIndex)
                                    } else {
                                        val y = down.position.y - headerPx
                                        val hit = layout.hitNear(t.system, t.row, down.position.x, y, sp * 3.5f)
                                        if (hit != null) onSelect(Cursor(hit.part, hit.measure, hit.event, hit.head))
                                        else onSelect(Cursor(t.part, t.slot.measure, t.slot.event))
                                    }
                                }
                            } else if (mode == EditMode.WRITE) {
                                val first = targetAt(long.position)
                                if (first == null || first.tab) return@awaitEachGesture
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                preview = first
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.changedToUpIgnoreConsumed()) {
                                        change.consume()
                                        val t = targetAt(change.position)
                                        if (t != null && !t.tab) onWrite(t.part, t.slot.measure, t.slot.event, t.pitchIndex)
                                        break
                                    }
                                    change.consume()
                                    preview = targetAt(change.position)?.takeIf { !it.tab }
                                }
                                preview = null
                            }
                        }
                    },
            ) {
                drawIntoCanvas { c ->
                    val nc = c.nativeCanvas
                    // Title block.
                    val titleCmds = mutableListOf<Cmd>(
                        TextCmd(widthPx / 2f, sp * 3.3f, sp * 2.5f, score.title.ifBlank { "Sin título" }, bold = true),
                    )
                    if (score.composer.isNotBlank()) {
                        titleCmds += TextCmd(widthPx - sp * 1.2f, sp * 5.2f, sp * 1.25f, score.composer, italic = true, align = Align.RIGHT)
                    }
                    painter.draw(nc, titleCmds)

                    val playingKeys = playing.map { Triple(it.part, it.measure, it.event) }.toSet()
                    var top = headerPx
                    layout.systems.forEachIndexed { si, sys ->
                        nc.save()
                        nc.translate(0f, top)
                        // Selected event band and note halos go under the notation.
                        if (cursor != null) {
                            bandPaint.color = accent
                            bandPaint.alpha = 38
                            sys.slots.filter { it.part == cursor.part && it.measure == cursor.measure && it.event == cursor.event }
                                .forEach { s ->
                                    val row = sys.rows.firstOrNull { s.part in it.voices && it.tab == s.tab } ?: return@forEach
                                    nc.drawRoundRect(s.left, row.top - sp, s.right, row.bottom + sp, sp * .4f, sp * .4f, bandPaint)
                                }
                        }
                        // Where the next fret number will be written.
                        if (tabTarget != null) {
                            val row = sys.rows.firstOrNull { it.part == tabTarget.part && it.tab }
                            val slot = sys.slots.firstOrNull {
                                it.tab && it.part == tabTarget.part && it.measure == tabTarget.measure && it.event == tabTarget.event
                            }
                            if (row != null && slot != null) {
                                ringPaint.color = accent
                                ringPaint.alpha = 255
                                ringPaint.strokeWidth = sp * .16f
                                nc.drawCircle(slot.centerX, row.bottom - tabTarget.string * row.lineGap, sp * .95f, ringPaint)
                            }
                        }
                        sys.hits.forEach { h ->
                            if (!h.isRest && !h.tab && warnings.isNotEmpty() && NoteRef(h.part, h.measure, h.event, h.head) in warnings) {
                                haloPaint.color = android.graphics.Color.rgb(229, 57, 53)
                                haloPaint.alpha = 120
                                nc.drawCircle(h.x, h.y, 1.25f * sp, haloPaint)
                            }
                            val selected = cursor != null && h.part == cursor.part && h.measure == cursor.measure &&
                                h.event == cursor.event && (cursor.head < 0 || cursor.head == h.head || h.isRest)
                            val sounding = Triple(h.part, h.measure, h.event) in playingKeys
                            if (selected || sounding) {
                                haloPaint.color = HighlightColor.toArgb()
                                haloPaint.alpha = if (sounding) 170 else 105
                                nc.drawCircle(h.x, h.y, 1.35f * sp, haloPaint)
                            }
                        }
                        painter.draw(nc, sys.commands)
                        nc.restore()
                        top += sys.height
                    }

                    if (strokes.isNotEmpty() || live.isNotEmpty()) {
                        inkPaint.color = accent
                        inkPaint.strokeWidth = sp * 0.16f
                        val path = Path()
                        strokes.forEach { st ->
                            path.moveTo(st.xs[0], st.ys[0] + headerPx)
                            for (i in 1 until st.size) path.lineTo(st.xs[i], st.ys[i] + headerPx)
                        }
                        if (live.isNotEmpty()) {
                            path.moveTo(live[0].x, live[0].y)
                            for (i in 1 until live.size) path.lineTo(live[i].x, live[i].y)
                        }
                        nc.drawPath(path, inkPaint)
                    }

                    preview?.let { pv ->
                        drawPreview(
                            nc, pv, layout, score, headerPx, sp, widthPx, scrollState.value.toFloat(), density.density,
                            painter, accent, ringPaint, ghostPaint, labelPaint,
                        )
                    }
                }
            }
        }
    }
}

private fun drawPreview(
    nc: android.graphics.Canvas,
    pv: Target,
    layout: ScoreLayout,
    score: Score,
    headerPx: Float,
    sp: Float,
    widthPx: Float,
    scrollTop: Float,
    density: Float,
    painter: CommandPainter,
    accent: Int,
    ring: Paint,
    ghost: Paint,
    label: Paint,
) {
    val sys = layout.systems[pv.system]
    val row = sys.rows[pv.row]
    val position = pv.pitchIndex - row.bottomIndex
    val ghostY = headerPx + layout.yOfPosition(pv.system, pv.row, position)
    val ghostX = pv.slot.centerX
    val systemTop = headerPx + layout.systemTop(pv.system)

    fun drawGhost() {
        ghost.color = accent
        ghost.alpha = 200
        nc.save()
        nc.rotate(-20f, ghostX, ghostY)
        nc.drawOval(ghostX - .64f * sp, ghostY - .46f * sp, ghostX + .64f * sp, ghostY + .46f * sp, ghost)
        nc.restore()
        ring.color = accent
        ring.strokeWidth = sp * .12f
        // Ledger lines for notes outside the staff.
        if (position <= -2 || position >= 10) {
            val first = if (position <= -2) -2 else 10
            val end = if (position <= -2) (if (position % 2 == 0) position else position + 1) else (if (position % 2 == 0) position else position - 1)
            var q = first
            while (if (position <= -2) q >= end else q <= end) {
                val y = systemTop + row.bottom - q * sp / 2f
                nc.drawLine(ghostX - 1.05f * sp, y, ghostX + 1.05f * sp, y, ring)
                q += if (position <= -2) -2 else 2
            }
        }
        ring.alpha = 255
    }

    // A guide line across the staff at the chosen height, then the ghost note itself.
    ring.color = accent
    ring.strokeWidth = sp * .08f
    ring.alpha = 110
    nc.drawLine(pv.slot.left, ghostY, pv.slot.right, ghostY, ring)
    ring.alpha = 255
    drawGhost()

    // Magnifier bubble above the finger.
    val r = 56f * density
    val cx = pv.finger.x.coerceIn(r + 6f, widthPx - r - 6f)
    val cy = (pv.finger.y - r * 1.9f).coerceAtLeast(scrollTop + r + 10f)
    val zoom = 2.3f
    nc.save()
    val clip = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
    nc.clipPath(clip)
    ghost.color = PaperColor.toArgb()
    ghost.alpha = 255
    nc.drawCircle(cx, cy, r, ghost)
    nc.translate(cx, cy)
    nc.scale(zoom, zoom)
    nc.translate(-ghostX, -ghostY)
    nc.save()
    nc.translate(0f, systemTop)
    painter.draw(nc, sys.commands)
    nc.restore()
    drawGhost()
    nc.restore()
    ring.color = accent
    ring.strokeWidth = 3f * density
    ring.alpha = 255
    nc.drawCircle(cx, cy, r, ring)

    // Note name under the bubble.
    val part = score.parts[pv.part]
    val fifths = Editing.partFifths(score, part)
    val name = Spelling.name(Spelling.spell(Spelling.midiFromIndex(pv.pitchIndex, fifths), fifths, null))
    label.textSize = 16f * density
    label.isFakeBoldText = true
    val labelY = cy + r + 20f * density
    ghost.color = accent
    ghost.alpha = 235
    nc.drawRoundRect(cx - 38f * density, labelY - 17f * density, cx + 38f * density, labelY + 7f * density, 10f * density, 10f * density, ghost)
    label.color = android.graphics.Color.WHITE
    nc.drawText(name, cx, labelY, label)
}
