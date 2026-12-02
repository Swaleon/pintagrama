package com.pintagrama.core.music

import com.pintagrama.core.model.Event
import com.pintagrama.core.model.Measure
import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Part
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.Voices
import com.pintagrama.core.model.StaffDisplay
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.model.Tuplet

/** Result of an edit: the new score and where the selection should go next. */
data class Edit(val score: Score, val cursor: Cursor)

/**
 * All score edits. Every function is pure (returns a new [Score]) and returns null when the edit
 * is not possible, so the UI can show a message and keep the previous score.
 */
object Editing {
    const val MIN_MIDI = 21
    const val MAX_MIDI = 108

    // ---------------------------------------------------------------- creation

    /** A new score whose staves are already laid out as empty measures. */
    fun newScore(
        title: String = "Sin título",
        instruments: List<Instrument> = listOf(Instruments.ALL.first()),
        measures: Int = 8,
        time: TimeSignature = TimeSignature(4, 4),
        fifths: Int = 0,
        tempo: Int = 100,
    ): Score = Score(
        title = title,
        fifths = fifths,
        time = time,
        tempo = tempo,
        parts = instruments.map { it.toPart(measures) },
        marks = List(measures) { MeasureMark() },
    )

    /**
     * Makes any score consistent: every staff has one measure per mark, every measure holds exactly the
     * length of the time signature (extra music is cut, missing time becomes rest) and values are in range.
     * Used on imported files so a damaged or foreign file can never break the editor.
     */
    fun repair(score: Score): Score {
        val time = if (score.time.beats in 1..32 && score.time.beatType in intArrayOf(1, 2, 4, 8, 16)) score.time else TimeSignature(4, 4)
        val cap = time.measureTicks
        val count = maxOf(1, score.marks.size, score.parts.maxOfOrNull { it.measures.size } ?: 0)
        val parts = score.parts.ifEmpty { listOf(Part()) }.map { part ->
            val measures = List(count) { mi ->
                val raw = part.measures.getOrNull(mi)?.events.orEmpty().map { e ->
                    e.copy(
                        dots = e.dots.coerceIn(0, 2),
                        notes = Timeline.sortedHeads(e.notes.filter { it.midi in MIN_MIDI..MAX_MIDI }.map { it.copy(alter = it.alter?.coerceIn(-1, 1)) }),
                        grace = e.grace.filter { it.midi in MIN_MIDI..MAX_MIDI }.take(4),
                        ottava = e.ottava.coerceIn(-1, 1),
                        tuplet = e.tuplet?.takeIf { it.actual in 2..9 && it.normal in 1..8 && it.actual > it.normal },
                    )
                }
                val fitted = mutableListOf<Event>()
                var used = 0
                for (e in raw) {
                    if (used + e.ticks <= cap) {
                        fitted += e
                        used += e.ticks
                    } else {
                        fitted += Timeline.cutHead(e, cap - used, used, cap)
                        used = cap
                        break
                    }
                }
                if (used < cap) fitted += NoteValues.rests(used, cap - used, cap)
                Timeline.normalize(fitted, cap)
            }
            val tuning = part.tuning.take(12).map { it.coerceIn(0, 127) }
            val checked = part.copy(
                program = part.program.coerceIn(0, SoundFont.PERCUSSION + 7),
                transposition = part.transposition.coerceIn(-36, 36),
                volume = part.volume.coerceIn(0, 127),
                measures = measures,
                tuning = tuning,
                capo = if (tuning.isEmpty()) 0 else part.capo.coerceIn(0, 12),
                display = if (tuning.isEmpty()) StaffDisplay.STAFF else part.display,
            )
            if (tuning.isEmpty()) checked.copy(
                measures = checked.measures.map { m ->
                    Measure(m.events.map { e -> e.copy(notes = e.notes.map { it.copy(string = null) }) })
                },
            ) else revalidateStrings(checked)
        }
        // The first part is always a staff; every voice follows the staff it belongs to and numbers its voices in order.
        val staffed = parts.toMutableList()
        var owner = 0
        var number = 0
        staffed.forEachIndexed { i, p ->
            if (i == 0 || p.voice == 0 || number >= Voices.MAX - 1) {
                staffed[i] = p.copy(voice = 0)
                owner = i
                number = 0
            } else {
                number++
                staffed[i] = Voices.inherit(staffed[owner], p.copy(voice = number))
            }
        }
        val marks = List(count) { score.marks.getOrElse(it) { MeasureMark() } }.map { m ->
            m.copy(repeatTimes = m.repeatTimes.coerceIn(2, 4), volta = m.volta.coerceIn(0, 4), tempo = m.tempo?.coerceIn(30, 300))
        }
        return score.copy(
            time = time,
            fifths = score.fifths.coerceIn(-7, 7),
            tempo = score.tempo.coerceIn(30, 300),
            tuningHz = score.tuningHz.coerceIn(400.0, 480.0),
            barsPerSystem = score.barsPerSystem.coerceIn(0, 12),
            parts = staffed,
            marks = marks,
        )
    }

