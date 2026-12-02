package com.pintagrama.core.render

import com.pintagrama.core.model.NoteType
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** One pen stroke in page coordinates (the same ones [ScoreLayout] uses). */
class InkStroke(val xs: FloatArray, val ys: FloatArray) {
    init {
        require(xs.size == ys.size && xs.isNotEmpty())
    }

    val size: Int get() = xs.size
}

/** What the pen drew, already tied to a place in the score. [event] is the event column it lands on. */
sealed interface InkSymbol {
    val part: Int
    val measure: Int
    val event: Int
}

/** A note drawn at staff height [pitchIndex] (see SpelledPitch.index); [accidental] is -1, 0 (natural) or 1, or null. */
data class InkNote(
    override val part: Int,
    override val measure: Int,
    override val event: Int,
    val pitchIndex: Int,
    val type: NoteType,
    val dots: Int,
    val accidental: Int?,
) : InkSymbol

data class InkRest(
    override val part: Int,
    override val measure: Int,
    override val event: Int,
    val type: NoteType,
    val dots: Int,
) : InkSymbol

/** A slur drawn from this event to the next one: the note is tied. */
data class InkTie(override val part: Int, override val measure: Int, override val event: Int) : InkSymbol

/**
 * Turns hand-drawn strokes into notes, rests, accidentals, dots and ties placed on the staff.
 *
 * Works symbol by symbol on simple shapes: a notehead (filled scribble or open ring), an optional stem and flags,
 * a dot to its right, an accidental to its left, a horizontal bar for half/whole rests, a zigzag for a quarter
 * rest and an arc over two notes for a tie. Sizes are measured in staff spaces so it works at any zoom.
 */
object InkRecognizer {
    private const val JOIN = 0.55f

    fun recognize(layout: ScoreLayout, strokes: List<InkStroke>, voice: Int = 0): List<InkSymbol> {
        // On a staff with several voices the pen writes into the chosen one.
        fun slotAt(sys: Int, row: Int, x: Float) = layout.slotAt(sys, row, x, layout.row(sys, row).voices.getOrNull(voice))
        val sp = layout.sp
        val shapes = strokes.map { Shape.of(it, sp) }
        val clusters = cluster(shapes)
        val first = clusters.map { c -> classify(c).let { (kind, type) -> Classified(c, kind, type) } }
        // A lone dot with nothing to prolong is a quick quarter note, not an augmentation dot.
        val classified = first.map { d ->
            val prolongs = d.kind == Kind.DOT && first.any {
                it !== d && (it.kind == Kind.NOTE || it.kind == Kind.REST_BAR || it.kind == Kind.REST_QUARTER || it.kind == Kind.REST_EIGHTH) &&
                    d.cluster.cx - it.cluster.right in -0.3f * sp..2.0f * sp &&
                    abs(d.cluster.cy - (it.cluster.head?.cy ?: it.cluster.cy)) < 1.2f * sp
            }
            if (d.kind == Kind.DOT && !prolongs) Classified(d.cluster, Kind.NOTE, NoteType.QUARTER) else d
        }

        val out = ArrayList<InkSymbol>()
        val heads = classified.filter { it.kind == Kind.NOTE }
        val usedAsPart = HashSet<Classified>()

        // Dots and accidentals belong to the note they sit next to.
        val noteInfo = heads.map { c ->
            val head = c.cluster.head!!
            var dots = 0
            var accidental: Int? = null
            for (other in classified) {
                if (other === c || other in usedAsPart) continue
                if (other.kind == Kind.DOT) {
                    val dx = other.cluster.cx - c.cluster.right
                    if (dx in -0.3f * sp..2.0f * sp && abs(other.cluster.cy - head.cy) < 0.9f * sp) {
                        dots++
                        usedAsPart += other
                    }
                } else if (other.kind == Kind.SHARP || other.kind == Kind.FLAT || other.kind == Kind.NATURAL) {
                    val dx = c.cluster.left - other.cluster.cx
                    if (dx in -0.2f * sp..3.2f * sp && abs(other.cluster.cy - head.cy) < 2.0f * sp) {
                        accidental = when (other.kind) { Kind.SHARP -> 1; Kind.FLAT -> -1; else -> 0 }
                        usedAsPart += other
                    }
                }
            }
            Triple(c, dots, accidental)
        }

        for ((c, dots, accidental) in noteInfo) {
            val head = c.cluster.head!!
            val sys = layout.systemAt(head.cy)
            if (sys < 0) continue
            val row = layout.rowAt(sys, head.cy)
            if (layout.row(sys, row).tab) continue
            val slot = slotAt(sys, row, head.cx) ?: continue
            out += InkNote(
                slot.part, slot.measure, slot.event, layout.pitchIndexAt(sys, row, head.cy),
                c.noteType, min(dots, 2), accidental,
            )
        }

        for (c in classified) {
            if (c in usedAsPart) continue
            val cl = c.cluster
            when (c.kind) {
                Kind.REST_BAR, Kind.REST_QUARTER, Kind.REST_EIGHTH -> {
                    val sys = layout.systemAt(cl.cy)
                    if (sys < 0) continue
                    val row = layout.rowAt(sys, cl.cy)
                    if (layout.row(sys, row).tab) continue
                    val slot = slotAt(sys, row, cl.cx) ?: continue
                    val type = when (c.kind) {
                        // Half rest sits on the middle line (half-step 4), whole rest hangs from the one above (6).
                        Kind.REST_BAR -> if (cl.cy <= layout.yOfPosition(sys, row, 5)) NoteType.WHOLE else NoteType.HALF
                        Kind.REST_QUARTER -> NoteType.QUARTER
                        else -> NoteType.EIGHTH
                    }
                    val dots = classified.count {
                        it.kind == Kind.DOT && it !in usedAsPart && it.cluster.cx - cl.right in -0.3f * sp..2.0f * sp &&
                            abs(it.cluster.cy - cl.cy) < 1.2f * sp
                    }
                    out += InkRest(slot.part, slot.measure, slot.event, type, min(dots, 2))
                }
                Kind.TIE -> {
                    val sys = layout.systemAt(cl.cy)
                    if (sys < 0) continue
                    val row = layout.rowAt(sys, cl.cy)
                    if (layout.row(sys, row).tab) continue
                    val slot = slotAt(sys, row, cl.left + 0.4f * sp) ?: continue
                    out += InkTie(slot.part, slot.measure, slot.event)
                }
                else -> {}
            }
        }
        return out.sortedWith(compareBy({ it.part }, { it.measure }, { it.event }))
    }

