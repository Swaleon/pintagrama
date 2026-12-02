package com.pintagrama.core.render

import com.pintagrama.core.model.Anchor
import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.Event
import com.pintagrama.core.model.Jump
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.StaffDisplay
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.model.StemMode
import com.pintagrama.core.model.Voices
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.FretPos
import com.pintagrama.core.music.SpelledPitch
import com.pintagrama.core.music.Spelling
import com.pintagrama.core.music.Tab
import com.pintagrama.core.music.TabKey
import com.pintagrama.core.music.Timeline
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** One staff of a system: the notation staff of an instrument or its tablature. */
class RowInfo(
    val part: Int,
    val tab: Boolean,
    val top: Float,
    /** Y of the bottom line. */
    val bottom: Float,
    /** Number of lines: 5 for notation, one per string for tablature. */
    val lines: Int,
    /** Diatonic index of the pitch on the bottom line (E4 in treble, G2 in bass); unused for tablature. */
    val bottomIndex: Int,
    /** Distance between neighbouring lines. */
    val lineGap: Float,
    /** Every part written on this staff: the part that owns it, then its voices. Just [part] for tablature. */
    val voices: List<Int> = listOf(part),
)

/** One line of the page: a group of measures with every staff stacked. Coordinates are relative to its top. */
class SystemLayout(
    val height: Float,
    val commands: List<Cmd>,
    val hits: List<Hit>,
    val slots: List<Slot>,
    val measures: List<MeasureSpan>,
    val rows: List<RowInfo>,
    val firstMeasure: Int,
)

class ScoreLayout(
    val systems: List<SystemLayout>,
    val sp: Float,
    val width: Float,
    /** First measure and measure count of every line, to hand back as the next layout's `lineHint`. */
    val lines: List<Pair<Int, Int>> = emptyList(),
) {
    val totalHeight: Float get() = systems.sumOf { it.height.toDouble() }.toFloat()

    /** Index of the system containing page-relative [y], or -1. */
    fun systemAt(y: Float): Int {
        var top = 0f
        systems.forEachIndexed { i, s ->
            if (y >= top && y < top + s.height) return i
            top += s.height
        }
        return -1
    }

    fun systemTop(index: Int): Float = systems.take(index).sumOf { it.height.toDouble() }.toFloat()

    fun row(system: Int, row: Int): RowInfo = systems[system].rows[row]

    /** Row (notation staff or tablature) nearest to page-relative [y] inside system [index]. */
    fun rowAt(index: Int, y: Float): Int {
        val s = systems[index]
        val local = y - systemTop(index)
        return s.rows.indices.minByOrNull { abs(local - (s.rows[it].top + s.rows[it].bottom) / 2f) } ?: 0
    }

    /** Staff half-steps above the bottom line for a page-relative [y] on a notation row, clamped. */
    fun staffPosition(index: Int, row: Int, y: Float): Int {
        val r = systems[index].rows[row]
        val local = y - systemTop(index)
        return ((r.bottom - local) / (sp / 2f)).roundToInt().coerceIn(MIN_POSITION, MAX_POSITION)
    }

    /** Diatonic index (see SpelledPitch.index) of the written pitch at page-relative [y] on a notation row. */
    fun pitchIndexAt(index: Int, row: Int, y: Float): Int =
        systems[index].rows[row].bottomIndex + staffPosition(index, row, y)

    /** String (0 = bottom line) nearest to page-relative [y] on a tablature row. */
    fun tabStringAt(index: Int, row: Int, y: Float): Int {
        val r = systems[index].rows[row]
        val local = y - systemTop(index)
        return ((r.bottom - local) / r.lineGap).roundToInt().coerceIn(0, r.lines - 1)
    }

    /** Page-relative y of a staff position on notation row [row] of system [index]. */
    fun yOfPosition(index: Int, row: Int, position: Int): Float =
        systemTop(index) + systems[index].rows[row].bottom - position * sp / 2f

    /** Page-relative y of a string line on tablature row [row]. */
    fun yOfString(index: Int, row: Int, string: Int): Float =
        systemTop(index) + systems[index].rows[row].bottom - string * systems[index].rows[row].lineGap

    /** The event column of row [row] under [x], falling back to the nearest one. [part] is a voice of the staff. */
    fun slotAt(index: Int, row: Int, x: Float, part: Int? = null): Slot? {
        val r = systems[index].rows[row]
        val target = part?.takeIf { it in r.voices && !r.tab } ?: r.part
        val inRow = systems[index].slots.filter { it.part == target && it.tab == r.tab }
        return inRow.firstOrNull { x >= it.left && x < it.right }
            ?: inRow.minByOrNull { min(abs(x - it.left), abs(x - it.right)) }
    }

    /** The measure under [x] in system [index]. */
    fun measureAt(index: Int, x: Float): Int? {
        val spans = systems[index].measures
        return (spans.firstOrNull { x >= it.left && x < it.right }
            ?: spans.minByOrNull { min(abs(x - it.left), abs(x - it.right)) })?.measure
    }

    /** The notehead, fret number or rest closest to the page point ([x], [y]) on row [row], if close enough. */
    fun hitNear(index: Int, row: Int, x: Float, y: Float, maxDistance: Float): Hit? {
        val r = systems[index].rows[row]
        val local = y - systemTop(index)
        return systems[index].hits.filter { it.part in r.voices && it.tab == r.tab }
            .minByOrNull { abs(it.x - x) + abs(it.y - local) }
            ?.takeIf { abs(it.x - x) + abs(it.y - local) <= maxDistance }
    }

    /** System index and page-relative y of an event (on its notation staff if it has one), for scrolling. */
    fun locate(part: Int, measure: Int, event: Int): Pair<Int, Float>? {
        systems.forEachIndexed { i, s ->
            val hit = s.hits.filter { it.part == part && it.measure == measure && it.event == event }
                .let { all -> all.firstOrNull { !it.tab } ?: all.firstOrNull() }
            if (hit != null) return i to systemTop(i) + hit.y
        }
        return null
    }

    companion object {
        const val MIN_POSITION = -9
        const val MAX_POSITION = 17
    }
}

private class HeadPlan(val index: Int, val head: NoteHead, val spelled: SpelledPitch) {
    val pos: Int get() = spelled.index
    var accidental: Int? = null
    var side = 0
    var column = 0
}

private class EventPlan(val part: Int, val measure: Int, val index: Int, val e: Event, val start: Int) {
    var heads: List<HeadPlan> = emptyList()
    var graceSpelled: List<SpelledPitch> = emptyList()
    var leftExtra = 0f
    var slotLeft = 0f
    var slotRight = 0f
    var x = 0f
    var up = true
    var inBeam = false
    var measureRest = false
}