    // ----------------------------------------------------------------- helpers

    private fun capacity(score: Score) = score.time.measureTicks

    private fun eventsOf(score: Score, part: Int, measure: Int): List<Event>? =
        score.parts.getOrNull(part)?.measures?.getOrNull(measure)?.let { Timeline.events(it, capacity(score)) }

    private fun withMeasure(score: Score, part: Int, measure: Int, events: List<Event>): Score {
        val p = score.parts[part]
        val updated = p.measures.toMutableList().also { it[measure] = Timeline.normalize(events, capacity(score)) }
        return score.copy(parts = score.parts.toMutableList().also { it[part] = p.copy(measures = updated) })
    }

    /** Changes one part; when it owns a staff its voices follow (same instrument, clef, tuning and capo). */
    private fun withPart(score: Score, part: Int, f: (Part) -> Part): Score {
        val list = score.parts.toMutableList()
        list[part] = f(list[part])
        if (list[part].voice == 0) {
            var i = part + 1
            while (i < list.size && list[i].voice > 0) {
                list[i] = Voices.inherit(list[part], list[i])
                i++
            }
        }
        return score.copy(parts = list)
    }

    /** Adds a voice to the staff of [owner] (a new empty part drawn on the same staff); null when the staff is full. */
    fun addVoice(score: Score, owner: Int): Score? {
        val staff = Voices.owner(score.parts, owner)
        val group = Voices.group(score.parts, staff)
        if (group.size >= Voices.MAX) return null
        val first = score.parts[staff]
        val voice = Voices.inherit(first, first.copy(voice = group.size, measures = List(score.measureCount) { Measure() }))
        return score.copy(parts = score.parts.toMutableList().also { it.add(group.last() + 1, voice) })
    }

    /** Removes the voice at [index]; the part that owns a staff cannot be removed this way. */
    fun removeVoice(score: Score, index: Int): Score? {
        val part = score.parts.getOrNull(index) ?: return null
        if (part.voice == 0) return null
        val staff = Voices.owner(score.parts, index)
        val parts = score.parts.toMutableList().also { it.removeAt(index) }
        // The voices after it move up one number so that they stay 1, 2, 3 in order.
        var number = 1
        for (i in staff + 1 until parts.size) {
            if (parts[i].voice == 0) break
            parts[i] = parts[i].copy(voice = number++)
        }
        return score.copy(parts = parts)
    }

    /** Key signature written for [part]. */
    fun partFifths(score: Score, part: Part): Int = Transposition.transposeFifths(score.fifths, part.transposition)

    /** Pitch as it appears on the staff: transposed for the instrument and shifted by any 8va/8vb. */
    fun writtenMidi(part: Part, soundingMidi: Int, ottava: Int): Int = soundingMidi + part.transposition - 12 * ottava

    /** Inverse of [writtenMidi]. */
    fun soundingMidi(part: Part, writtenMidi: Int, ottava: Int): Int = writtenMidi - part.transposition + 12 * ottava

