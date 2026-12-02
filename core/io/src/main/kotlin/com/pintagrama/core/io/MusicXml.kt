package com.pintagrama.core.io

import com.pintagrama.core.model.Anchor
import com.pintagrama.core.model.Clef
import com.pintagrama.core.model.Event
import com.pintagrama.core.model.Jump
import com.pintagrama.core.model.Measure
import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.NoteType
import com.pintagrama.core.model.Part
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.StaffDisplay
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.model.Voices
import com.pintagrama.core.model.Tuplet
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.NoteValues
import com.pintagrama.core.music.Spelling
import com.pintagrama.core.music.Tab
import com.pintagrama.core.music.TabKey
import com.pintagrama.core.music.Timeline
import com.pintagrama.core.music.Transposition
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** MusicXML 3.1 partwise export and import. Divisions equal internal ticks, so no rhythm is ever rounded. */
object MusicXml {
    private const val STEPS = "CDEFGAB"
    private val DYNAMIC_TAGS = setOf("ppp", "pp", "p", "mp", "mf", "f", "ff", "fff")

    // ------------------------------------------------------------------ export

    fun export(score: Score): String {
        val cap = score.time.measureTicks
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE score-partwise PUBLIC \"-//Recordare//DTD MusicXML 3.1 Partwise//EN\" ")
        sb.append("\"http://www.musicxml.org/dtds/partwise.dtd\">\n")
        sb.append("<score-partwise version=\"3.1\">\n")
        sb.append("  <work><work-title>").append(escape(score.title)).append("</work-title></work>\n")
        val withTab = score.parts.indices.filter { score.parts[it].tuning.isNotEmpty() && score.parts[it].voice == 0 }
        if (score.composer.isNotBlank() || withTab.isNotEmpty()) {
            sb.append("  <identification>")
            if (score.composer.isNotBlank()) {
                sb.append("<creator type=\"composer\">").append(escape(score.composer)).append("</creator>")
            }
            if (withTab.isNotEmpty()) {
                // Tuning, capo and display have no standard place for a notation staff, so they travel as custom fields.
                sb.append("<miscellaneous>")
                withTab.forEach { i ->
                    val p = score.parts[i]
                    sb.append("<miscellaneous-field name=\"pintagrama-tuning-P${i + 1}\">").append(p.tuning.joinToString(" ")).append("</miscellaneous-field>")
                    sb.append("<miscellaneous-field name=\"pintagrama-capo-P${i + 1}\">").append(p.capo).append("</miscellaneous-field>")
                    sb.append("<miscellaneous-field name=\"pintagrama-display-P${i + 1}\">").append(p.display.name).append("</miscellaneous-field>")
                }
                sb.append("</miscellaneous>")
            }
            sb.append("</identification>\n")
        }
        val tabs = score.parts.indices.associateWith { i ->
            val p = score.parts[i]
            if (p.tuning.isNotEmpty() && p.display != StaffDisplay.STAFF) Tab.assign(score, i) else emptyMap()
        }
        sb.append("  <part-list>\n")
        Voices.owners(score.parts).forEachIndexed { k, i ->
            val p = score.parts[i]
            val id = "P${i + 1}"
            sb.append("    <score-part id=\"$id\"><part-name>").append(escape(p.name)).append("</part-name>")
            sb.append("<score-instrument id=\"$id-I1\"><instrument-name>").append(escape(p.name)).append("</instrument-name></score-instrument>")
            val channel = (if (k >= 9) k + 2 else k + 1).coerceAtMost(16)
            val drums = p.program >= com.pintagrama.core.music.SoundFont.PERCUSSION
            sb.append("<midi-instrument id=\"$id-I1\"><midi-channel>${if (drums) 10 else channel}</midi-channel><midi-program>${if (drums) 1 else p.program + 1}</midi-program></midi-instrument>")
            sb.append("</score-part>\n")
        }
        sb.append("  </part-list>\n")

