package com.pintagrama.core.music

import com.pintagrama.core.model.Score
import com.pintagrama.core.model.Voices

/**
 * A different way of looking at the same score: in concert pitch (no instrument transposition) and/or
 * showing a single staff, like the part a musician would read. The music itself is never copied or changed;
 * edits made through a view are mapped back onto the real score. A staff is shown with all its voices.
 */
data class ScoreView(
    /** Show sounding pitch on every staff instead of each instrument's written pitch. */
    val concert: Boolean = false,
    /** Index of the only staff to show (any of its parts), or null for all of them. */
    val solo: Int? = null,
) {
    val isIdentity: Boolean get() = !concert && solo == null

    /** Real indices of the parts shown when a single staff is chosen, or null when everything is shown. */
    private fun shown(score: Score): List<Int>? =
        solo?.takeIf { it in score.parts.indices }?.let { Voices.group(score.parts, Voices.owner(score.parts, it)) }

    /** The score as it is displayed. */
    fun display(score: Score): Score {
        var parts = score.parts
        if (concert) parts = parts.map { it.copy(transposition = 0) }
        val only = shown(score)
        if (only != null) parts = only.map { parts[it] }
        return if (parts === score.parts) score else score.copy(parts = parts)
    }

    /** Index in the real score of part [viewPart] of the displayed score. */
    fun realPart(score: Score, viewPart: Int): Int = shown(score)?.getOrNull(viewPart) ?: viewPart

    /** Index in the displayed score of real part [part], or null if it is hidden. */
    fun viewPart(score: Score, part: Int): Int? {
        val only = shown(score) ?: return part
        return only.indexOf(part).takeIf { it >= 0 }
    }

    fun toViewCursor(score: Score, c: Cursor?): Cursor? =
        c?.let { cur -> viewPart(score, cur.part)?.let { cur.copy(part = it) } }

    fun toRealCursor(score: Score, c: Cursor): Cursor = c.copy(part = realPart(score, c.part))

    /**
     * The real score after a note-level edit made on the displayed score. Such edits only change measures,
     * so the edited staves are copied back while every other property (transposition, name, hidden staves)
     * is kept from the real score. Structure edits (measures, parts) must be applied to the real score.
     */
    fun restore(real: Score, editedDisplay: Score): Score {
        val only = shown(real)
        val parts = real.parts.mapIndexed { i, p ->
            when {
                only == null -> p.copy(measures = editedDisplay.parts[i].measures)
                i in only -> p.copy(measures = editedDisplay.parts[only.indexOf(i)].measures)
                else -> p
            }
        }
        return real.copy(parts = parts)
    }
}