    /** Cursor pointing at the event that starts at or contains [tick], clamped to the measure. */
    private fun cursorAtTick(score: Score, part: Int, measure: Int, tick: Int): Cursor {
        val cap = capacity(score)
        if (tick >= cap) {
            return if (measure + 1 < score.measureCount) Cursor(part, measure + 1, 0) else {
                val last = (eventsOf(score, part, measure)?.size ?: 1) - 1
                Cursor(part, measure, last.coerceAtLeast(0))
            }
        }
        val evs = eventsOf(score, part, measure) ?: return Cursor(part, measure, 0)
        val starts = Timeline.starts(evs)
        val idx = starts.indexOfLast { it <= tick }.coerceAtLeast(0)
        return Cursor(part, measure, idx)
    }

    // ----------------------------------------------------------------- writing

    /**
     * Writes a note or chord ([heads]) of duration [dur] starting where [at] points. Whatever was there is
     * overwritten; a note longer than the room left in the measure continues, tied, into the next measure.
     */
    fun write(
        score: Score,
        at: Cursor,
        heads: List<NoteHead>,
        dur: Duration,
        ottava: Int = 0,
        dynamic: String? = null,
        grace: List<NoteHead> = emptyList(),
    ): Edit? {
        val cap = capacity(score)
        val evs = eventsOf(score, at.part, at.measure) ?: return null
        val old = evs.getOrNull(at.event) ?: return null
        val starts = Timeline.starts(evs)
        val ratioWanted = dur.ratio
        val sameSlot = old.tuplet?.let { t ->
            ratioWanted != null && t.actual == ratioWanted.first && t.normal == ratioWanted.second && old.baseTicks == dur.baseTicks
        } == true
        // Writing over a different rhythm than the tuplet it lands in replaces the whole tuplet, from its start.
        val pos = old.tuplet
            ?.takeUnless { sameSlot }
            ?.let { t -> evs.indices.filter { evs[it].tuplet?.group == t.group && evs[it].tuplet?.actual == t.actual }.minOf { starts[it] } }
            ?: starts[at.event]
        val sorted = Timeline.sortedHeads(heads)
        if (sorted.any { it.midi !in MIN_MIDI..MAX_MIDI }) return null

        val ratio = dur.ratio
        if (ratio != null) {
            val (actual, normal) = ratio
            val old0 = old.tuplet
            // Filling one slot of an existing identical tuplet keeps the group intact.
            if (old0 != null && old0.actual == actual && old0.normal == normal && old.baseTicks == dur.baseTicks) {
                val filled = old.copy(notes = sorted, ottava = ottava, dynamic = dynamic ?: old.dynamic, grace = grace)
                val next = evs.toMutableList().also { it[at.event] = filled }
                val s = withMeasure(score, at.part, at.measure, next)
                return Edit(s, cursorAtTick(s, at.part, at.measure, pos + old.ticks))
            }
            val total = dur.baseTicks * normal
            if (pos + total > cap) return null
            val tup = Tuplet(actual, normal, pos)
            val insert = List(actual) { i ->
                Event(
                    type = dur.type, dots = dur.dots, tuplet = tup,
                    notes = if (i == 0) sorted else emptyList(),
                    grace = if (i == 0) grace else emptyList(),
                    dynamic = if (i == 0) dynamic else null,
                    ottava = if (i == 0) ottava else 0,
                )
            }
            val next = Timeline.replaceRange(evs, pos, pos + total, insert, cap)
            val s = withMeasure(score, at.part, at.measure, next)
            return Edit(s, cursorAtTick(s, at.part, at.measure, pos + total / actual))
        }

        // Plain duration: split across barlines with ties where needed.
        var remaining = dur.baseTicks
        var m = at.measure
        var p = pos
        var s = score
        var endTick = pos
        var endMeasure = m
        var first = true
        while (remaining > 0 && m < s.measureCount) {
            val take = minOf(remaining, cap - p)
            val pieces: List<NoteValues.Value> =
                if (take == remaining && take == dur.baseTicks) listOf(NoteValues.Value(take, dur.type, dur.dots))
                else NoteValues.decompose(take)
            if (pieces.isEmpty()) break
            var cursorPos = p
            for ((i, v) in pieces.withIndex()) {
                val lastOfAll = take == remaining && i == pieces.lastIndex
                val event = Event(
                    type = v.type, dots = v.dots,
                    notes = sorted.map { if (lastOfAll) it else it.copy(tieToNext = true) },
                    grace = if (first && i == 0) grace else emptyList(),
                    dynamic = if (first && i == 0) dynamic else null,
                    ottava = ottava,
                )
                val current = eventsOf(s, at.part, m)!!
                val replaced = Timeline.replaceRange(current, cursorPos, cursorPos + v.ticks, listOf(event), cap)
                s = withMeasure(s, at.part, m, replaced)
                cursorPos += v.ticks
            }
            remaining -= take
            endTick = cursorPos
            endMeasure = m
            first = false
            m++
            p = 0
        }
        return Edit(s, cursorAtTick(s, at.part, endMeasure, endTick))
    }

