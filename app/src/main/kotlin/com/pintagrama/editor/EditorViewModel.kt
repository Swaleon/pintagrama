package com.pintagrama.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pintagrama.audio.AudioEngine
import com.pintagrama.audio.ScorePlayer
import com.pintagrama.core.io.Backup
import com.pintagrama.core.io.Midi
import com.pintagrama.core.io.MusicXml
import com.pintagrama.core.model.MeasureMark
import com.pintagrama.core.model.NoteHead
import com.pintagrama.core.model.Score
import com.pintagrama.core.model.Voices
import com.pintagrama.core.model.StaffDisplay
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.music.Cursor
import com.pintagrama.core.music.Duration
import com.pintagrama.core.music.Edit
import com.pintagrama.core.music.Editing
import com.pintagrama.core.music.EventSpan
import com.pintagrama.core.music.Instrument
import com.pintagrama.core.music.RangeCheck
import com.pintagrama.core.music.ScoreView
import com.pintagrama.core.music.Spelling
import com.pintagrama.core.music.Tab
import com.pintagrama.core.music.Timeline
import com.pintagrama.core.music.Transposition
import com.pintagrama.core.render.InkNote
import com.pintagrama.core.render.InkRest
import com.pintagrama.core.render.InkSymbol
import com.pintagrama.core.render.InkTie
import com.pintagrama.data.ScoreRepository
import com.pintagrama.render.PdfExporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class EditMode { WRITE, SELECT, DRAW }

/** Where the next fret number is written: a string (0 = bottom line) of the tablature of [part] at an event. */
data class TabTarget(val part: Int, val measure: Int, val event: Int, val string: Int)

data class EditorState(
    val loaded: Boolean = false,
    val id: Long = -1,
    val score: Score = Score(),
    val cursor: Cursor? = null,
    val mode: EditMode = EditMode.WRITE,
    /** Rhythm used for the next note written. */
    val duration: Duration = Duration(),
    val restMode: Boolean = false,
    /** When on, tapping adds a note to the chord under the finger instead of replacing it. */
    val chordMode: Boolean = false,
    /** 8va (+1) / 8vb (-1) applied to the notes written next. */
    val ottava: Int = 0,
    val staffSpaceDp: Float = 10f,
    /** Bumped to make the page forget its line breaks and fill the lines afresh. */
    val layoutEpoch: Int = 0,
    /** Concert-pitch and/or single-instrument view of the same score. */
    val view: ScoreView = ScoreView(),
    /** Set after tapping a string in the tablature; the fret pad then writes notes there. */
    val tab: TabTarget? = null,
    /** Voice of the selected staff (0 = the first) that taps write into. */
    val activeVoice: Int = 0,
    val playing: List<EventSpan> = emptyList(),
    val isPlaying: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val message: String? = null,
)