        Voices.owners(score.parts).forEach { pi ->
            val part = score.parts[pi]
            sb.append("  <part id=\"P${pi + 1}\">\n")
            val fifths = Editing.partFifths(score, part)
            val group = Voices.group(score.parts, pi)
            val tiedBy = HashMap<Int, Set<Int>>()
            val ottavaBy = HashMap<Int, Int>()
            for (mi in 0 until score.measureCount) {
                val mark = score.mark(mi)
                sb.append("    <measure number=\"").append(mi + 1).append("\">\n")

                val prevVolta = if (mi > 0) score.mark(mi - 1).volta else 0
                val startsEnding = mark.volta != 0 && mark.volta != prevVolta
                if (mark.repeatStart || startsEnding) {
                    sb.append("      <barline location=\"left\">")
                    if (mark.repeatStart) sb.append("<bar-style>heavy-light</bar-style>")
                    if (startsEnding) sb.append("<ending number=\"${mark.volta}\" type=\"start\"/>")
                    if (mark.repeatStart) sb.append("<repeat direction=\"forward\"/>")
                    sb.append("</barline>\n")
                }

                if (mi == 0) {
                    sb.append("      <attributes>\n")
                    sb.append("        <divisions>").append(TICKS_PER_QUARTER).append("</divisions>\n")
                    sb.append("        <key><fifths>").append(fifths).append("</fifths></key>\n")
                    sb.append("        <time><beats>").append(score.time.beats).append("</beats>")
                    sb.append("<beat-type>").append(score.time.beatType).append("</beat-type></time>\n")
                    val c = part.clef
                    sb.append("        <clef><sign>")
                    sb.append(if (c.sign == com.pintagrama.core.model.ClefSign.PERCUSSION) "percussion" else c.sign.name)
                    sb.append("</sign><line>").append(c.line).append("</line>")
                    if (c.octaveShift != 0) sb.append("<clef-octave-change>").append(c.octaveShift).append("</clef-octave-change>")
                    sb.append("</clef>\n")
                    if (part.transposition != 0) {
                        val shift = -part.transposition
                        val octaves = shift / 12
                        val chromatic = shift - 12 * octaves
                        sb.append("        <transpose><chromatic>$chromatic</chromatic>")
                        if (octaves != 0) sb.append("<octave-change>$octaves</octave-change>")
                        sb.append("</transpose>\n")
                    }
                    sb.append("      </attributes>\n")
                }

                if (pi == 0) writeMarkDirections(sb, mark, mi == 0, score.tempo)

                fun writeVoice(vi: Int, voiceNo: Int) {
                    val vp = score.parts[vi]
                    val voiceFifths = Editing.partFifths(score, vp)
                    val events = Timeline.events(vp.measures.getOrElse(mi) { Measure() }, cap)
                    val wholeRest = vp.measures.getOrNull(mi)?.events?.isEmpty() != false
                    var prevTied = tiedBy[vi] ?: emptySet()
                    var ottava = ottavaBy[vi] ?: 0
                    events.forEachIndexed { ei, e ->
                        if (e.ottava != ottava) {
                            if (ottava != 0) sb.append("      <direction><direction-type><octave-shift type=\"stop\" size=\"8\"/></direction-type></direction>\n")
                            if (e.ottava != 0) {
                                val type = if (e.ottava > 0) "down" else "up"
                                sb.append("      <direction><direction-type><octave-shift type=\"$type\" size=\"8\"/></direction-type></direction>\n")
                            }
                            ottava = e.ottava
                        }
                        e.dynamic?.takeIf { it in DYNAMIC_TAGS }?.let {
                            sb.append("      <direction placement=\"below\"><direction-type><dynamics><$it/></dynamics></direction-type></direction>\n")
                        }
                        e.grace.forEach { g ->
                            sb.append("      <note><grace slash=\"yes\"/>")
                            sb.append(pitchXml(Editing.writtenMidi(vp, g.midi, e.ottava), voiceFifths, g.alter))
                            sb.append("<voice>$voiceNo</voice><type>eighth</type></note>\n")
                        }
                        val prevEvent = events.getOrNull(ei - 1)
                        val nextEvent = events.getOrNull(ei + 1)
                        val inTuplet = e.tuplet != null
                        val tupletStart = inTuplet && !(prevEvent?.tuplet?.let { it.group == e.tuplet!!.group && it.actual == e.tuplet!!.actual } ?: false)
                        val tupletEnd = inTuplet && !(nextEvent?.tuplet?.let { it.group == e.tuplet!!.group && it.actual == e.tuplet!!.actual } ?: false)
                        fun tail(sb: StringBuilder, tiedStop: Boolean, tiedStart: Boolean, technical: String = "") {
                            sb.append("<voice>$voiceNo</voice>")
                            if (!(e.isRest && wholeRest)) sb.append("<type>").append(typeName(e.type)).append("</type>")
                            repeat(e.dots) { sb.append("<dot/>") }
                            e.tuplet?.let {
                                sb.append("<time-modification><actual-notes>${it.actual}</actual-notes><normal-notes>${it.normal}</normal-notes></time-modification>")
                            }
                            val notations = StringBuilder()
                            if (tiedStop) notations.append("<tied type=\"stop\"/>")
                            if (tiedStart) notations.append("<tied type=\"start\"/>")
                            if (tupletStart) notations.append("<tuplet type=\"start\" bracket=\"yes\"/>")
                            if (tupletEnd) notations.append("<tuplet type=\"stop\"/>")
                            notations.append(technical)
                            if (notations.isNotEmpty()) sb.append("<notations>").append(notations).append("</notations>")
                        }

                        if (e.isRest) {
                            sb.append("      <note><rest").append(if (wholeRest) " measure=\"yes\"" else "").append("/>")
                            sb.append("<duration>").append(e.ticks).append("</duration>")
                            tail(sb, false, false)
                            sb.append("</note>\n")
                            prevTied = emptySet()
                        } else {
                            e.notes.forEachIndexed { hi, h ->
                                val stop = h.midi in prevTied
                                sb.append("      <note>")
                                if (hi > 0) sb.append("<chord/>")
                                sb.append(pitchXml(Editing.writtenMidi(vp, h.midi, e.ottava), voiceFifths, h.alter))
                                sb.append("<duration>").append(e.ticks).append("</duration>")
                                if (stop) sb.append("<tie type=\"stop\"/>")
                                if (h.tieToNext) sb.append("<tie type=\"start\"/>")
                                // MusicXML counts strings from the top line (1) down; ours count from the bottom (0).
                                val technical = tabs[vi]?.get(TabKey(mi, ei, hi))?.let {
                                    "<technical><string>${vp.tuning.size - it.string}</string><fret>${it.fret}</fret></technical>"
                                }.orEmpty()
                                tail(sb, stop, h.tieToNext, technical)
                                sb.append("</note>\n")
                            }
                            prevTied = e.notes.filter { it.tieToNext }.map { it.midi }.toSet()
                        }
                    }
                    tiedBy[vi] = prevTied
                    ottavaBy[vi] = ottava
                }
                writeVoice(pi, 1)
                // The other voices of the staff: back to the start of the measure, then the notes of each one.
                for (vi in group.drop(1)) {
                    sb.append("      <backup><duration>").append(cap).append("</duration></backup>\n")
                    writeVoice(vi, score.parts[vi].voice + 1)
                }

                val nextVolta = if (mi + 1 < score.measureCount) score.mark(mi + 1).volta else 0
                val endsEnding = mark.volta != 0 && mark.volta != nextVolta
                if (mark.repeatEnd || endsEnding) {
                    sb.append("      <barline location=\"right\">")
                    if (mark.repeatEnd) sb.append("<bar-style>light-heavy</bar-style>")
                    if (endsEnding) sb.append("<ending number=\"${mark.volta}\" type=\"${if (mark.repeatEnd) "stop" else "discontinue"}\"/>")
                    if (mark.repeatEnd) sb.append("<repeat direction=\"backward\" times=\"${mark.repeatTimes}\"/>")
                    sb.append("</barline>\n")
                }
                sb.append("    </measure>\n")
            }
            sb.append("  </part>\n")
        }
        sb.append("</score-partwise>\n")
        return sb.toString()
    }

    private fun writeMarkDirections(sb: StringBuilder, mark: MeasureMark, first: Boolean, scoreTempo: Int) {
        // The score tempo opens the piece; a tempo mark on the same measure follows it as a change.
        for (tempo in listOfNotNull(if (first) scoreTempo else null, mark.tempo)) {
            sb.append("      <direction placement=\"above\"><direction-type><metronome><beat-unit>quarter</beat-unit>")
            sb.append("<per-minute>$tempo</per-minute></metronome></direction-type><sound tempo=\"$tempo\"/></direction>\n")
        }
        mark.text?.takeIf { it.isNotBlank() }?.let {
            sb.append("      <direction placement=\"above\"><direction-type><words>").append(escape(it)).append("</words></direction-type></direction>\n")
        }
        when (mark.anchor) {
            Anchor.SEGNO -> sb.append("      <direction placement=\"above\"><direction-type><segno/></direction-type><sound segno=\"segno\"/></direction>\n")
            Anchor.CODA -> sb.append("      <direction placement=\"above\"><direction-type><coda/></direction-type><sound coda=\"coda\"/></direction>\n")
            Anchor.TO_CODA -> sb.append("      <direction placement=\"above\"><direction-type><words>To Coda</words></direction-type><sound tocoda=\"coda\"/></direction>\n")
            Anchor.FINE -> sb.append("      <direction placement=\"above\"><direction-type><words>Fine</words></direction-type><sound fine=\"yes\"/></direction>\n")
            null -> {}
        }
        mark.jump?.let { j ->
            val (words, attr) = when (j) {
                Jump.DA_CAPO -> "D.C." to "dacapo=\"yes\""
                Jump.DA_CAPO_AL_FINE -> "D.C. al Fine" to "dacapo=\"yes\""
                Jump.DA_CAPO_AL_CODA -> "D.C. al Coda" to "dacapo=\"yes\""
                Jump.DAL_SEGNO -> "D.S." to "dalsegno=\"segno\""
                Jump.DAL_SEGNO_AL_FINE -> "D.S. al Fine" to "dalsegno=\"segno\""
                Jump.DAL_SEGNO_AL_CODA -> "D.S. al Coda" to "dalsegno=\"segno\""
            }
            sb.append("      <direction placement=\"above\"><direction-type><words>$words</words></direction-type><sound $attr/></direction>\n")
        }
    }

    private fun pitchXml(writtenMidi: Int, fifths: Int, alter: Int?): String {
        val sp = Spelling.spell(writtenMidi, fifths, alter)
        val sb = StringBuilder("<pitch><step>").append(STEPS[sp.step]).append("</step>")
        if (sp.alter != 0) sb.append("<alter>").append(sp.alter).append("</alter>")
        return sb.append("<octave>").append(sp.octave).append("</octave></pitch>").toString()
    }

    private fun typeName(t: NoteType) = when (t) {
        NoteType.WHOLE -> "whole"
        NoteType.HALF -> "half"
        NoteType.QUARTER -> "quarter"
        NoteType.EIGHTH -> "eighth"
        NoteType.SIXTEENTH -> "16th"
    }

    private fun typeOf(name: String): NoteType? = when (name.trim()) {
        "whole" -> NoteType.WHOLE
        "half" -> NoteType.HALF
        "quarter" -> NoteType.QUARTER
        "eighth" -> NoteType.EIGHTH
        "16th" -> NoteType.SIXTEENTH
        else -> null
    }

    private fun escape(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    // ------------------------------------------------------------------ import

    private class PartInfo(val id: String, var name: String = "", var program: Int = 0)

    /**
     * Reads a partwise MusicXML file. Each part becomes a staff (first staff and first voice only);
     * grace notes, chords, ties, tuplets, dynamics, 8va lines, repeats, endings and jump marks are kept.
     * Throws [IllegalArgumentException] for files that are not partwise MusicXML.
     */
    fun import(xml: String): Score {
        val doc = parse(xml)
        val root = doc.documentElement
        require(root.tagName == "score-partwise") { "Solo se admite MusicXML 'partwise'" }

        var title = root.firstChild("work")?.firstChild("work-title")?.text()?.trim().orEmpty()
        if (title.isEmpty()) title = root.firstChild("movement-title")?.text()?.trim().orEmpty()
        val composer = root.firstChild("identification")?.children("creator")
            ?.firstOrNull { it.getAttribute("type") == "composer" }?.text()?.trim().orEmpty()

        val misc = HashMap<String, String>()
        root.firstChild("identification")?.firstChild("miscellaneous")?.children("miscellaneous-field")
            ?.forEach { misc[it.getAttribute("name")] = it.text().trim() }

        val infos = LinkedHashMap<String, PartInfo>()
        root.firstChild("part-list")?.children("score-part")?.forEach { sp ->
            val info = PartInfo(sp.getAttribute("id"))
            info.name = sp.firstChild("part-name")?.text()?.trim().orEmpty()
            sp.firstChild("midi-instrument")?.firstChild("midi-program")?.text()?.trim()?.toIntOrNull()
                ?.let { info.program = (it - 1).coerceIn(0, 127) }
            infos[info.id] = info
        }
        val partElements = root.children("part")
        require(partElements.isNotEmpty()) { "El archivo no contiene partes" }

        var time = TimeSignature(4, 4)
        var concertFifths = 0
        var tempo = 100
        var marks: List<MeasureMark> = emptyList()
        val parts = mutableListOf<Part>()

        partElements.forEachIndexed { index, partEl ->
            val partId = partEl.getAttribute("id")
            val info = infos[partId] ?: PartInfo(partId)
            val tuning = misc["pintagrama-tuning-$partId"]?.split(' ')?.mapNotNull { it.toIntOrNull() }.orEmpty()
            val voices = voicesOf(partEl).take(Voices.MAX)
            val result = readPart(partEl, info, isFirst = index == 0, tuningSize = tuning.size, onlyVoice = voices.firstOrNull())
            if (index == 0) {
                time = result.time
                concertFifths = result.concertFifths
                result.tempo?.let { tempo = it }
                marks = result.marks
            }
            val staff = Part(
                name = info.name.ifEmpty { "Parte ${index + 1}" },
                program = if (result.clef == Clef.PERCUSSION) com.pintagrama.core.music.SoundFont.PERCUSSION else info.program,
                clef = result.clef,
                transposition = result.transposition,
                measures = result.measures,
                tuning = tuning,
                capo = misc["pintagrama-capo-$partId"]?.toIntOrNull() ?: 0,
                display = misc["pintagrama-display-$partId"]
                    ?.let { name -> StaffDisplay.entries.firstOrNull { it.name == name } }
                    ?: if (tuning.isEmpty()) StaffDisplay.STAFF else StaffDisplay.BOTH,
            )
            parts += staff
            // The notes of the other voices of the staff are read again, one pass per voice, into parts that share the staff.
            voices.drop(1).forEachIndexed { k, voiceId ->
                val extra = readPart(partEl, info, isFirst = false, tuningSize = tuning.size, onlyVoice = voiceId)
                parts += staff.copy(voice = k + 1, measures = extra.measures)
            }
        }

        val score = Score(
            title = title.ifEmpty { "Sin título" },
            composer = composer,
            fifths = concertFifths,
            time = time,
            tempo = tempo,
            parts = parts,
            marks = marks,
        )
        return Editing.repair(score)
    }

    private class PartResult(
        val measures: List<Measure>,
        val marks: List<MeasureMark>,
        val clef: Clef,
        val transposition: Int,
        val time: TimeSignature,
        val concertFifths: Int,
        val tempo: Int?,
    )

    /** The clef a MusicXML `<clef>` describes; unknown ones fall back to treble or bass by their sign. */
    internal fun clefOf(sign: String, line: Int?, octaveChange: Int): Clef = when (sign.uppercase()) {
        "G" -> when (octaveChange.coerceIn(-1, 1)) { -1 -> Clef.TREBLE_8VB; 1 -> Clef.TREBLE_8VA; else -> Clef.TREBLE }
        "F" -> when {
            line == 3 -> Clef.BARITONE
            octaveChange < 0 -> Clef.BASS_8VB
            else -> Clef.BASS
        }
        "C" -> when (line) { 1 -> Clef.SOPRANO; 2 -> Clef.MEZZO_SOPRANO; 4 -> Clef.TENOR; else -> Clef.ALTO }
        "PERCUSSION" -> Clef.PERCUSSION
        else -> Clef.TREBLE
    }

    /** The voice numbers used by the notes of the first staff of [partEl], in order of appearance. */
    private fun voicesOf(partEl: Element): List<String> {
        val found = LinkedHashSet<String>()
        partEl.children("measure").forEach { m ->
            m.children("note").forEach { n ->
                val staff = n.firstChild("staff")?.text()?.trim()
                if (staff == null || staff == "1") n.firstChild("voice")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { found += it }
            }
        }
        return found.toList()
    }

    private fun readPart(partEl: Element, info: PartInfo, isFirst: Boolean, tuningSize: Int, onlyVoice: String? = null): PartResult {
        var divisions = 1
        var partFifths = 0
        var clef = Clef.TREBLE
        var transposition = 0
        var time = TimeSignature(4, 4)
        var timeSeen = false
        var firstTempo: Int? = null
        var ottava = 0
        var voiceFilter: String? = onlyVoice
        var activeVolta = 0
        val measures = mutableListOf<Measure>()
        val marks = mutableListOf<MeasureMark>()

        partEl.children("measure").forEach { measureEl ->
            var mark = MeasureMark()
            var endingEndsHere = false
            val events = mutableListOf<Event>()
            var pendingDynamic: String? = null
            val pendingGrace = mutableListOf<NoteHead>()
            var tickInMeasure = 0
            var groupId = -1
            var groupRatio: Pair<Int, Int>? = null
            var groupLeft = 0

            fun toTicks(duration: Int): Int = (duration.toLong() * TICKS_PER_QUARTER / divisions).toInt()

            measureEl.childElements().forEach { el ->
                when (el.tagName) {
                    "attributes" -> {
                        el.firstChild("divisions")?.text()?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.let { divisions = it }
                        el.firstChild("key")?.firstChild("fifths")?.text()?.trim()?.toIntOrNull()?.let { partFifths = it.coerceIn(-7, 7) }
                        el.firstChild("time")?.let { t ->
                            val b = t.firstChild("beats")?.text()?.trim()?.toIntOrNull()
                            val bt = t.firstChild("beat-type")?.text()?.trim()?.toIntOrNull()
                            if (!timeSeen && b != null && bt != null && b > 0 && bt > 0) { time = TimeSignature(b, bt); timeSeen = true }
                        }
                        el.firstChild("clef")?.let { c ->
                            clef = clefOf(
                                c.firstChild("sign")?.text()?.trim().orEmpty(),
                                c.firstChild("line")?.text()?.trim()?.toIntOrNull(),
                                c.firstChild("clef-octave-change")?.text()?.trim()?.toIntOrNull() ?: 0,
                            )
                        }
                        el.firstChild("transpose")?.let { t ->
                            val chromatic = t.firstChild("chromatic")?.text()?.trim()?.toDoubleOrNull()?.toInt() ?: 0
                            val octaves = t.firstChild("octave-change")?.text()?.trim()?.toIntOrNull() ?: 0
                            transposition = -(chromatic + 12 * octaves)
                        }
                    }
                    "direction" -> {
                        el.children("direction-type").forEach { dt ->
                            dt.firstChild("dynamics")?.childElements()?.firstOrNull { it.tagName in DYNAMIC_TAGS }
                                ?.let { pendingDynamic = it.tagName }
                            dt.firstChild("words")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.let { w ->
                                if (isFirst && !isJumpWord(w)) mark = mark.copy(text = w)
                            }
                            dt.firstChild("octave-shift")?.let { os ->
                                ottava = when (os.getAttribute("type")) {
                                    "down" -> 1
                                    "up" -> -1
                                    else -> 0
                                }
                            }
                            if (isFirst && dt.firstChild("segno") != null) mark = mark.copy(anchor = Anchor.SEGNO)
                            if (isFirst && dt.firstChild("coda") != null) mark = mark.copy(anchor = Anchor.CODA)
                        }
                        el.firstChild("sound")?.let { s ->
                            val bpm = s.getAttribute("tempo").toDoubleOrNull()?.toInt()?.coerceIn(30, 300)
                            if (bpm != null) {
                                if (firstTempo == null) firstTempo = bpm else if (isFirst) mark = mark.copy(tempo = bpm)
                            }
                            if (isFirst) {
                                val words = el.children("direction-type").joinToString(" ") { it.firstChild("words")?.text().orEmpty() }
                                if (s.getAttribute("tocoda").isNotEmpty()) mark = mark.copy(anchor = Anchor.TO_CODA)
                                if (s.getAttribute("fine") == "yes") mark = mark.copy(anchor = Anchor.FINE)
                                if (s.getAttribute("dacapo") == "yes") {
                                    mark = mark.copy(jump = when {
                                        words.contains("Fine", true) -> Jump.DA_CAPO_AL_FINE
                                        words.contains("Coda", true) -> Jump.DA_CAPO_AL_CODA
                                        else -> Jump.DA_CAPO
                                    })
                                }
                                if (s.getAttribute("dalsegno").isNotEmpty()) {
                                    mark = mark.copy(jump = when {
                                        words.contains("Fine", true) -> Jump.DAL_SEGNO_AL_FINE
                                        words.contains("Coda", true) -> Jump.DAL_SEGNO_AL_CODA
                                        else -> Jump.DAL_SEGNO
                                    })
                                }
                            }
                        }
                    }
                    "barline" -> if (isFirst) {
                        el.firstChild("repeat")?.let { r ->
                            if (r.getAttribute("direction") == "forward") mark = mark.copy(repeatStart = true)
                            else mark = mark.copy(repeatEnd = true, repeatTimes = r.getAttribute("times").toIntOrNull()?.coerceIn(2, 4) ?: 2)
                        }
                        el.firstChild("ending")?.let { en ->
                            if (en.getAttribute("type") == "start") {
                                en.getAttribute("number").split(',', ' ').firstNotNullOfOrNull { it.trim().toIntOrNull() }
                                    ?.let { activeVolta = it.coerceIn(1, 4) }
                            } else {
                                endingEndsHere = true
                            }
                        }
                    }
                    "forward" -> {
                        val d = el.firstChild("duration")?.text()?.trim()?.toIntOrNull() ?: 0
                        val ticks = toTicks(d)
                        if (ticks > 0) {
                            events += NoteValues.rests(tickInMeasure, ticks, Int.MAX_VALUE)
                            tickInMeasure += ticks
                        }
                    }
                    "note" -> {
                        val staff = el.firstChild("staff")?.text()?.trim()
                        if (staff != null && staff != "1") return@forEach
                        val voice = el.firstChild("voice")?.text()?.trim()
                        if (voice != null) {
                            if (voiceFilter == null) voiceFilter = voice
                            if (voice != voiceFilter) return@forEach
                        }
                        val isGrace = el.firstChild("grace") != null
                        val head = readHead(el, transposition, ottava, tuningSize)
                        if (isGrace) {
                            head?.let { pendingGrace += it }
                            return@forEach
                        }
                        if (el.firstChild("chord") != null) {
                            val last = events.lastOrNull()
                            if (last != null && !last.isRest && head != null) {
                                events[events.lastIndex] = last.copy(notes = Timeline.sortedHeads(last.notes + head))
                            }
                            return@forEach
                        }
                        val duration = el.firstChild("duration")?.text()?.trim()?.toIntOrNull() ?: return@forEach
                        val ticks = toTicks(duration)
                        if (ticks <= 0) return@forEach
                        val isRest = el.firstChild("rest") != null
                        if (!isRest && head == null) return@forEach

                        val ratio = el.firstChild("time-modification")?.let { tm ->
                            val a = tm.firstChild("actual-notes")?.text()?.trim()?.toIntOrNull()
                            val n = tm.firstChild("normal-notes")?.text()?.trim()?.toIntOrNull()
                            if (a != null && n != null && a > n && n > 0) a to n else null
                        }
                        val xmlType = el.firstChild("type")?.text()?.let(::typeOf)
                        val dots = el.children("dot").size.coerceAtMost(2)

                        val shapes = mutableListOf<Triple<NoteType, Int, Tuplet?>>()
                        var usedType = xmlType
                        if (usedType != null) {
                            val base = usedType.ticks * ((1 shl (dots + 1)) - 1) / (1 shl dots)
                            val effective = if (ratio != null) base * ratio.second / ratio.first else base
                            if (effective != ticks) usedType = null
                        }
                        if (usedType != null) {
                            var tuplet: Tuplet? = null
                            if (ratio != null) {
                                if (groupRatio != ratio || groupLeft <= 0) {
                                    groupRatio = ratio
                                    groupId = tickInMeasure
                                    val base = usedType.ticks * ((1 shl (dots + 1)) - 1) / (1 shl dots)
                                    groupLeft = base * ratio.second
                                }
                                tuplet = Tuplet(ratio.first, ratio.second, groupId)
                                groupLeft -= ticks
                            } else {
                                groupLeft = 0
                            }
                            shapes += Triple(usedType, dots, tuplet)
                        } else {
                            groupLeft = 0
                            val exact = NoteValues.exact(ticks)
                            val values = if (exact != null) listOf(exact) else NoteValues.decompose(ticks)
                            values.forEach { shapes += Triple(it.type, it.dots, null) }
                        }

                        shapes.forEachIndexed { si, (type, d, tuplet) ->
                            val last = si == shapes.lastIndex
                            events += Event(
                                type = type, dots = d, tuplet = tuplet,
                                notes = if (isRest) emptyList() else listOf(head!!.let { if (last) it else it.copy(tieToNext = true) }),
                                grace = if (si == 0) pendingGrace.toList() else emptyList(),
                                dynamic = if (si == 0) pendingDynamic else null,
                                ottava = if (isRest) 0 else ottava,
                            )
                        }
                        pendingGrace.clear()
                        pendingDynamic = null
                        tickInMeasure += ticks
                    }
                }
            }
            measures += Measure(events)
            marks += if (isFirst) mark.copy(volta = activeVolta) else mark
            if (endingEndsHere) activeVolta = 0
        }

        val concert = Transposition.transposeFifths(partFifths, -transposition)
        return PartResult(measures, marks, clef, transposition, time, concert, firstTempo)
    }

    private fun isJumpWord(w: String): Boolean {
        val s = w.trim().lowercase()
        return s.startsWith("d.c") || s.startsWith("d.s") || s == "fine" || s == "to coda" || s == "coda" || s.startsWith("da capo") || s.startsWith("dal segno")
    }

    /** One note of a `<note>` element as a sounding-pitch head, or null for rests and unreadable pitches. */
    private fun readHead(el: Element, transposition: Int, ottava: Int, tuningSize: Int): NoteHead? {
        val pitch = el.firstChild("pitch") ?: return null
        val step = STEPS.indexOf(pitch.firstChild("step")?.text()?.trim()?.firstOrNull() ?: return null)
        if (step < 0) return null
        val alter = pitch.firstChild("alter")?.text()?.trim()?.toDoubleOrNull()?.toInt()?.coerceIn(-1, 1) ?: 0
        val octave = pitch.firstChild("octave")?.text()?.trim()?.toIntOrNull() ?: return null
        val written = 12 * (octave + 1) + Spelling.stepSemitones(step) + alter
        val sounding = written - transposition + 12 * ottava
        val tieStart = el.children("tie").any { it.getAttribute("type") == "start" }
        // The string is only meaningful when we know the tuning it refers to (MusicXML counts from the top line).
        val xmlString = el.firstChild("notations")?.firstChild("technical")?.firstChild("string")?.text()?.trim()?.toIntOrNull()
        val string = if (tuningSize > 0 && xmlString != null && xmlString in 1..tuningSize) tuningSize - xmlString else null
        return NoteHead(sounding, alter, tieStart, string)
    }

    private fun parse(xml: String): Document {
        val factory = DocumentBuilderFactory.newInstance()
        // Never resolve external entities or fetch the DTD referenced by the file.
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.isExpandEntityReferences = false }
        factory.isNamespaceAware = false
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) }
        return try {
            builder.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        } catch (e: Exception) {
            throw IllegalArgumentException("El archivo no es un MusicXML válido", e)
        }
    }

    private fun Element.childElements(): List<Element> {
        val out = mutableListOf<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.let { out += it }
        return out
    }

    private fun Element.children(tag: String) = childElements().filter { it.tagName == tag }
    private fun Element.firstChild(tag: String) = childElements().firstOrNull { it.tagName == tag }
    private fun Element.text(): String = textContent ?: ""
}