    // ------------------------------------------------------------- tablature

    /**
     * Writes the note at [fret] of [string] (0 = bottom line). The pitch is worked out from the tuning and
     * capo, so tablature entry and notation entry end up in the same score. With [chord] the note joins the
     * chord already there (replacing a note on the same string).
     */
    fun writeTab(
        score: Score,
        at: Cursor,
        string: Int,
        fret: Int,
        dur: Duration,
        chord: Boolean = false,
        ottava: Int = 0,
    ): Edit? {
        val part = score.parts.getOrNull(at.part) ?: return null
        if (string !in part.tuning.indices || fret !in 0..Tab.MAX_FRET) return null
        val midi = Tab.midiAt(part, string, fret)
        val head = NoteHead(midi, null, false, string)
        val ev = eventsOf(score, at.part, at.measure)?.getOrNull(at.event) ?: return null
        if (chord && !ev.isRest) {
            val heads = ev.notes.filterNot { it.string == string || it.midi == midi } + head
            return mapEvent(score, at) { it.copy(notes = Timeline.sortedHeads(heads)) }
        }
        return write(score, at, listOf(head), dur, ottava)
    }

    /** Forgets explicit strings that the (new) tuning or capo can no longer play. */
    private fun revalidateStrings(part: Part): Part = part.copy(
        measures = part.measures.map { m ->
            Measure(m.events.map { e ->
                e.copy(notes = e.notes.map { h -> h.copy(string = h.string?.takeIf { Tab.fretOn(part, it, h.midi) != null }) })
            })
        },
    )

    /** Sets the open strings of a staff (bottom line first); an empty list removes the tablature. */
    fun setTuning(score: Score, partIndex: Int, strings: List<Int>): Score {
        val clean = strings.take(12).map { it.coerceIn(0, 127) }
        return withPart(score, partIndex) { p ->
            val display = when {
                clean.isEmpty() -> StaffDisplay.STAFF
                p.display == StaffDisplay.STAFF -> StaffDisplay.BOTH
                else -> p.display
            }
            revalidateStrings(p.copy(tuning = clean, display = display, capo = if (clean.isEmpty()) 0 else p.capo))
        }
    }

    fun setCapo(score: Score, partIndex: Int, capo: Int): Score =
        withPart(score, partIndex) { revalidateStrings(it.copy(capo = capo.coerceIn(0, 12))) }

    /** Writes the staff in another clef; the notes keep their sound, only their place on the staff changes. */
    fun setClef(score: Score, partIndex: Int, clef: com.pintagrama.core.model.Clef): Score =
        withPart(score, partIndex) { it.copy(clef = clef) }

    fun setStaffDisplay(score: Score, partIndex: Int, display: StaffDisplay): Score =
        withPart(score, partIndex) { if (it.tuning.isEmpty()) it.copy(display = StaffDisplay.STAFF) else it.copy(display = display) }

    /** Turns the automatically chosen strings into the player's own, so they stay put when the music changes. */
    fun bakeFingering(score: Score, partIndex: Int): Score {
        val assignment = Tab.assign(score, partIndex)
        if (assignment.isEmpty()) return score
        val cap = capacity(score)
        return withPart(score, partIndex) { p ->
            p.copy(
                measures = p.measures.mapIndexed { mi, m ->
                    if (m.events.isEmpty()) m
                    else Measure(Timeline.events(m, cap).mapIndexed { ei, e ->
                        e.copy(notes = e.notes.mapIndexed { hi, h ->
                            h.copy(string = assignment[TabKey(mi, ei, hi)]?.string ?: h.string)
                        })
                    })
                },
            )
        }
    }