private class RowSpec(val part: Int, val tab: Boolean, val lines: Int)

/**
 * How a part is drawn on a staff it shares. Stems follow the pitch; where [opposed] and another voice has a note
 * sounding at the same time, even voices point up and odd ones down so the stems do not collide.
 */
private class VoiceStyle(
    val voice: Int,
    val count: Int,
    val opposed: Boolean = false,
    val rivals: List<EventPlan> = emptyList(),
) {
    val multi: Boolean get() = count > 1
    val stemsUp: Boolean get() = voice % 2 == 0

    fun soundsWithAnother(ep: EventPlan): Boolean =
        opposed && multi && rivals.any { it.start < ep.start + ep.e.ticks && ep.start < it.start + it.e.ticks }
}

object ScoreLayouter {

    /**
     * Lays the whole score out on a page [width] wide. [sp] is the staff space in output units
     * (pixels on screen, points in the PDF); [margin] is the left/right page margin.
     */
    /** A line keeps the breaks of `lineHint` while its measures fit squeezed to 1 / this share of their natural width. */
    private const val KEEP_BREAKS_SQUEEZE = 1.5f

    fun layout(
        score: Score,
        width: Float,
        sp: Float,
        margin: Float = (sp * 1.1f).roundToInt().toFloat(),
        /**
         * Line breaks of an earlier layout of this score ([ScoreLayout.lines]). While editing, a note that widens a
         * measure would otherwise make the whole measure jump to the next line; with a hint the lines stay as they
         * were unless they really cannot hold their measures. Only used in automatic mode.
         */
        lineHint: List<Pair<Int, Int>>? = null,
        /** Voice drawn last, over the others, on staves with several voices: the one being written into. */
        frontVoice: Int? = null,
    ): ScoreLayout {
        val cap = score.time.measureTicks
        val nParts = score.parts.size
        val nMeasures = score.measureCount
        val fifths = score.parts.map { Editing.partFifths(score, it) }
        val bottomIdx = score.parts.map { it.clef.bottomIndex }

        // Rows: notation staff and/or tablature for every instrument.
        val specs = ArrayList<RowSpec>()
        score.parts.forEachIndexed { p, part ->
            if (part.voice > 0) return@forEachIndexed
            val hasTab = part.tuning.isNotEmpty() && part.display != StaffDisplay.STAFF
            if (!(hasTab && part.display == StaffDisplay.TAB)) specs += RowSpec(p, false, 5)
            if (hasTab) specs += RowSpec(p, true, part.tuning.size)
        }
        val staffRowOf = IntArray(nParts) { p -> specs.indexOfFirst { it.part == Voices.owner(score.parts, p) && !it.tab } }
        val staffCount = Voices.staffCount(score.parts)
        val firstRowOf = IntArray(nParts) { p -> specs.indexOfFirst { it.part == p } }
        val tabAssignments: Map<Int, Map<TabKey, FretPos>> =
            specs.filter { it.tab }.associate { it.part to Tab.assign(score, it.part) }

        // ---------------------------------------------------------------- plans
        val plans = List(nMeasures) { m -> List(nParts) { p -> buildPlans(score, p, m, cap) } }
        resolveAccidentals(score, plans, fifths)

        val onsetsOf = List(nMeasures) { m -> plans[m].flatten().map { it.start }.toSortedSet().toList() }
        val natural = FloatArray(nMeasures)
        val slotWidth = List(nMeasures) { FloatArray(onsetsOf[it].size) }
        for (m in 0 until nMeasures) {
            val onsets = onsetsOf[m]
            var total = 0f
            onsets.forEachIndexed { i, o ->
                val next = onsets.getOrElse(i + 1) { cap }
                val beats = (next - o).toFloat() / TICKS_PER_QUARTER
                val here = plans[m].flatten().filter { it.start == o }
                var extra = 0f
                here.forEach { ep ->
                    var left = 0f
                    if (ep.heads.any { it.accidental != null }) left += 1.2f * sp + (ep.heads.maxOf { it.column }) * 1.1f * sp
                    left += ep.e.grace.size * 1.15f * sp
                    ep.leftExtra = left
                    val dots = ep.e.dots * .6f * sp
                    val seconds = if (ep.heads.size > 1 && hasSecond(ep)) 1.0f * sp else 0f
                    extra = max(extra, left + dots + seconds)
                }
                val w = extra + sp * (1.6f + 1.5f * beats.toDouble().pow(.6).toFloat())
                slotWidth[m][i] = w
                total += w
            }
            val mark = score.mark(m)
            val repeats = (if (mark.repeatStart) 1.3f * sp else 0f) + (if (mark.repeatEnd) 1.3f * sp else 0f)
            natural[m] = max(5f * sp, total + 1.1f * sp + repeats)
        }

        // ------------------------------------------------------------- headers
        val keyW = if (fifths.any { it != 0 }) (fifths.maxOf { abs(it) } * 1.05f + .7f) * sp else 0f
        val nameFont = 1.45f * sp
        fun abbreviation(n: String) = if (n.length <= 4) n else n.take(3) + "."
        fun nameWidth(first: Boolean): Float {
            if (staffCount <= 1) return 0f
            val chars = score.parts.filter { it.voice == 0 }.maxOf { if (first) it.name.length else abbreviation(it.name).length }
            return chars * .56f * nameFont + 1.2f * sp
        }
        fun header(first: Boolean) = nameWidth(first) + .6f * sp + 3.2f * sp + keyW + (if (first) 2.8f * sp else 0f) + .3f * sp

        // -------------------------------------------------------------- systems
        data class Row(val start: Int, val count: Int)
        val rows = mutableListOf<Row>()
        val fixed = score.barsPerSystem
        if (fixed > 0) {
            var i = 0
            while (i < nMeasures) {
                val avail = width - 2 * margin - header(rows.isEmpty())
                var k = min(fixed, nMeasures - i)
                while (k > 1 && k * (i until i + k).maxOf { natural[it] } > avail) k--
                rows += Row(i, k)
                i += k
            }
        } else {
            var i = 0
            while (i < nMeasures) {
                val avail = width - 2 * margin - header(rows.isEmpty())
                val kept = lineHint?.firstOrNull { it.first == i }?.second?.coerceAtMost(nMeasures - i)
                if (kept != null && kept > 0) {
                    var k = kept
                    while (k > 1 && (i until i + k).sumOf { natural[it].toDouble() } > avail * KEEP_BREAKS_SQUEEZE) k--
                    rows += Row(i, k)
                    i += k
                    continue
                }
                var k = 1
                var sum = natural[i]
                while (i + k < nMeasures && sum + natural[i + k] <= avail) { sum += natural[i + k]; k++ }
                rows += Row(i, k)
                i += k
            }
        }

        // Vertical layout shared by all systems.
        val sw = max(.8f, sp * .09f)
        val top0 = 5f * sp
        val rowTop = FloatArray(specs.size)
        val rowBottom = FloatArray(specs.size)
        // Notes far above or below a staff sit on ledger lines and reach into the space of the neighbouring staff:
        // the gap between two staves grows with the highest and the lowest notes written anywhere in the score.
        val ledgerAbove = FloatArray(specs.size)
        val ledgerBelow = FloatArray(specs.size)
        specs.forEachIndexed { r, spec ->
            if (spec.tab) return@forEachIndexed
            for (p in Voices.group(score.parts, spec.part)) for (m in 0 until nMeasures) for (ep in plans[m][p]) {
                if (ep.e.isRest || ep.heads.isEmpty()) continue
                ledgerAbove[r] = max(ledgerAbove[r], (ep.heads.last().pos - bottomIdx[p] - 8) / 2f)
                ledgerBelow[r] = max(ledgerBelow[r], (bottomIdx[p] - ep.heads.first().pos) / 2f)
            }
        }
        var cursorY = top0 + ledgerAbove[0] * sp
        specs.forEachIndexed { r, spec ->
            rowTop[r] = cursorY
            rowBottom[r] = cursorY + (if (spec.tab) max(3f, (spec.lines - 1).toFloat()) else 4f) * sp
            val next = specs.getOrNull(r + 1)
            val normal = if (next == null) 0f else if (next.part == spec.part) 6.5f * sp else 8f * sp
            // 2.5 spaces each side keep room for dynamics, tuplet brackets and the notes' own stems.
            val needed = if (next == null) 0f else (2.5f + ledgerBelow[r] + ledgerAbove[r + 1] + 2.5f) * sp
            cursorY = rowBottom[r] + max(normal, needed)
        }
        val systemH = rowBottom.last() + (5.5f + ledgerBelow.last()) * sp
        val rowInfos = specs.mapIndexed { r, s ->
            RowInfo(
                s.part, s.tab, rowTop[r], rowBottom[r], s.lines, if (s.tab) 0 else bottomIdx[s.part],
                (rowBottom[r] - rowTop[r]) / (s.lines - 1).coerceAtLeast(1),
                if (s.tab) listOf(s.part) else Voices.group(score.parts, s.part),
            )
        }
        val firstStd = rows.firstOrNull()?.count ?: 1

        val systems = rows.mapIndexed { si, row ->
            val first = si == 0
            val last = si == rows.lastIndex
            val x0 = margin
            val x1 = width - margin
            val hdr = header(first)
            val avail = x1 - x0 - hdr
            val measuresIn = (row.start until row.start + row.count).toList()
            val widths: List<Float> = if (fixed > 0) {
                val denom = if (last && row.count < firstStd) firstStd else row.count
                measuresIn.map { avail / denom }
            } else {
                val sum = measuresIn.sumOf { natural[it].toDouble() }.toFloat()
                var fac = avail / sum
                if (last && fac > 1.35f) fac = 1f
                measuresIn.map { natural[it] * fac }
            }
            val xEnd = x0 + hdr + widths.sum()
            val yTop = rowTop.first()
            val yBot = rowBottom.last()

            val cmds = mutableListOf<Cmd>()
            val hits = mutableListOf<Hit>()
            val slots = mutableListOf<Slot>()
            val spans = mutableListOf<MeasureSpan>()

            // Staff and string lines, system barline and brace.
            specs.forEachIndexed { r, spec ->
                for (k in 0 until spec.lines) {
                    val y = rowBottom[r] - k * rowInfos[r].lineGap
                    cmds += LineCmd(x0, y, xEnd, y, sw)
                }
            }
            cmds += LineCmd(x0, yTop, x0, yBot, sw * 1.2f)
            if (staffCount > 1) cmds += LineCmd(x0 - .55f * sp, yTop, x0 - .55f * sp, yBot, .35f * sp)

            // Part names, clefs, key signatures, time signatures.
            specs.forEachIndexed { r, spec ->
                val part = score.parts[spec.part]
                var hx = x0 + .6f * sp
                if (staffCount > 1) {
                    if (r == firstRowOf[spec.part]) {
                        val label = if (first) part.name else abbreviation(part.name)
                        val mid = (rowTop[r] + rowBottom[r]) / 2f
                        cmds += TextCmd(hx, mid + .65f * sp, nameFont, label, align = Align.LEFT)
                    }
                    hx += nameWidth(first)
                }
                if (spec.tab) {
                    val height = rowBottom[r] - rowTop[r]
                    val size = min(1.9f * sp, height / 3.1f)
                    val mid = (rowTop[r] + rowBottom[r]) / 2f
                    listOf("T", "A", "B").forEachIndexed { k, letter ->
                        cmds += TextCmd(hx + 1.2f * sp, mid + (k - 1) * size * 1.05f + size * .36f, size, letter, bold = true)
                    }
                    return@forEachIndexed
                }
                cmds += Glyphs.clef(part.clef, hx + 1.2f * sp, rowBottom[r], sp)
                hx += 3.2f * sp
                val f = fifths[spec.part]
                if (f != 0) {
                    val sharps = f > 0
                    val base = part.clef.keySignaturePositions(sharps, abs(f))
                    for (k in 0 until abs(f)) {
                        cmds += Glyphs.accidental(
                            if (sharps) 1 else -1, hx + .5f * sp + k * 1.05f * sp, rowBottom[r] - base[k] * sp / 2f, sp,
                        )
                    }
                }
                if (first) {
                    val tx = hx + keyW + .9f * sp
                    cmds += GlyphCmd(tx, rowTop[r] + sp, 4f * sp, Glyphs.timeDigits(score.time.beats))
                    cmds += GlyphCmd(tx, rowTop[r] + 3f * sp, 4f * sp, Glyphs.timeDigits(score.time.beatType))
                }
            }

            // Measures. Every column is placed before anything is drawn, so a tie can reach the next measure's first note.
            var mx = x0 + hdr
            measuresIn.forEachIndexed { ri, m ->
                val mw = widths[ri]
                val onsets = onsetsOf[m]
                val padStart = .5f * sp + (if (score.mark(m).repeatStart) 1.3f * sp else 0f)
                val f = mw / natural[m]
                var c = mx + padStart * f
                val slotLeft = FloatArray(onsets.size)
                onsets.indices.forEach { i ->
                    slotLeft[i] = c
                    c += slotWidth[m][i] * f
                }
                for (p in 0 until nParts) for (ep in plans[m][p]) {
                    val i = onsets.indexOf(ep.start)
                    val l = slotLeft[i]
                    val ws = slotWidth[m][i] * f
                    ep.slotLeft = l
                    ep.slotRight = l + ws
                    ep.x = if (ep.measureRest) (mx + mx + mw) / 2f else l + ep.leftExtra + .75f * sp + (ws - slotWidth[m][i]) / 2f
                }
                mx += mw
            }
            mx = x0 + hdr
            measuresIn.forEachIndexed { ri, m ->
                val mw = widths[ri]
                val mark = score.mark(m)
                val left = mx
                val right = mx + mw
                spans += MeasureSpan(m, left, right)
                val f = mw / natural[m]
                val padStart = .5f * sp + (if (mark.repeatStart) 1.3f * sp else 0f)

                specs.forEachIndexed { r, spec ->
                    if (spec.tab) {
                        drawTabMeasure(
                            score, spec.part, m, plans[m][spec.part], tabAssignments[spec.part].orEmpty(),
                            score.parts[spec.part].display == StaffDisplay.TAB,
                            rowTop[r], rowBottom[r], sp, cmds, hits, slots,
                        )
                    } else {
                        val group = Voices.group(score.parts, spec.part)
                        group.sortedBy { if (score.parts[it].voice == frontVoice) 1 else 0 }.forEach { p ->
                            val rivals = group.filter { it != p }.flatMap { q -> plans[m][q].filter { !it.e.isRest } }
                            val style = VoiceStyle(score.parts[p].voice, group.size, score.stemMode == StemMode.AUTO, rivals)
                            if (style.multi) cmds += InkCmd(style.voice + 1)
                            drawPartMeasure(
                                score, p, m, plans[m][p], fifths[p], bottomIdx[p],
                                rowTop[r], rowBottom[r], sp, sw, cmds, hits, slots, style,
                            )
                            if (style.multi) cmds += InkCmd(0)
                        }
                    }
                }

                // Ties that run to the next event (notation staves only).
                for (p in 0 until nParts) {
                    val r = staffRowOf[p]
                    if (r < 0) continue
                    val thisEvents = plans[m][p]
                    val shared = Voices.group(score.parts, Voices.owner(score.parts, p)).size > 1
                    if (shared) cmds += InkCmd(score.parts[p].voice + 1)
                    thisEvents.forEachIndexed { ei, ep ->
                        if (ep.e.isRest) return@forEachIndexed
                        val nextSame = thisEvents.getOrNull(ei + 1)
                        val nextMeasure = if (nextSame == null && ri + 1 < measuresIn.size) plans[m + 1][p].firstOrNull() else null
                        val target = nextSame ?: nextMeasure
                        ep.heads.forEach { h ->
                            if (!h.head.tieToNext) return@forEach
                            val tx = target?.takeIf { t -> t.heads.any { it.head.midi == h.head.midi } }?.x
                            val xa = ep.x + .55f * sp + (if (h.side > 0) 1.1f * sp else 0f)
                            val xb = (tx?.minus(.55f * sp)) ?: (if (target == null) right - .3f * sp else return@forEach)
                            drawTie(cmds, ep, h, xa, xb, rowBottom[r], bottomIdx[p], sp, voiceUp = if (shared) score.parts[p].voice % 2 == 0 else null)
                        }
                    }
                    if (shared) cmds += InkCmd(0)
                }

                // Barlines and repeat signs.
                val staffTops = specs.indices.filter { !specs[it].tab }.map { rowTop[it] }
                if (mark.repeatStart) repeatStartSigns(cmds, left, yTop, yBot, staffTops, sp, sw)
                if (mark.repeatEnd) {
                    repeatEndSigns(cmds, right, yTop, yBot, staffTops, sp, sw)
                    if (mark.repeatTimes > 2) cmds += TextCmd(right - 1.0f * sp, yTop - 1.6f * sp, 1.3f * sp, "${mark.repeatTimes}×", italic = true)
                } else if (m == nMeasures - 1) {
                    cmds += LineCmd(right - .45f * sp, yTop, right - .45f * sp, yBot, sw * 1.1f)
                    cmds += LineCmd(right, yTop, right, yBot, .4f * sp)
                } else {
                    cmds += LineCmd(right, yTop, right, yBot, sw * 1.1f)
                }

                // Text above the first staff: measure number, words, tempo, voltas, jumps.
                val textY = yTop - 4.2f * sp
                if (!first && ri == 0) {
                    cmds += TextCmd(left + .2f * sp, yTop - 1.2f * sp, 1.05f * sp, (m + 1).toString(), italic = true, align = Align.LEFT)
                }
                var tx = left + padStart * f
                val showTempo = mark.tempo != null || (m == 0 && mark.text == null)
                mark.text?.let {
                    cmds += TextCmd(tx, textY, 1.6f * sp, it, bold = true, italic = true, align = Align.LEFT)
                    tx += it.length * .6f * 1.6f * sp + .8f * sp
                }
                if (showTempo) {
                    val bpm = mark.tempo ?: score.tempo
                    cmds += quarterNoteIcon(tx + .4f * sp, textY - .3f * sp, sp)
                    cmds += TextCmd(tx + 1.2f * sp, textY, 1.4f * sp, "= $bpm", align = Align.LEFT)
                }
                if (mark.volta != 0) {
                    val startsHere = m == 0 || score.mark(m - 1).volta != mark.volta
                    val endsHere = m == nMeasures - 1 || score.mark(m + 1).volta != mark.volta
                    val y = yTop - 2.6f * sp
                    val startX = if (startsHere || ri == 0) left + .2f * sp else left
                    cmds += LineCmd(startX, y, right - .2f * sp, y, sw)
                    if (startsHere) {
                        cmds += LineCmd(startX, y, startX, y + 1.6f * sp, sw)
                        cmds += TextCmd(startX + .4f * sp, y + 1.3f * sp, 1.3f * sp, "${mark.volta}.", italic = true, align = Align.LEFT)
                    } else if (ri == 0) {
                        cmds += TextCmd(startX + .4f * sp, y + 1.3f * sp, 1.3f * sp, "${mark.volta}.", italic = true, align = Align.LEFT)
                    }
                    if (endsHere && !mark.repeatEnd) cmds += LineCmd(right - .2f * sp, y, right - .2f * sp, y + 1.6f * sp, sw)
                }
                val anchorY = yTop - 1.8f * sp
                when (mark.anchor) {
                    Anchor.SEGNO -> cmds += TextCmd(left + padStart * f, anchorY, 1.4f * sp, "Segno", bold = true, italic = true, align = Align.LEFT)
                    Anchor.CODA -> cmds += TextCmd(left + padStart * f, anchorY, 1.4f * sp, "Coda", bold = true, italic = true, align = Align.LEFT)
                    Anchor.TO_CODA -> cmds += TextCmd(right - .4f * sp, anchorY, 1.4f * sp, "To Coda", bold = true, italic = true, align = Align.RIGHT)
                    Anchor.FINE -> cmds += TextCmd(right - .4f * sp, anchorY, 1.4f * sp, "Fine", bold = true, italic = true, align = Align.RIGHT)
                    null -> {}
                }
                mark.jump?.let {
                    cmds += TextCmd(right - .4f * sp, anchorY - 1.6f * sp, 1.4f * sp, jumpText(it), bold = true, italic = true, align = Align.RIGHT)
                }
                mx = right
            }

            // Ties arriving from the previous system.
            if (row.start > 0) {
                for (p in 0 until nParts) {
                    val r = staffRowOf[p]
                    if (r < 0) continue
                    val prev = plans[row.start - 1][p].lastOrNull()
                    val firstEvent = plans[row.start][p].firstOrNull()
                    if (prev != null && firstEvent != null && !prev.e.isRest && !firstEvent.e.isRest) {
                        firstEvent.heads.forEach { h ->
                            if (prev.heads.any { it.head.midi == h.head.midi && it.head.tieToNext }) {
                                val shared = Voices.group(score.parts, Voices.owner(score.parts, p)).size > 1
                                if (shared) cmds += InkCmd(score.parts[p].voice + 1)
                                drawTie(cmds, firstEvent, h, x0 + hdr, firstEvent.x - .55f * sp, rowBottom[r], bottomIdx[p], sp, voiceUp = if (shared) score.parts[p].voice % 2 == 0 else null)
                                if (shared) cmds += InkCmd(0)
                            }
                        }
                    }
                }
            }

            SystemLayout(
                height = systemH,
                commands = cmds,
                hits = hits,
                slots = slots,
                measures = spans,
                rows = rowInfos,
                firstMeasure = row.start,
            )
        }
        return ScoreLayout(systems, sp, width, rows.map { it.start to it.count })
    }

