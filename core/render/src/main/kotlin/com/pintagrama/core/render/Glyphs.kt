package com.pintagrama.core.render

import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.ClefSign
import com.pintagrama.core.model.NoteType

/** Clefs, accidentals, rests and noteheads as [GlyphCmd]s of the Bravura music font (SIL OFL). All sizes scale with [sp], the staff space. */
internal object Glyphs {

    /** SMuFL code points used by the layout (Bravura). */
    const val NOTEHEAD_WHOLE = "\uE0A2"
    const val NOTEHEAD_HALF = "\uE0A3"
    const val NOTEHEAD_BLACK = "\uE0A4"

    /** Flag of an eighth (or sixteenth) note, anchored where the stem ends. */
    fun flag(sixteenth: Boolean, up: Boolean): String = when {
        sixteenth && up -> "\uE242"
        sixteenth -> "\uE243"
        up -> "\uE240"
        else -> "\uE241"
    }

    /** A dynamic marking such as "mf" or "sfz" as music-font letters (p m r s z f), or null when it has other characters. */
    fun dynamic(text: String): String? {
        if (text.isEmpty() || text.any { it !in "pmfrsz" }) return null
        return text.map { "pmfrsz".indexOf(it).let { i -> (0xE520 + i).toChar() } }.joinToString("")
    }

    /** Time signature digits E080..E089, one glyph per digit. */
    fun timeDigits(n: Int): String = n.toString().map { (0xE080 + (it - '0')).toChar() }.joinToString("")

    /** Accidental anchored on the pitch (x, y): 1 sharp, -1 flat, 0 natural. */
    fun accidental(kind: Int, x: Float, y: Float, sp: Float): List<Cmd> {
        val g = when (kind) { 1 -> "\uE262"; -1 -> "\uE260"; else -> "\uE261" }
        return listOf(GlyphCmd(x, y, 4f * sp, g))
    }

    /** Clef drawn at horizontal [x] (centre of the glyph); [yBottom] is the bottom staff line. */
    fun clef(clef: Clef, x: Float, yBottom: Float, sp: Float): List<Cmd> {
        val size = 4f * sp
        return when (clef.sign) {
            ClefSign.PERCUSSION -> listOf(GlyphCmd(x, yBottom - 2f * sp, size, "\uE069"))
            ClefSign.C -> listOf(GlyphCmd(x + .6f * sp, yBottom - (clef.line - 1) * sp, size, "\uE05C"))
            ClefSign.G -> {
                val g = when { clef.octaveShift < 0 -> "\uE052"; clef.octaveShift > 0 -> "\uE053"; else -> "\uE050" }
                listOf(GlyphCmd(x + .2f * sp, yBottom - (clef.line - 1) * sp, size, g))
            }
            else -> {
                val g = when { clef.octaveShift < 0 -> "\uE064"; clef.octaveShift > 0 -> "\uE065"; else -> "\uE062" }
                listOf(GlyphCmd(x + .3f * sp, yBottom - (clef.line - 1) * sp, size, g))
            }
        }
    }

    /** Rest of the given type centered at [cx]; [staffTop] is the top staff line. */
    fun rest(type: NoteType, dots: Int, cx: Float, staffTop: Float, sp: Float): List<Cmd> {
        val yM = staffTop + 2 * sp
        val out = mutableListOf<Cmd>()
        val (code, y) = when (type) {
            NoteType.WHOLE -> "\uE4E3" to staffTop + sp          // hangs from the second line
            NoteType.HALF -> "\uE4E4" to yM                      // sits on the middle line
            NoteType.QUARTER -> "\uE4E5" to yM
            NoteType.EIGHTH -> "\uE4E6" to yM
            NoteType.SIXTEENTH -> "\uE4E7" to yM
        }
        out += GlyphCmd(cx, y, 4f * sp, code)
        for (d in 0 until dots) {
            out += EllipseCmd(cx + (1.0f + .5f * d) * sp, yM - .5f * sp, .17f * sp, .17f * sp, 0f, Fill.INK)
        }
        return out
    }
}