    /** Adds [midi] to the chord at [at], or removes it if it is already there. A rest becomes a note of length [dur]. */
    fun toggleChordNote(score: Score, at: Cursor, midi: Int, alter: Int?, dur: Duration, ottava: Int = 0): Edit? {
        val evs = eventsOf(score, at.part, at.measure) ?: return null
        val ev = evs.getOrNull(at.event) ?: return null
        if (ev.isRest) return write(score, at, listOf(NoteHead(midi, alter)), dur, ottava)
        val existing = ev.notes.indexOfFirst { it.midi == midi }
        val heads = if (existing >= 0) ev.notes.filterIndexed { i, _ -> i != existing } else ev.notes + NoteHead(midi, alter)
        val next = evs.toMutableList().also { it[at.event] = ev.copy(notes = Timeline.sortedHeads(heads)) }
        return Edit(withMeasure(score, at.part, at.measure, next), at.copy(head = -1))
    }

    /** Turns the selected note (or only the selected head of a chord) into rest. */
    fun clear(score: Score, at: Cursor): Edit? {
        val evs = eventsOf(score, at.part, at.measure) ?: return null
        val ev = evs.getOrNull(at.event) ?: return null
        if (ev.isRest) return Edit(score, at)
        val newEvent = if (at.head in ev.notes.indices && ev.notes.size > 1) {
            ev.copy(notes = ev.notes.filterIndexed { i, _ -> i != at.head })
        } else {
            ev.copy(notes = emptyList(), grace = emptyList(), dynamic = null, ottava = 0)
        }
        val next = evs.toMutableList().also { it[at.event] = newEvent }
        val s = withMeasure(score, at.part, at.measure, next)
        return Edit(s, cursorAtTick(s, at.part, at.measure, Timeline.starts(evs)[at.event]).copy(head = -1))
    }

    /** Rewrites the selected event with a new duration, keeping its notes. */
    fun setDuration(score: Score, at: Cursor, dur: Duration): Edit? {
        val ev = eventsOf(score, at.part, at.measure)?.getOrNull(at.event) ?: return null
        return write(score, at, ev.notes, dur, ev.ottava, ev.dynamic, ev.grace)
    }

    // --------------------------------------------------------------- note edits

    private fun mapHeads(score: Score, at: Cursor, f: (Part, Event, NoteHead) -> NoteHead?): Edit? {
        val part = score.parts.getOrNull(at.part) ?: return null
        val evs = eventsOf(score, at.part, at.measure) ?: return null
        val ev = evs.getOrNull(at.event) ?: return null
        if (ev.isRest) return null
        val newHeads = ev.notes.mapIndexed { i, h ->
            if (at.head < 0 || at.head == i) (f(part, ev, h) ?: return null) else h
        }
        val next = evs.toMutableList().also { it[at.event] = ev.copy(notes = Timeline.sortedHeads(newHeads)) }
        return Edit(withMeasure(score, at.part, at.measure, next), at.copy(head = -1))
    }

    /** Moves the note(s) by [steps] staff positions inside the key (positive = up). */
    fun moveStep(score: Score, at: Cursor, steps: Int): Edit? = mapHeads(score, at) { part, ev, h ->
        val fifths = partFifths(score, part)
        val written = writtenMidi(part, h.midi, ev.ottava)
        val idx = Spelling.spell(written, fifths, h.alter).index + steps
        val m = soundingMidi(part, Spelling.midiFromIndex(idx, fifths), ev.ottava)
        if (m in MIN_MIDI..MAX_MIDI) NoteHead(m, null, h.tieToNext) else null
    }

    /** Raises or lowers the note(s) by [semitones]. */
    fun moveSemitones(score: Score, at: Cursor, semitones: Int): Edit? = mapHeads(score, at) { _, _, h ->
        val m = h.midi + semitones
        if (m in MIN_MIDI..MAX_MIDI) NoteHead(m, null, h.tieToNext) else null
    }