    // ------------------------------------------------------------------ plans

    private fun buildPlans(score: Score, part: Int, measure: Int, cap: Int): List<EventPlan> {
        val p = score.parts[part]
        val m = p.measures.getOrNull(measure) ?: com.pintagrama.core.model.Measure()
        val events = Timeline.events(m, cap)
        val starts = Timeline.starts(events)
        val whole = m.events.isEmpty()
        return events.mapIndexed { i, e ->
            EventPlan(part, measure, i, e, starts[i]).also { it.measureRest = whole && e.isRest }
        }
    }

    /**
     * Spells every head and decides which accidentals are printed. An accidental holds for the rest of the measure on
     * its staff, across all the voices written there; a note tied over from the previous measure prints none, but it
     * does not carry its accidental to later notes of the new measure, which restate it.
     */
    private fun resolveAccidentals(score: Score, plans: List<List<List<EventPlan>>>, fifths: List<Int>) {
        for (owner in Voices.owners(score.parts)) {
            val group = Voices.group(score.parts, owner)
            val keyAlt = Spelling.keyAlterations(fifths[owner])
            val prevTied = HashMap<Int, Set<Int>>()
            for (m in plans.indices) {
                val seen = HashMap<Int, Int>()
                val inOrder = group.flatMap { pi -> plans[m][pi].map { pi to it } }
                    .sortedWith(compareBy({ it.second.start }, { group.indexOf(it.first) }))
                for ((pi, ep) in inOrder) {
                    val part = score.parts[pi]
                    val fifthsHere = fifths[pi]
                    val tiedIn = prevTied[pi].orEmpty()
                    ep.heads = ep.e.notes.mapIndexed { hi, h ->
                        val written = Editing.writtenMidi(part, h.midi, ep.e.ottava)
                        HeadPlan(hi, h, Spelling.spell(written, fifthsHere, h.alter))
                    }.sortedBy { it.pos }
                    ep.heads.forEach { hp ->
                        val before = seen[hp.pos] ?: keyAlt[hp.spelled.step]
                        if (hp.head.midi in tiedIn) {
                            hp.accidental = null
                        } else {
                            hp.accidental = if (hp.spelled.alter != before) hp.spelled.alter else null
                            seen[hp.pos] = hp.spelled.alter
                        }
                    }
                    // Stack accidentals of a chord in columns so they never overlap.
                    val columns = ArrayList<MutableList<Int>>()
                    ep.heads.filter { it.accidental != null }.sortedByDescending { it.pos }.forEach { hp ->
                        var c = 0
                        while (true) {
                            if (c == columns.size) columns += mutableListOf<Int>()
                            if (columns[c].none { abs(it - hp.pos) < 6 }) break
                            c++
                        }
                        columns[c] += hp.pos
                        hp.column = c
                    }
                    ep.graceSpelled = ep.e.grace.map {
                        Spelling.spell(Editing.writtenMidi(part, it.midi, ep.e.ottava), fifthsHere, it.alter)
                    }
                    prevTied[pi] = if (ep.e.isRest) emptySet() else ep.e.notes.filter { it.tieToNext }.map { it.midi }.toSet()
                }
            }
        }
    }