@OptIn(FlowPreview::class)
@HiltViewModel
class EditorViewModel @Inject constructor(
    private val repo: ScoreRepository,
    private val audio: AudioEngine,
) : ViewModel() {

    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()

    private class Snapshot(val score: Score, val cursor: Cursor?)

    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private val player = ScorePlayer(viewModelScope, audio)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ------------------------------------------------------------------ loading

    fun load(id: Long) {
        if (_state.value.loaded && _state.value.id == id) return
        viewModelScope.launch {
            val score = repo.load(id) ?: Editing.newScore()
            _state.update { it.copy(loaded = true, id = id, score = score, cursor = Cursor(0, 0, 0)) }
            ioScope.launch {
                _state.map { it.score }.distinctUntilChanged().drop(1).debounce(600).collect { repo.save(id, it) }
            }
        }
    }

    /** Saves right away; call before leaving the screen. */
    suspend fun saveNow() {
        val s = _state.value
        if (s.loaded) withContext(Dispatchers.IO) { repo.save(s.id, s.score) }
    }

    override fun onCleared() {
        val s = _state.value
        player.close()
        if (s.loaded) ioScope.launch { repo.save(s.id, s.score) }
    }

    // ---------------------------------------------------------------- undo/redo

    private fun commit(score: Score, cursor: Cursor?) {
        val cur = _state.value
        undoStack.addLast(Snapshot(cur.score, cur.cursor))
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
        _state.update {
            it.copy(score = score, cursor = clamp(score, cursor), canUndo = true, canRedo = false)
        }
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        val cur = _state.value
        redoStack.addLast(Snapshot(cur.score, cur.cursor))
        _state.update {
            it.copy(score = prev.score, cursor = clamp(prev.score, prev.cursor), canUndo = undoStack.isNotEmpty(), canRedo = true)
        }
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        val cur = _state.value
        undoStack.addLast(Snapshot(cur.score, cur.cursor))
        _state.update {
            it.copy(score = next.score, cursor = clamp(next.score, next.cursor), canUndo = true, canRedo = redoStack.isNotEmpty())
        }
    }

    private fun clamp(score: Score, c: Cursor?): Cursor? {
        if (c == null) return null
        val part = c.part.coerceIn(0, score.parts.size - 1)
        val measure = c.measure.coerceIn(0, score.measureCount - 1)
        val count = Timeline.events(score.parts[part].measures[measure], score.time.measureTicks).size
        return Cursor(part, measure, c.event.coerceIn(0, count - 1), c.head)
    }

    private fun apply(edit: Edit?, failure: String) {
        if (edit == null) message(failure) else commit(edit.score, edit.cursor)
    }

    fun message(text: String?) = _state.update { it.copy(message = text) }

    // ------------------------------------------------------------------ writing

    /**
     * Runs a note-level edit through the active view. [at] is a cursor on the real score; [f] works on the
     * displayed score (concert pitch or one staff) and the result is mapped back onto the real one.
     */
    private fun runEdit(failure: String, at: Cursor, f: (Score, Cursor) -> Edit?) {
        val st = _state.value
        val view = st.view
        val viewCursor = view.toViewCursor(st.score, at) ?: return message("Ese pentagrama no está visible en esta vista")
        val edit = f(view.display(st.score), viewCursor)
        if (edit == null) message(failure)
        else commit(view.restore(st.score, edit.score), view.toRealCursor(st.score, edit.cursor))
    }

    private fun eventAt(score: Score, c: Cursor) =
        score.parts.getOrNull(c.part)?.measures?.getOrNull(c.measure)
            ?.let { Timeline.events(it, score.time.measureTicks) }?.getOrNull(c.event)

    /**
     * Tap in write mode. [viewPart] is the staff as displayed; the note goes into the event [event] of
     * [measure] at the pitch [pitchIndex] shown at the tapped height.
     */
    fun write(viewPart: Int, measure: Int, event: Int, pitchIndex: Int) {
        _state.update { it.copy(tab = null) }
        val st = _state.value
        val real = st.score
        val partIndex = st.view.realPart(real, viewPart)
        val realPart = real.parts.getOrNull(partIndex) ?: return
        val at = Cursor(partIndex, measure, event)
        if (st.restMode) {
            runEdit("Ese silencio no cabe ahí", at) { s, c -> Editing.write(s, c, emptyList(), st.duration) }
            return
        }
        var sounding = 0
        runEdit(
            if (st.duration.ratio != null) "El grupo no cabe en lo que queda del compás" else "Esa nota queda fuera del rango del piano",
            at,
        ) { s, c ->
            val p = s.parts[c.part]
            val fifths = Editing.partFifths(s, p)
            sounding = Editing.soundingMidi(p, Spelling.midiFromIndex(pitchIndex, fifths), st.ottava)
            if (st.chordMode) Editing.toggleChordNote(s, c, sounding, null, st.duration, st.ottava)
            else Editing.write(s, c, listOf(NoteHead(sounding)), st.duration, st.ottava)
        }
        if (_state.value.score === real) return
        player.preview(realPart.program, sounding, real.tuningHz)
        if (RangeCheck.isOutOfRange(realPart, sounding)) {
            message("Fuera del rango habitual de ${realPart.name} (${RangeCheck.describe(realPart)})")
        }
    }

    /**
     * Writes what the pen drew (already recognized, in displayed staves) as one undo step. Symbols are applied from
     * the end of the score backwards so that earlier event indices stay valid while the rhythm changes under them.
     */
    fun drawInk(symbols: List<InkSymbol>) {
        if (symbols.isEmpty()) return message("No he reconocido el dibujo. Prueba con trazos más claros y separados")
        val st = _state.value
        var s = st.view.display(st.score)
        val cap = s.time.measureTicks
        var applied = 0
        var last: Cursor? = null

        fun key(i: InkSymbol) = Triple(i.part, i.measure, i.event)

        val chords = symbols.filterIsInstance<InkNote>().groupBy { key(it) }
        val others = symbols.filter { it !is InkNote }
        val order = (chords.keys + others.map { key(it) }).distinct()
            .sortedWith(compareByDescending<Triple<Int, Int, Int>> { it.first }.thenByDescending { it.second }.thenByDescending { it.third })

        for (k in order) {
            val at = Cursor(k.first, k.second, k.third)
            val part = s.parts.getOrNull(at.part) ?: continue
            chords[k]?.let { notes ->
                val fifths = Editing.partFifths(s, part)
                val soundings = notes.map { Editing.soundingMidi(part, Spelling.midiFromIndex(it.pitchIndex, fifths), st.ottava) }
                val first = notes.first()
                val edit = Editing.write(s, at, soundings.distinct().map { NoteHead(it) }, Duration(first.type, first.dots), st.ottava)
                if (edit != null) {
                    s = edit.score
                    applied++
                    last = edit.cursor
                    notes.forEachIndexed { i, n ->
                        val delta = n.accidental ?: return@forEachIndexed
                        val ev = Timeline.events(s.parts[at.part].measures[at.measure], cap).getOrNull(at.event) ?: return@forEachIndexed
                        val head = ev.notes.indexOfFirst { it.midi == soundings[i] }
                        if (head >= 0) Editing.setAccidental(s, at.copy(head = head), delta)?.let { s = it.score }
                    }
                }
            }
            for (o in others.filter { key(it) == k }) {
                val edit = when (o) {
                    is InkRest -> Editing.write(s, at, emptyList(), Duration(o.type, o.dots))
                    is InkTie -> Editing.toggleTie(s, at)
                    else -> null
                }
                if (edit != null) { s = edit.score; applied++; if (o is InkRest) last = edit.cursor }
            }
        }
        if (applied == 0) return message("Eso no cabe ahí; mira que el compás tenga sitio")
        commit(st.view.restore(st.score, s), last?.let { st.view.toRealCursor(st.score, it) } ?: st.cursor)
    }

    /** Tap on a string of the tablature in write mode: the next fret number goes there. */
    fun tabTarget(viewPart: Int, measure: Int, event: Int, string: Int) {
        val st = _state.value
        val part = st.view.realPart(st.score, viewPart)
        val p = st.score.parts.getOrNull(part) ?: return
        if (string !in p.tuning.indices) return
        _state.update {
            it.copy(tab = TabTarget(part, measure, event, string), cursor = clamp(it.score, Cursor(part, measure, event)))
        }
    }

    /** Moves the target to a neighbouring string. */
    fun tabStringStep(delta: Int) {
        val st = _state.value
        val t = st.tab ?: return
        val size = st.score.parts.getOrNull(t.part)?.tuning?.size ?: return
        _state.update { it.copy(tab = t.copy(string = (t.string + delta).coerceIn(0, size - 1))) }
    }

    /** Writes [fret] on the target string, then moves on to the next event so a tune can be typed in a row. */
    fun tabFret(fret: Int) {
        val st = _state.value
        val t = st.tab ?: return
        val before = st.score
        runEdit("Ese traste no se puede escribir ahí", Cursor(t.part, t.measure, t.event)) { s, c ->
            Editing.writeTab(s, c, t.string, fret, st.duration, st.chordMode, st.ottava)
        }
        val after = _state.value
        if (after.score === before) return
        val c = after.cursor
        _state.update { it.copy(tab = c?.let { cur -> TabTarget(cur.part, cur.measure, cur.event, t.string) }) }
        val part = after.score.parts[t.part]
        player.preview(part.program, Tab.midiAt(part, t.string, fret), after.score.tuningHz)
    }

    fun closeTab() = _state.update { it.copy(tab = null) }

    /** [cursor] is expressed in displayed staves. */
    fun select(cursor: Cursor) {
        val before = _state.value.cursor?.measure
        _state.update {
            val real = it.view.toRealCursor(it.score, cursor)
            // Selecting something written in a voice makes that voice the one taps write into.
            it.copy(cursor = clamp(it.score, real), activeVoice = it.score.parts.getOrNull(real.part)?.voice ?: 0)
        }
        val st = _state.value
        // Touching another measure while the piece plays moves the playback there.
        if (player.isPlaying && st.mode == EditMode.SELECT && st.cursor != null && st.cursor.measure != before) {
            playFrom(st.cursor.measure)
            return
        }
        previewSelected()
    }

    fun setActiveVoice(voice: Int) = _state.update { it.copy(activeVoice = voice) }

    /** Adds a voice to the staff of the selection (the first staff if nothing is selected) and writes into it next. */
    fun addVoice() {
        val st = _state.value
        val staff = Voices.owner(st.score.parts, st.cursor?.part ?: 0)
        val next = Editing.addVoice(st.score, staff)
            ?: return message("Un pentagrama admite hasta ${Voices.MAX} voces")
        commit(next, st.cursor)
        val voice = next.parts[Voices.group(next.parts, staff).last()].voice
        _state.update { it.copy(activeVoice = voice) }
        message("Voz ${voice + 1}: toca el pentagrama para escribir en ella")
    }

    /** Removes the voice taps write into, with its notes (the first voice of a staff stays). */
    fun removeActiveVoice() {
        val st = _state.value
        val staff = Voices.owner(st.score.parts, st.cursor?.part ?: 0)
        val index = Voices.group(st.score.parts, staff).getOrNull(st.activeVoice)?.takeIf { st.activeVoice > 0 }
            ?: return message("Elige la voz que quieres quitar (la primera no se puede quitar)")
        val next = Editing.removePart(st.score, index) ?: return
        commit(next, st.cursor?.copy(part = staff, event = 0, head = -1))
        _state.update { it.copy(activeVoice = 0) }
    }

    fun setConcertView(concert: Boolean) = _state.update { it.copy(view = it.view.copy(concert = concert)) }

    /** Shows a single instrument (its own part, as a musician would read it), or all of them with null. */
    fun setSoloView(part: Int?) = _state.update {
        val c = it.cursor
        it.copy(
            view = it.view.copy(solo = part),
            cursor = if (part != null && c != null) c.copy(part = part) else c,
        )
    }

    private fun selectedEvent(st: EditorState = _state.value) =
        st.cursor?.let { c ->
            st.score.parts.getOrNull(c.part)?.measures?.getOrNull(c.measure)
                ?.let { Timeline.events(it, st.score.time.measureTicks) }?.getOrNull(c.event)
        }

    private fun previewSelected() {
        val st = _state.value
        val c = st.cursor ?: return
        val e = selectedEvent(st) ?: return
        val note = e.notes.getOrNull(c.head) ?: e.notes.firstOrNull() ?: return
        player.preview(st.score.parts[c.part].program, note.midi, st.score.tuningHz)
    }

    fun setMode(mode: EditMode) = _state.update { it.copy(mode = mode) }

    fun toggleChordMode() = _state.update { it.copy(chordMode = !it.chordMode) }

    fun setOttavaMode(value: Int) = _state.update { it.copy(ottava = if (it.ottava == value) 0 else value) }

    // ----------------------------------------------------------------- duration

    /** Duration shown in the toolbar: the selected event's in select mode, otherwise the next one to write. */
    fun shownDuration(st: EditorState): Duration {
        if (st.mode == EditMode.SELECT) {
            selectedEvent(st)?.let { e ->
                return Duration(e.type, e.dots, e.tuplet?.actual ?: 0)
            }
        }
        return st.duration
    }

    private fun changeDuration(f: (Duration) -> Duration) {
        val st = _state.value
        val next = f(shownDuration(st))
        if (st.mode == EditMode.SELECT && st.cursor != null && selectedEvent(st) != null) {
            runEdit("Esa duración no cabe ahí", st.cursor) { s, c -> Editing.setDuration(s, c, next) }
        } else {
            _state.update { it.copy(duration = next) }
        }
    }

    fun setType(type: com.pintagrama.core.model.NoteType) = changeDuration { it.copy(type = type) }

    fun cycleDots() = changeDuration { it.copy(dots = (it.dots + 1) % 3) }

    fun setTuplet(n: Int) = changeDuration { it.copy(tuplet = if (it.tuplet == n) 0 else n) }

    fun toggleRest() {
        val st = _state.value
        if (st.mode == EditMode.SELECT && st.cursor != null && selectedEvent(st)?.isRest == false) {
            runEdit("No se pudo", st.cursor.copy(head = -1)) { s, c -> Editing.clear(s, c) }
        } else {
            _state.update { it.copy(restMode = !it.restMode) }
        }
    }

    // --------------------------------------------------------------- note edits

    private fun withCursor(failure: String, f: (Score, Cursor) -> Edit?) {
        val st = _state.value
        val c = st.cursor ?: return message("Selecciona primero una nota")
        runEdit(failure, c, f)
    }

    fun accidental(delta: Int) {
        withCursor("Solo se admiten sostenidos y bemoles simples") { s, c -> Editing.setAccidental(s, c, delta) }
        previewSelected()
    }

    fun step(steps: Int) {
        withCursor("No se puede mover más") { s, c -> Editing.moveStep(s, c, steps) }
        previewSelected()
    }

    fun octave(direction: Int) {
        withCursor("Se saldría del rango") { s, c -> Editing.moveSemitones(s, c, 12 * direction) }
        previewSelected()
    }

    fun deleteSelected() = withCursor("Nada que borrar") { s, c -> Editing.clear(s, c) }

    fun toggleTie() = withCursor("Selecciona una nota para ligarla") { s, c -> Editing.toggleTie(s, c) }

    fun setDynamic(dynamic: String?) = withCursor("Selecciona una nota") { s, c -> Editing.setDynamic(s, c, dynamic) }

    fun setSelectedOttava(value: Int) = withCursor("Selecciona una nota") { s, c ->
        val current = eventAt(s, c)?.ottava ?: 0
        Editing.setOttava(s, c, if (current == value) 0 else value)
    }

    /** Adds a grace note a step above (+1) or below (-1) the first note of the selected event. */
    fun addGrace(direction: Int) = withCursor("Selecciona una nota para añadirle una nota de gracia") { s, c ->
        val part = s.parts[c.part]
        val ev = eventAt(s, c) ?: return@withCursor null
        val base = ev.notes.firstOrNull() ?: return@withCursor null
        val fifths = Editing.partFifths(s, part)
        val written = Editing.writtenMidi(part, base.midi, ev.ottava)
        val idx = Spelling.spell(written, fifths, base.alter).index + direction
        val midi = Editing.soundingMidi(part, Spelling.midiFromIndex(idx, fifths), ev.ottava)
        Editing.addGrace(s, c, midi, null)
    }

    fun clearGrace() = withCursor("Selecciona una nota") { s, c -> Editing.clearGrace(s, c) }

    fun move(delta: Int) {
        val st = _state.value
        val c = st.cursor ?: return
        val cap = st.score.time.measureTicks
        fun count(m: Int) = Timeline.events(st.score.parts[c.part].measures[m], cap).size
        var m = c.measure
        var e = c.event + delta
        if (e >= count(m)) {
            if (m + 1 < st.score.measureCount) { m++; e = 0 } else e = count(m) - 1
        } else if (e < 0) {
            if (m > 0) { m--; e = count(m) - 1 } else e = 0
        }
        _state.update { it.copy(cursor = Cursor(c.part, m, e)) }
        previewSelected()
    }

    // ---------------------------------------------------------------- structure

    private fun update(failure: String, f: (Score) -> Score?) {
        val st = _state.value
        val next = f(st.score)
        if (next == null) message(failure) else commit(next, st.cursor)
    }

    fun setTitle(title: String) = _state.update { it.copy(score = it.score.copy(title = title)) }

    fun setComposer(composer: String) = _state.update { it.copy(score = it.score.copy(composer = composer)) }

    fun setTimeSignature(time: TimeSignature) = update("") { Editing.setTimeSignature(it, time) }

    fun setKey(fifths: Int) = update("") { it.copy(fifths = fifths) }

    fun setTempo(bpm: Int) = update("") { it.copy(tempo = bpm.coerceIn(30, 300)) }

    fun setTuning(hz: Double) = update("") { it.copy(tuningHz = hz.coerceIn(400.0, 480.0)) }

    fun setBarsPerSystem(n: Int) = update("") { it.copy(barsPerSystem = n.coerceIn(0, 12)) }

    fun setStemMode(mode: com.pintagrama.core.model.StemMode) = update("") { it.copy(stemMode = mode) }

    /** Lines keep their measures while notes are edited; this fills them afresh. */
    fun reflowLines() = _state.update { it.copy(layoutEpoch = it.layoutEpoch + 1) }

    fun zoom(deltaDp: Float) = _state.update { it.copy(staffSpaceDp = (it.staffSpaceDp + deltaDp).coerceIn(6f, 18f)) }

    fun transpose(semitones: Int) {
        val st = _state.value
        val moved = Transposition.transpose(st.score, semitones)
        if (moved == null) message("Alguna nota se saldría del rango del piano") else {
            commit(moved, st.cursor)
            val dir = if (semitones > 0) "+" else "−"
            message("Transpuesto $dir${kotlin.math.abs(semitones)} semitono${if (kotlin.math.abs(semitones) == 1) "" else "s"}")
        }
    }

    /** Opens strings of an instrument, bottom line first; an empty list removes its tablature. */
    fun setPartTuning(part: Int, strings: List<Int>) {
        _state.update { it.copy(tab = null) }
        update("") { Editing.setTuning(it, part, strings) }
    }

    fun setPartCapo(part: Int, capo: Int) = update("") { Editing.setCapo(it, part, capo) }

    fun setPartClef(part: Int, clef: com.pintagrama.core.model.Clef) = update("") { Editing.setClef(it, part, clef) }

    fun setPartDisplay(part: Int, display: StaffDisplay) {
        _state.update { it.copy(tab = null) }
        update("") { Editing.setStaffDisplay(it, part, display) }
    }

    /** Keeps the automatically chosen strings of a staff as the player's own. */
    fun bakeFingering(part: Int) {
        update("") { Editing.bakeFingering(it, part) }
        message("Digitación fijada")
    }

    fun addPart(instrument: Instrument) = update("") { Editing.addPart(it, instrument) }

    fun removePart(index: Int) {
        _state.update { it.copy(view = it.view.copy(solo = null)) }
        update("Debe quedar al menos un instrumento") { Editing.removePart(it, index) }
    }

    fun movePart(from: Int, to: Int) {
        _state.update { it.copy(view = it.view.copy(solo = null)) }
        update("") { Editing.movePart(it, from, to) }
    }

    fun setInstrument(part: Int, instrument: Instrument) = update("") { Editing.setInstrument(it, part, instrument) }

    fun insertMeasure(position: InsertAt) {
        val st = _state.value
        val m = st.cursor?.measure ?: (st.score.measureCount - 1)
        val at = when (position) {
            InsertAt.BEFORE -> m
            InsertAt.AFTER -> m + 1
            InsertAt.END -> st.score.measureCount
        }
        commit(Editing.insertMeasures(st.score, at, 1), st.cursor)
    }

    fun deleteMeasure() {
        val st = _state.value
        val m = st.cursor?.measure ?: return message("Selecciona un compás")
        val next = Editing.deleteMeasure(st.score, m)
        if (next == null) message("Debe quedar al menos un compás") else commit(next, st.cursor)
    }

    /** Edits the marks of the measure that holds the selection. */
    fun editMark(f: (MeasureMark) -> MeasureMark) {
        val st = _state.value
        val m = st.cursor?.measure ?: return message("Selecciona un compás")
        commit(Editing.setMark(st.score, m, f(st.score.mark(m))), st.cursor)
    }

    // ----------------------------------------------------------------- playback

    /**
     * Plays from the selected measure (from the start when nothing is selected or [fromStart] is true); while it
     * plays, the same button stops it.
     */
    fun togglePlay(fromStart: Boolean = false) {
        if (player.isPlaying) {
            player.stop()
            return
        }
        val st = _state.value
        val measure = if (fromStart) 0 else st.cursor?.measure ?: 0
        if (measure > 0) message("Reproduciendo desde el compás ${measure + 1}")
        playFrom(measure)
    }

    private fun playFrom(measure: Int) {
        _state.update { it.copy(isPlaying = true) }
        player.play(
            _state.value.score,
            fromMeasure = measure,
            onActive = { spans -> _state.update { it.copy(playing = spans) } },
            onFinished = { _state.update { it.copy(isPlaying = false, playing = emptyList()) } },
        )
    }

    fun stopPlayback() = player.stop()

    // ------------------------------------------------------------------ exports

    /** The PDF follows the active view: concert pitch and/or the part of a single instrument. */
    suspend fun pdfBytes(): ByteArray = withContext(Dispatchers.Default) {
        val st = _state.value
        PdfExporter.export(st.view.display(st.score))
    }

    fun musicXmlText(): String = MusicXml.export(_state.value.score)

    suspend fun midiBytes(): ByteArray = withContext(Dispatchers.Default) { Midi.export(_state.value.score) }

    fun backupText(): String = Backup.encode(listOf(_state.value.score))

    fun fileName(extension: String): String {
        val base = _state.value.score.title.replace(Regex("[\\\\/:*?\"<>|]+"), "").trim().ifEmpty { "partitura" }
        return "$base.$extension"
    }

    enum class InsertAt { BEFORE, AFTER, END }
}
