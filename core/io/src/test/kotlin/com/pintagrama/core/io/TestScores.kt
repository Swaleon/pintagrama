package com.pintagrama.core.io

import com.pintagrama.core.model.Anchor
import com.pintagrama.core.model.Jump
import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Score
import com.pintagrama.core.music.Cursor
import com.pintagrama.core.music.Duration
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.Instruments
import com.pintagrama.core.music.Timeline

internal object TestScores {
    /** Uses most features: two staves (one transposing), chord, triplet, tie, grace, dynamic, 8va, repeats. */
    fun rich(): Score {
        var s = Editing.newScore(
            title = "Prueba & <test>",
            instruments = listOf(Instruments.byId("piano")!!, Instruments.byId("clarinet-bb")!!),
            measures = 4,
            fifths = -2,
            tempo = 90,
        ).copy(composer = "Ñandú", tuningHz = 442.0)

        fun write(part: Int, measure: Int, event: Int, midis: List<Int>, d: Duration, ottava: Int = 0, dynamic: String? = null): Cursor {
            val e = Editing.write(s, Cursor(part, measure, event), midis.map { NoteHead(it) }, d, ottava, dynamic)!!
            s = e.score
            return e.cursor
        }

        var c = write(0, 0, 0, listOf(60, 64, 67), Duration(NoteType.QUARTER), dynamic = "mf")
        val trip = Duration(NoteType.EIGHTH, tuplet = 3)
        c = write(0, 0, c.event, listOf(62), trip)
        c = write(0, 0, c.event, listOf(64), trip)
        c = write(0, 0, c.event, listOf(65), trip)
        write(0, 0, c.event, listOf(72), Duration(NoteType.HALF), ottava = 1)
        s = Editing.addGrace(s, Cursor(0, 0, 0), 62, null)!!.score
        write(0, 1, 0, listOf(69), Duration(NoteType.WHOLE, dots = 1))          // ties across two measures
        write(1, 0, 0, listOf(58), Duration(NoteType.QUARTER))                  // sounding Bb3 = written C4
        s = Editing.setMark(s, 0, MeasureMark(repeatStart = true, text = "Allegro", tempo = 120))
        s = Editing.setMark(s, 1, MeasureMark(anchor = Anchor.SEGNO))
        s = Editing.setMark(s, 2, MeasureMark(volta = 1, repeatEnd = true, repeatTimes = 3))
        s = Editing.setMark(s, 3, MeasureMark(volta = 2, jump = Jump.DAL_SEGNO_AL_FINE))
        return s
    }

    /** Musical content of every event, ignoring storage details such as tuplet group ids or explicit accidentals. */
    fun signature(score: Score): List<String> = buildList {
        add("tuning=${score.tuningHz} fifths=${score.fifths} time=${score.time} title=${score.title} composer=${score.composer}")
        score.parts.forEachIndexed { pi, p ->
            add("part $pi ${p.name} program=${p.program} clef=${p.clef} transposition=${p.transposition}")
            p.measures.forEachIndexed { mi, m ->
                Timeline.events(m, score.time.measureTicks).forEach { e ->
                    add(
                        "p$pi m$mi ${e.ticks} ${e.type}/${e.dots} tuplet=${e.tuplet?.actual}:${e.tuplet?.normal} " +
                            "notes=${e.notes.map { "${it.midi}${if (it.tieToNext) "~" else ""}" }} " +
                            "grace=${e.grace.map { it.midi }} dyn=${e.dynamic} ottava=${e.ottava}",
                    )
                }
            }
        }
        score.marks.forEachIndexed { i, m -> add("mark $i $m") }
    }
}