    private fun hasSecond(ep: EventPlan): Boolean =
        ep.heads.zipWithNext().any { (a, b) -> b.pos - a.pos == 1 }

    // ----------------------------------------------------------------- tablature

    /** Fret numbers on the strings; with [rhythm] (tablature without notation) also stems, flags and rests. */
    private fun drawTabMeasure(
        score: Score,
        part: Int,
        measure: Int,
        events: List<EventPlan>,
        assignment: Map<TabKey, FretPos>,
        rhythm: Boolean,
        rowTop: Float,
        rowBottom: Float,
        sp: Float,
        cmds: MutableList<Cmd>,
        hits: MutableList<Hit>,
        slots: MutableList<Slot>,
    ) {
        val fontSize = 1.35f * sp
        events.forEach { ep ->
            slots += Slot(part, measure, ep.index, ep.slotLeft, ep.slotRight, ep.x, tab = true)
            if (ep.e.isRest) {
                if (rhythm) {
                    val staffTop = rowTop + ((rowBottom - rowTop) - 4f * sp) / 2f
                    val type = if (ep.measureRest) NoteType.WHOLE else ep.e.type
                    cmds += Glyphs.rest(type, if (ep.measureRest) 0 else ep.e.dots, ep.x, staffTop, sp)
                }
                hits += Hit(part, measure, ep.index, -1, ep.x, (rowTop + rowBottom) / 2f, true, tab = true)
                return@forEach
            }
            ep.e.notes.forEachIndexed { hi, _ ->
                val pos = assignment[TabKey(measure, ep.index, hi)] ?: return@forEachIndexed
                val y = rowBottom - pos.string * (rowBottom - rowTop) / (score.parts[part].tuning.size - 1).coerceAtLeast(1)
                val text = pos.fret.toString()
                val w = text.length * .66f * fontSize + .5f * sp
                cmds += RectCmd(ep.x - w / 2f, y - fontSize * .55f, w, fontSize * 1.1f, Fill.PAPER)
                cmds += TextCmd(ep.x, y + fontSize * .36f, fontSize, text, bold = true)
                hits += Hit(part, measure, ep.index, hi, ep.x, y, false, tab = true, string = pos.string, fret = pos.fret)
            }
            if (rhythm && ep.e.type != NoteType.WHOLE) {
                val tip = rowBottom + 3.6f * sp
                cmds += LineCmd(ep.x, rowBottom + 1.1f * sp, ep.x, tip, .13f * sp)
                if (ep.e.type == NoteType.EIGHTH || ep.e.type == NoteType.SIXTEENTH) {
                    val flags = if (ep.e.type == NoteType.SIXTEENTH) 2 else 1
                    for (k in 0 until flags) {
                        val yy = tip - k * .9f * sp
                        cmds += path(.2f * sp) {
                            move(ep.x, yy)
                            cubic(ep.x + .2f * sp, yy - .9f * sp, ep.x + 1.3f * sp, yy - 1.1f * sp, ep.x + .9f * sp, yy - 2.4f * sp)
                        }
                    }
                }
            }
            if (rhythm) {
                for (d in 0 until ep.e.dots) {
                    cmds += EllipseCmd(ep.x + (1.0f + .5f * d) * sp, rowBottom + 2.4f * sp, .17f * sp, .17f * sp, 0f, Fill.INK)
                }
            }
        }
    }