    /** Applies a sharp (+1), flat (-1) or natural (0) to the note(s). */
    fun setAccidental(score: Score, at: Cursor, delta: Int): Edit? = mapHeads(score, at) { part, ev, h ->
        val fifths = partFifths(score, part)
        val written = writtenMidi(part, h.midi, ev.ottava)
        val p = Spelling.spell(written, fifths, h.alter)
        val alter = if (delta == 0) 0 else p.alter + delta
        if (alter !in -1..1) return@mapHeads null
        val newWritten = Spelling.stepSemitones(p.step) + alter + 12 * (p.octave + 1)
        val m = soundingMidi(part, newWritten, ev.ottava)
        if (m in MIN_MIDI..MAX_MIDI) NoteHead(m, alter, h.tieToNext) else null
    }

    /** Ties the selected note(s) to the next event, or removes the tie. */
    fun toggleTie(score: Score, at: Cursor): Edit? = mapEvent(score, at) { ev ->
        if (ev.isRest) return@mapEvent null
        val target = ev.notes.getOrNull(at.head)
        val allTied = if (target != null) target.tieToNext else ev.notes.all { it.tieToNext }
        ev.copy(notes = ev.notes.mapIndexed { i, h -> if (at.head < 0 || at.head == i) h.copy(tieToNext = !allTied) else h })
    }

    private fun mapEvent(score: Score, at: Cursor, f: (Event) -> Event?): Edit? {
        val evs = eventsOf(score, at.part, at.measure) ?: return null
        val ev = evs.getOrNull(at.event) ?: return null
        val changed = f(ev) ?: return null
        val next = evs.toMutableList().also { it[at.event] = changed }
        return Edit(withMeasure(score, at.part, at.measure, next), at)
    }

    /** Sets (or clears with null) the dynamic marking such as "p" or "ff". */
    fun setDynamic(score: Score, at: Cursor, dynamic: String?): Edit? = mapEvent(score, at) { it.copy(dynamic = dynamic) }

    /** 8va (+1) or 8vb (-1): the staff shows the notes an octave lower/higher than they sound. */
    fun setOttava(score: Score, at: Cursor, ottava: Int): Edit? =
        mapEvent(score, at) { if (it.isRest) null else it.copy(ottava = ottava.coerceIn(-1, 1)) }

    /** Adds a grace note before the selected event (at most four). */
    fun addGrace(score: Score, at: Cursor, midi: Int, alter: Int?): Edit? = mapEvent(score, at) {
        if (it.isRest || it.grace.size >= 4 || midi !in MIN_MIDI..MAX_MIDI) null
        else it.copy(grace = it.grace + NoteHead(midi, alter))
    }

    fun clearGrace(score: Score, at: Cursor): Edit? = mapEvent(score, at) { it.copy(grace = emptyList()) }

    // ----------------------------------------------------------- score structure

    fun insertMeasures(score: Score, index: Int, count: Int = 1): Score {
        val at = index.coerceIn(0, score.measureCount)
        return score.copy(
            parts = score.parts.map { p ->
                p.copy(measures = p.measures.take(at) + List(count) { Measure() } + p.measures.drop(at))
            },
            marks = score.marks.take(at) + List(count) { MeasureMark() } + score.marks.drop(at),
        )
    }

    /** Removes a measure from every staff; refuses to delete the last one. */
    fun deleteMeasure(score: Score, index: Int): Score? {
        if (score.measureCount <= 1 || index !in 0 until score.measureCount) return null
        return score.copy(
            parts = score.parts.map { p -> p.copy(measures = p.measures.filterIndexed { i, _ -> i != index }) },
            marks = score.marks.filterIndexed { i, _ -> i != index },
        )
    }

    fun addPart(score: Score, instrument: Instrument): Score =
        score.copy(parts = score.parts + instrument.toPart(score.measureCount))

    /** Removes a staff together with its voices (or just a voice); refuses to delete the last staff. */
    fun removePart(score: Score, index: Int): Score? {
        if (index !in score.parts.indices) return null
        if (score.parts[index].voice > 0) return removeVoice(score, index)
        if (Voices.staffCount(score.parts) <= 1) return null
        val gone = Voices.group(score.parts, index).toSet()
        return score.copy(parts = score.parts.filterIndexed { i, _ -> i !in gone })
    }