    // ------------------------------------------------------------------------------------ geometry

    private class Shape(val stroke: InkStroke, val sp: Float) {
        val left = stroke.xs.min()
        val right = stroke.xs.max()
        val top = stroke.ys.min()
        val bottom = stroke.ys.max()
        val w get() = right - left
        val h get() = bottom - top
        val cx get() = (left + right) / 2f
        val cy get() = (top + bottom) / 2f
        val length: Float = run {
            var l = 0f
            for (i in 1 until stroke.size) l += hypot(stroke.xs[i] - stroke.xs[i - 1], stroke.ys[i] - stroke.ys[i - 1])
            l
        }
        private val gap = hypot(stroke.xs.first() - stroke.xs.last(), stroke.ys.first() - stroke.ys.last())
        val straightness get() = if (length < 1e-3f) 1f else gap / length
        val closed get() = gap < 0.45f * max(w, h).coerceAtLeast(0.2f * sp) && length > 1.6f * max(w, h)

        // Kinds of primitive, sizes in staff spaces.
        val wS get() = w / sp
        val hS get() = h / sp
        val isDot get() = max(wS, hS) <= 0.55f
        val isVerticalLine get() = hS >= 1.5f && wS <= 0.4f * hS && straightness >= 0.75f
        val isHorizontalBar get() = wS >= 0.9f && hS <= 0.5f && wS >= 2.5f * hS && straightness >= 0.7f
        val isHead get() = !isDot && max(wS, hS) <= 2.0f && min(wS, hS) >= 0.5f && !isVerticalLine && straightness < 0.7f
        val isFilledHead get() = isHead && (length / (w + h).coerceAtLeast(1e-3f) > 2.5f || !closed)
        val isArc get() = wS >= 2.2f && hS in 0.25f..1.6f && straightness in 0.0f..0.9f && !isHorizontalBar

        companion object {
            fun of(stroke: InkStroke, sp: Float) = Shape(stroke, sp)
        }
    }

    private class Cluster(val shapes: List<Shape>, val sp: Float) {
        val left = shapes.minOf { it.left }
        val right = shapes.maxOf { it.right }
        val top = shapes.minOf { it.top }
        val bottom = shapes.maxOf { it.bottom }
        val cx get() = (left + right) / 2f
        val cy get() = (top + bottom) / 2f
        val wS get() = (right - left) / sp
        val hS get() = (bottom - top) / sp