    // ----------------------------------------------------------------- drawing

    private fun drawPartMeasure(
        score: Score,
        part: Int,
        measure: Int,
        events: List<EventPlan>,
        fifths: Int,
        bottomIdx: Int,
        staffTop: Float,
        yB: Float,
        sp: Float,
        sw: Float,
        cmds: MutableList<Cmd>,
        hits: MutableList<Hit>,
        slots: MutableList<Slot>,
        style: VoiceStyle = VoiceStyle(0, 1),
    ) {
        val yMid = staffTop + 2 * sp
        val rx = .64f * sp
        val ry = .46f * sp
        val stemLen = 3.4f * sp
        fun yOf(pos: Int) = yB - (pos - bottomIdx) * sp / 2f

        // Stem direction and beam groups.
        val beatTicks = score.time.beamGroupTicks
        val groups = mutableListOf<List<EventPlan>>()
        val groupBeats = mutableListOf<Int>()
        var group = mutableListOf<EventPlan>()
        var groupBeat = -1
        fun flush() {
            if (group.size > 1) { groups += group; groupBeats += groupBeat }
            group = mutableListOf()
        }
        events.forEach { ep ->
            val beamable = !ep.e.isRest && (ep.e.type == NoteType.EIGHTH || ep.e.type == NoteType.SIXTEENTH)
            if (beamable) {
                val beat = floor(ep.start.toDouble() / beatTicks + 1e-9).toInt()
                if (group.isNotEmpty() && groupBeat != beat) flush()
                groupBeat = beat
                group += ep
            } else flush()
        }
        flush()
        // In 4/4 two beats of plain eighths share one beam (beats 1-2 and 3-4), never across the middle of the measure.
        if (score.time.beats == 4 && score.time.beatType == 4) {
            fun plainBeat(i: Int) = groups[i].size == 2 && groups[i].all { it.e.type == NoteType.EIGHTH && it.e.dots == 0 && it.e.tuplet == null } &&
                groups[i].first().start == groupBeats[i] * beatTicks
            var i = 0
            while (i + 1 < groups.size) {
                if (groupBeats[i] % 2 == 0 && groupBeats[i + 1] == groupBeats[i] + 1 && plainBeat(i) && plainBeat(i + 1)) {
                    groups[i] = groups[i] + groups[i + 1]
                    groups.removeAt(i + 1)
                    groupBeats.removeAt(i + 1)
                }
                i++
            }
        }
        events.forEach { ep ->
            if (!ep.e.isRest) {
                val mid = (ep.heads.first().pos + ep.heads.last().pos) / 2.0
                ep.up = mid < bottomIdx + 4
            }
        }
        groups.forEach { g ->
            val avg = g.sumOf { (it.heads.first().pos + it.heads.last().pos) / 2.0 } / g.size - (bottomIdx + 4)
            g.forEach { it.up = avg < 0; it.inBeam = true }
        }
        if (style.opposed) {
            events.filter { !it.e.isRest && style.soundsWithAnother(it) }.forEach { it.up = style.stemsUp }
            groups.filter { g -> g.any { style.soundsWithAnother(it) } }.forEach { g -> g.forEach { it.up = style.stemsUp } }
        }

        fun stemTip(ep: EventPlan): Float {
            val topY = yOf(ep.heads.last().pos)
            val botY = yOf(ep.heads.first().pos)
            return if (ep.up) min(topY - stemLen, yMid) else max(botY + stemLen, yMid)
        }

        events.forEach { ep ->
            slots += Slot(part, measure, ep.index, ep.slotLeft, ep.slotRight, ep.x)
            if (ep.e.isRest) {
                val type = if (ep.measureRest) NoteType.WHOLE else ep.e.type
                val dots = if (ep.measureRest) 0 else ep.e.dots
                // In a shared staff the rests of the lower voices move down and those of the upper ones up; the whole-measure
                // rest of a voice with nothing written is faint (and not printed) but can still be tapped.
                val shift = if (style.multi && !ep.measureRest) (if (style.stemsUp) -1.5f else 1.5f) * sp else 0f
                val ghost = style.voice > 0 && ep.measureRest
                if (ghost) cmds += InkCmd(style.voice + 1, ghost = true)
                cmds += Glyphs.rest(type, dots, ep.x, staffTop + shift, sp)
                if (ghost) cmds += InkCmd(style.voice + 1)
                hits += Hit(part, measure, ep.index, -1, ep.x, yMid + shift, true)
                return@forEach
            }
            val cx = ep.x
            // Side displacement of seconds.
            var prevSide = 0
            var prevPos = Int.MIN_VALUE
            val ordered = if (ep.up) ep.heads else ep.heads.reversed()
            ordered.forEach { hp ->
                hp.side = 0
                val adjacent = if (ep.up) hp.pos - prevPos == 1 else prevPos - hp.pos == 1
                if (prevPos != Int.MIN_VALUE && adjacent && prevSide == 0) hp.side = if (ep.up) 1 else -1
                prevSide = hp.side
                prevPos = hp.pos
            }
            val minPos = ep.heads.first().pos - bottomIdx
            val maxPos = ep.heads.last().pos - bottomIdx
            val ledgerRight = if (ep.heads.any { it.side > 0 }) 2.3f * sp else 1.05f * sp
            val ledgerLeft = if (ep.heads.any { it.side < 0 }) 2.3f * sp else 1.05f * sp
            if (minPos <= -2) {
                val end = if (minPos % 2 == 0) minPos else minPos + 1
                var q = -2
                while (q >= end) {
                    val y = yB - q * sp / 2f
                    cmds += LineCmd(cx - ledgerLeft, y, cx + ledgerRight, y, sw * 1.3f)
                    q -= 2
                }
            }
            if (maxPos >= 10) {
                val end = if (maxPos % 2 == 0) maxPos else maxPos - 1
                var q = 10
                while (q <= end) {
                    val y = yB - q * sp / 2f
                    cmds += LineCmd(cx - ledgerLeft, y, cx + ledgerRight, y, sw * 1.3f)
                    q += 2
                }
            }

            // Grace notes, then accidentals, then heads.
            val accSpace = if (ep.heads.any { it.accidental != null }) 1.2f * sp + ep.heads.maxOf { it.column } * 1.1f * sp else 0f
            ep.graceSpelled.forEachIndexed { gi, gs ->
                val gx = cx - 1.35f * sp - accSpace - (ep.graceSpelled.size - gi - 1) * 1.15f * sp
                val gy = yOf(gs.index)
                cmds += GlyphCmd(gx, gy, 4f * sp * .68f, Glyphs.NOTEHEAD_BLACK)
                cmds += LineCmd(gx + rx * .68f - .04f * sp, gy, gx + rx * .68f - .04f * sp, gy - 2.3f * sp, .1f * sp)
                if (gi == 0) cmds += LineCmd(gx - .2f * sp, gy - 1.5f * sp, gx + 1.2f * sp, gy - 2.1f * sp, .1f * sp)
                val keyAlt = Spelling.keyAlterations(fifths)[gs.step]
                if (gs.alter != keyAlt) cmds += Glyphs.accidental(gs.alter, gx - .9f * sp, gy, sp * .7f)
                val pos = gs.index - bottomIdx
                if (pos <= -2 || pos >= 10) {
                    val y = yB - (if (pos % 2 == 0) pos else if (pos < 0) pos + 1 else pos - 1) * sp / 2f
                    cmds += LineCmd(gx - .8f * sp, y, gx + .8f * sp, y, sw * 1.2f)
                }
            }
            ep.heads.forEach { hp ->
                val hy = yOf(hp.pos)
                val hx = cx + hp.side * 2f * rx * .96f
                hp.accidental?.let {
                    cmds += Glyphs.accidental(it, cx - 1.35f * sp - hp.column * 1.1f * sp, hy, sp)
                }
                cmds += GlyphCmd(
                    hx, hy, 4f * sp,
                    when (ep.e.type) {
                        NoteType.WHOLE -> Glyphs.NOTEHEAD_WHOLE
                        NoteType.HALF -> Glyphs.NOTEHEAD_HALF
                        else -> Glyphs.NOTEHEAD_BLACK
                    },
                )
                for (d in 0 until ep.e.dots) {
                    val dy = if ((hp.pos - bottomIdx) % 2 == 0) hy - sp / 2f else hy
                    cmds += EllipseCmd(hx + (1.1f + .5f * d) * sp, dy, .17f * sp, .17f * sp, 0f, Fill.INK)
                }
                hits += Hit(part, measure, ep.index, hp.index, hx, hy, false)
            }

            // Single (unbeamed) stem and flags.
            if (ep.e.type != NoteType.WHOLE && !ep.inBeam) {
                val sx = if (ep.up) cx + rx - .06f * sp else cx - rx + .06f * sp
                val tip = stemTip(ep)
                val from = if (ep.up) yOf(ep.heads.first().pos) else yOf(ep.heads.last().pos)
                cmds += LineCmd(sx, from, sx, tip, .13f * sp)
                if (ep.e.type == NoteType.EIGHTH || ep.e.type == NoteType.SIXTEENTH) {
                    cmds += GlyphCmd(sx - .06f * sp, tip, 4f * sp, Glyphs.flag(ep.e.type == NoteType.SIXTEENTH, ep.up), Align.LEFT)
                }
            }

            ep.e.dynamic?.let { d ->
                val lowest = yOf(ep.heads.first().pos)
                val y = max(yB + 3.4f * sp, lowest + 2.4f * sp)
                val letters = Glyphs.dynamic(d)
                cmds += if (letters != null) GlyphCmd(cx, y, 3.4f * sp, letters) else TextCmd(cx, y, 1.6f * sp, d, bold = true, italic = true)
            }
        }

        // Beamed groups.
        groups.forEach { g ->
            val up = g[0].up
            val by = if (up) g.minOf { stemTip(it) } else g.maxOf { stemTip(it) }
            g.forEach { ep ->
                val sx = if (up) ep.x + rx - .06f * sp else ep.x - rx + .06f * sp
                val from = if (up) yOf(ep.heads.first().pos) else yOf(ep.heads.last().pos)
                cmds += LineCmd(sx, from, sx, by, .13f * sp)
            }
            val bt = .5f * sp
            val dir = if (up) 1f else -1f
            fun stemX(ep: EventPlan) = if (up) ep.x + rx - .06f * sp else ep.x - rx + .06f * sp
            fun beam(xl: Float, xr: Float, k: Int) {
                val y = by + dir * k * .8f * sp - (if (up) 0f else bt)
                cmds += RectCmd(xl, y, xr - xl, bt)
            }
            beam(stemX(g.first()) - .065f * sp, stemX(g.last()) + .065f * sp, 0)
            for (k in g.indices) {
                val ep = g[k]
                if (ep.e.type != NoteType.SIXTEENTH) continue
                val next = g.getOrNull(k + 1)
                val prev = g.getOrNull(k - 1)
                val toNext = next != null && next.e.type == NoteType.SIXTEENTH
                val toPrev = prev != null && prev.e.type == NoteType.SIXTEENTH
                if (toNext) beam(stemX(ep) - .065f * sp, stemX(next!!) + .065f * sp, 1)
                else if (!toPrev) {
                    if (next != null) beam(stemX(ep) - .065f * sp, stemX(ep) + 1.1f * sp, 1)
                    else beam(stemX(ep) - 1.1f * sp, stemX(ep) + .065f * sp, 1)
                }
            }
        }

        // Tuplet numbers (with a bracket when the notes are not joined by a beam).
        var i = 0
        while (i < events.size) {
            val t = events[i].e.tuplet
            if (t == null) { i++; continue }
            var j = i
            while (j + 1 < events.size && events[j + 1].e.tuplet?.group == t.group && events[j + 1].e.tuplet?.actual == t.actual) j++
            val members = events.subList(i, j + 1)
            val pitched = members.filter { !it.e.isRest }
            val up = pitched.count { it.up } * 2 >= pitched.size.coerceAtLeast(1)
            val beamed = pitched.isNotEmpty() && pitched.all { it.inBeam } && groups.any { g -> members.all { m -> m in g || m.e.isRest } }
            val xa = members.first().x
            val xb = members.last().x
            val tips = pitched.map { stemTip(it) }
            val edge = if (pitched.isEmpty()) yMid
            else if (up) min(tips.min(), pitched.minOf { yOf(it.heads.last().pos) }) - 1.3f * sp
            else max(tips.max(), pitched.maxOf { yOf(it.heads.first().pos) }) + 1.9f * sp
            val y = if (up) min(edge, staffTop - .8f * sp) else max(edge, yB + .8f * sp)
            val mid = (xa + xb) / 2f
            if (!beamed) {
                val hook = if (up) .8f * sp else -.8f * sp
                cmds += LineCmd(xa, y, mid - .9f * sp, y, sw)
                cmds += LineCmd(mid + .9f * sp, y, xb, y, sw)
                cmds += LineCmd(xa, y, xa, y + hook, sw)
                cmds += LineCmd(xb, y, xb, y + hook, sw)
            }
            cmds += TextCmd(mid, y + .5f * sp, 1.3f * sp, t.actual.toString(), italic = true)
            i = j + 1
        }

        // 8va / 8vb lines over runs of events.
        i = 0
        while (i < events.size) {
            val o = events[i].e.ottava
            if (o == 0 || events[i].e.isRest) { i++; continue }
            var j = i
            while (j + 1 < events.size && (events[j + 1].e.ottava == o || events[j + 1].e.isRest)) j++
            while (events[j].e.isRest) j--
            val run = events.subList(i, j + 1).filter { !it.e.isRest }
            if (o > 0) {
                val y = min(staffTop - 1.8f * sp, run.minOf { yOf(it.heads.last().pos) } - 1.6f * sp)
                cmds += TextCmd(run.first().x - .6f * sp, y + .4f * sp, 1.2f * sp, "8va", italic = true, align = Align.LEFT)
                dashedLine(cmds, run.first().x + 1.8f * sp, run.last().x + .6f * sp, y, sw, sp)
                cmds += LineCmd(run.last().x + .6f * sp, y, run.last().x + .6f * sp, y + .9f * sp, sw)
            } else {
                val y = max(yB + 1.8f * sp, run.maxOf { yOf(it.heads.first().pos) } + 1.6f * sp)
                cmds += TextCmd(run.first().x - .6f * sp, y + .4f * sp, 1.2f * sp, "8vb", italic = true, align = Align.LEFT)
                dashedLine(cmds, run.first().x + 1.8f * sp, run.last().x + .6f * sp, y, sw, sp)
                cmds += LineCmd(run.last().x + .6f * sp, y, run.last().x + .6f * sp, y - .9f * sp, sw)
            }
            i = j + 1
        }
    }