    /** Moves the staff that starts at [from] (with its voices) to where the staff that starts at [to] is. */
    fun movePart(score: Score, from: Int, to: Int): Score {
        if (from !in score.parts.indices || to !in score.parts.indices) return score
        val a = Voices.owner(score.parts, from)
        val b = Voices.owner(score.parts, to)
        if (a == b) return score
        val groups = Voices.owners(score.parts).map { o -> Voices.group(score.parts, o) }.toMutableList()
        val fromGroup = groups.indexOfFirst { it.first() == a }
        val toGroup = groups.indexOfFirst { it.first() == b }
        groups.add(toGroup, groups.removeAt(fromGroup))
        return score.copy(parts = groups.flatten().map { score.parts[it] })
    }

    /** Switches a staff to another instrument preset, keeping its music (pitches are sounding pitches). */
    fun setInstrument(score: Score, partIndex: Int, instrument: Instrument): Score =
        withPart(score, partIndex) {
            revalidateStrings(
                it.copy(
                    name = instrument.name, program = instrument.program, clef = instrument.clef,
                    transposition = instrument.transposition, tuning = instrument.tuning, capo = 0,
                    display = if (instrument.tuning.isEmpty()) StaffDisplay.STAFF else StaffDisplay.BOTH,
                ),
            )
        }

    fun setMark(score: Score, measure: Int, mark: MeasureMark): Score =
        if (measure !in score.marks.indices) score
        else score.copy(marks = score.marks.toMutableList().also { it[measure] = mark })

    /**
     * Changes the time signature and re-bars every staff. Notes are kept and split with ties where they
     * cross the new barlines; measures are added when the music no longer fits.
     */
    fun setTimeSignature(score: Score, time: TimeSignature): Score {
        if (time == score.time) return score
        val newCap = time.measureTicks
        val oldCap = capacity(score)
        val repacked = score.parts.map { part ->
            val flat = part.measures.flatMap { Timeline.events(it, oldCap) }
            repack(flat, newCap)
        }
        val count = maxOf(score.measureCount, repacked.maxOf { it.size })
        val parts = score.parts.mapIndexed { i, p ->
            p.copy(measures = repacked[i] + List(count - repacked[i].size) { Measure() })
        }
        val marks = score.marks.take(count) + List((count - score.marks.size).coerceAtLeast(0)) { MeasureMark() }
        return score.copy(time = time, parts = parts, marks = marks)
    }

    private fun repack(events: List<Event>, cap: Int): List<Measure> {
        val measures = mutableListOf<Measure>()
        var current = mutableListOf<Event>()
        var used = 0
        fun close() {
            val filler = NoteValues.rests(used, cap - used, cap)
            measures += Timeline.normalize(current + filler, cap)
            current = mutableListOf()
            used = 0
        }
        var i = 0
        while (i < events.size) {
            val e = events[i]
            if (e.tuplet != null) {
                val g = e.tuplet!!
                var j = i
                while (j < events.size && events[j].tuplet?.group == g.group && events[j].tuplet?.actual == g.actual) j++
                val group = events.subList(i, j)
                val total = group.sumOf { it.ticks }
                if (used + total > cap && used > 0) close()
                if (total <= cap) {
                    current.addAll(group)
                    used += total
                } else {
                    group.forEach { ev -> current.addAll(NoteValues.rests(used, ev.ticks, cap)); used += ev.ticks }
                }
                i = j
                continue
            }
            var left = e.ticks
            var firstPiece = true
            while (left > 0) {
                if (used >= cap) close()
                val take = minOf(left, cap - used)
                val values = if (take == e.ticks) listOf(NoteValues.Value(take, e.type, e.dots)) else NoteValues.decompose(take)
                if (values.isEmpty()) { left = 0; break }
                for ((k, v) in values.withIndex()) {
                    val lastPiece = take == left && k == values.lastIndex
                    current += Event(
                        type = v.type, dots = v.dots,
                        notes = e.notes.map { if (lastPiece) it else it.copy(tieToNext = true) },
                        grace = if (firstPiece && k == 0) e.grace else emptyList(),
                        dynamic = if (firstPiece && k == 0) e.dynamic else null,
                        ottava = e.ottava,
                    )
                    used += v.ticks
                }
                left -= take
                firstPiece = false
            }
            i++
        }
        if (current.isNotEmpty() || measures.isEmpty()) close()
        return measures
    }
}