        /** The notehead, if this cluster is a note: the biggest head-like blob. */
        val head: Shape? = shapes.filter { it.isHead }.maxByOrNull { it.w * it.h }
            ?: shapes.singleOrNull()?.takeIf { it.isDot }
    }

    private enum class Kind {
        NOTE, DOT, SHARP, FLAT, NATURAL, REST_BAR, REST_QUARTER, REST_EIGHTH, TIE, IGNORE,
    }

    private class Classified(val cluster: Cluster, val kind: Kind, val noteType: NoteType)

    private fun cluster(shapes: List<Shape>): List<Cluster> {
        if (shapes.isEmpty()) return emptyList()
        val sp = shapes.first().sp
        val parent = IntArray(shapes.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        val pad = JOIN * sp
        for (i in shapes.indices) for (j in i + 1 until shapes.size) {
            val a = shapes[i]
            val b = shapes[j]
            // A dot or a tie is its own symbol even when it is close to a notehead.
            if (a.isDot || b.isDot || a.isArc || b.isArc) continue
            if (a.left - pad < b.right && b.left - pad < a.right && a.top - pad < b.bottom && b.top - pad < a.bottom) {
                parent[find(i)] = find(j)
            }
        }
        return shapes.indices.groupBy { find(it) }.values.map { ids -> Cluster(ids.map { shapes[it] }, sp) }
    }

    private fun classify(c: Cluster): Pair<Kind, NoteType> {
        val q = NoteType.QUARTER
        val s = c.shapes
        if (s.size == 1) {
            val one = s[0]
            if (one.isArc) return Kind.TIE to q
            // Hangs under the fourth line (whole rest) or sits on the third (half rest); [recognize] decides which.
            if (one.isHorizontalBar) return Kind.REST_BAR to q
        }
        return classifyBody(c)
    }

    /** Everything that is not a lone arc: notes, rests, accidentals and dots. */
    private fun classifyBody(c: Cluster): Pair<Kind, NoteType> {
        val q = NoteType.QUARTER
        val s = c.shapes
        val head = c.head
        val hasHeadBlob = s.any { it.isHead }
        val stems = s.filter { it.isVerticalLine }
        val others = s.filter { !it.isVerticalLine && !it.isHead && !it.isDot }

        if (s.size == 1 && s[0].isDot) return Kind.DOT to q

        // A flat is a short vertical with a belly on its lower right; a stem would carry its head at an end instead.
        if (s.size == 2 && stems.size == 1 && hasHeadBlob) {
            val v = stems[0]
            val belly = s.first { it.isHead }
            if (v.hS <= 3.0f && belly.cx >= v.cx - 0.15f * c.sp && belly.cy >= v.top + 0.5f * v.h) return Kind.FLAT to q
        }

        if (hasHeadBlob && head != null) {
            val filled = head.isFilledHead
            val hasStem = stems.isNotEmpty() && stems.any { it.h >= 1.5f * c.sp }
            val flags = if (hasStem) others.count { it.length >= 0.5f * c.sp } else 0
            val type = when {
                !filled && !hasStem -> NoteType.WHOLE
                !filled -> NoteType.HALF
                flags >= 2 -> NoteType.SIXTEENTH
                flags == 1 -> NoteType.EIGHTH
                else -> NoteType.QUARTER
            }
            return Kind.NOTE to type
        }
        if (s.size == 1 && s[0].isDot) return Kind.DOT to q

        // Accidentals: tall and narrow, left of a notehead.
        if (c.hS in 1.4f..4.2f && c.wS <= 1.9f) {
            val verticals = stems.size
            return when {
                verticals >= 2 && s.size >= 4 -> Kind.SHARP to q
                verticals >= 2 -> Kind.NATURAL to q
                verticals == 1 && s.size <= 2 -> Kind.FLAT to q
                else -> restOrIgnore(c)
            }
        }
        return restOrIgnore(c)
    }

    private fun restOrIgnore(c: Cluster): Pair<Kind, NoteType> {
        val q = NoteType.QUARTER
        // A zigzag taller than wide: quarter rest when tall, eighth rest when short.
        if (c.shapes.size <= 2 && c.hS >= 2.0f && c.wS <= 1.6f) return Kind.REST_QUARTER to q
        if (c.shapes.size <= 2 && c.hS in 1.0f..2.0f && c.wS <= 1.3f) return Kind.REST_EIGHTH to NoteType.EIGHTH
        return Kind.IGNORE to q
    }
}