    private fun dashedLine(cmds: MutableList<Cmd>, x1: Float, x2: Float, y: Float, sw: Float, sp: Float) {
        var x = x1
        while (x < x2) {
            cmds += LineCmd(x, y, min(x + .6f * sp, x2), y, sw)
            x += 1.0f * sp
        }
    }

    private fun drawTie(
        cmds: MutableList<Cmd>,
        ep: EventPlan,
        head: HeadPlan,
        xa: Float,
        xb: Float,
        yB: Float,
        bottomIdx: Int,
        sp: Float,
        /** In a staff shared by voices a tie curves away from the other voice: up for the upper voice, down for the lower. */
        voiceUp: Boolean? = null,
    ) {
        if (xb - xa < .5f * sp) return
        val below = when {
            voiceUp != null -> !voiceUp
            ep.heads.size > 1 -> head === ep.heads.first()
            else -> !ep.up
        }
        val dir = if (below) 1f else -1f
        val hy = yB - (head.pos - bottomIdx) * sp / 2f
        val y0 = hy + dir * .75f * sp
        val yc = y0 + dir * (.7f * sp + min(1.2f * sp, (xb - xa) * .08f))
        // A crescent, thick in the middle and sharp at the ends, as an engraver draws it.
        val inner = yc - dir * .62f * sp
        cmds += path(0f, fill = true) {
            move(xa, y0)
            quad((xa + xb) / 2f, yc, xb, y0)
            quad((xa + xb) / 2f, inner, xa, y0)
        }
    }

    private fun quarterNoteIcon(x: Float, y: Float, sp: Float): List<Cmd> = listOf(
        EllipseCmd(x, y, .5f * sp, .36f * sp, -20f, Fill.INK),
        LineCmd(x + .45f * sp, y, x + .45f * sp, y - 2.2f * sp, .1f * sp),
    )

    private fun repeatStartSigns(
        cmds: MutableList<Cmd>, x: Float, top: Float, bottom: Float, staffTops: List<Float>, sp: Float, sw: Float,
    ) {
        cmds += LineCmd(x + .2f * sp, top, x + .2f * sp, bottom, .4f * sp)
        cmds += LineCmd(x + .75f * sp, top, x + .75f * sp, bottom, sw)
        for (t in staffTops) {
            cmds += EllipseCmd(x + 1.3f * sp, t + 1.5f * sp, .17f * sp, .17f * sp, 0f, Fill.INK)
            cmds += EllipseCmd(x + 1.3f * sp, t + 2.5f * sp, .17f * sp, .17f * sp, 0f, Fill.INK)
        }
    }

    private fun repeatEndSigns(
        cmds: MutableList<Cmd>, x: Float, top: Float, bottom: Float, staffTops: List<Float>, sp: Float, sw: Float,
    ) {
        cmds += LineCmd(x - .2f * sp, top, x - .2f * sp, bottom, .4f * sp)
        cmds += LineCmd(x - .75f * sp, top, x - .75f * sp, bottom, sw)
        for (t in staffTops) {
            cmds += EllipseCmd(x - 1.3f * sp, t + 1.5f * sp, .17f * sp, .17f * sp, 0f, Fill.INK)
            cmds += EllipseCmd(x - 1.3f * sp, t + 2.5f * sp, .17f * sp, .17f * sp, 0f, Fill.INK)
        }
    }

    private fun jumpText(j: Jump) = when (j) {
        Jump.DA_CAPO -> "D.C."
        Jump.DA_CAPO_AL_FINE -> "D.C. al Fine"
        Jump.DA_CAPO_AL_CODA -> "D.C. al Coda"
        Jump.DAL_SEGNO -> "D.S."
        Jump.DAL_SEGNO_AL_FINE -> "D.S. al Fine"
        Jump.DAL_SEGNO_AL_CODA -> "D.S. al Coda"
    }
}
