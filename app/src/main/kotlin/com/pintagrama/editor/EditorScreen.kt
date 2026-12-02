package com.pintagrama.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pintagrama.core.model.NoteType
import com.pintagrama.ui.VoiceColors
import com.pintagrama.core.model.Voices
import com.pintagrama.core.music.RangeCheck
import com.pintagrama.core.music.Spelling
import com.pintagrama.core.music.Tab
import com.pintagrama.core.music.Timeline
import com.pintagrama.ui.AppIcons
import com.pintagrama.ui.DockButton
import com.pintagrama.ui.DockText
import com.pintagrama.ui.DotGlyph
import com.pintagrama.ui.NoteGlyph
import com.pintagrama.ui.RestGlyph
import com.pintagrama.ui.writeUri
import kotlinx.coroutines.launch

@Composable
fun EditorScreen(scoreId: Long, onBack: () -> Unit, onNewScore: () -> Unit) {
    val vm: EditorViewModel = hiltViewModel(key = "editor-$scoreId")
    LaunchedEffect(scoreId) { vm.load(scoreId) }
    val st by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var showSettings by remember { mutableStateOf(false) }
    var showNotation by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    fun leave() {
        scope.launch {
            vm.stopPlayback()
            vm.saveNow()
            onBack()
        }
    }
    BackHandler { leave() }

    LaunchedEffect(st.message) {
        st.message?.takeIf { it.isNotBlank() }?.let {
            snackbar.showSnackbar(it, duration = androidx.compose.material3.SnackbarDuration.Short)
        }
        vm.message(null)
    }

    fun save(label: String, bytes: suspend () -> ByteArray, uri: android.net.Uri?) {
        if (uri == null) return
        scope.launch {
            runCatching { context.writeUri(uri, bytes()) }
                .onSuccess { vm.message("$label guardado") }
                .onFailure { vm.message("No se pudo guardar el archivo") }
        }
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
        save("PDF", { vm.pdfBytes() }, it)
    }
    val xmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/xml")) {
        save("MusicXML", { vm.musicXmlText().toByteArray(Charsets.UTF_8) }, it)
    }
    val midiLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/midi")) {
        save("MIDI", { vm.midiBytes() }, it)
    }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        save("Copia de seguridad", { vm.backupText().toByteArray(Charsets.UTF_8) }, it)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = 8.dp)) },
        topBar = { TopBar(vm, st, onBack = ::leave) },
        bottomBar = { Dock(vm, st, onMore = { showSettings = true }, onNotation = { showNotation = true }) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (st.loaded) {
                // The same score seen as concert pitch and/or as the part of a single instrument.
                val view = st.view
                val shownScore = remember(st.score, view) { view.display(st.score) }
                val shownCursor = view.toViewCursor(st.score, st.cursor)
                val shownPlaying = remember(st.playing, view, st.score) {
                    st.playing.mapNotNull { span -> view.viewPart(st.score, span.part)?.let { span.copy(part = it) } }
                }
                val warnings = remember(st.score, view) {
                    RangeCheck.outOfRange(st.score)
                        .mapNotNull { ref -> view.viewPart(st.score, ref.part)?.let { ref.copy(part = it) } }
                        .toSet()
                }
                ScoreCanvas(
                    score = shownScore,
                    cursor = shownCursor,
                    playing = shownPlaying,
                    mode = st.mode,
                    staffSpaceDp = st.staffSpaceDp,
                    layoutKey = st.id to st.layoutEpoch,
                    scrollState = scroll,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp),
                    warnings = warnings,
                    tabTarget = st.tab?.let { t -> view.viewPart(st.score, t.part)?.let { t.copy(part = it) } },
                    onWrite = vm::write,
                    onTabTarget = vm::tabTarget,
                    onSelect = vm::select,
                    onInk = vm::drawInk,
                    activeVoice = st.activeVoice,
                )
            }
        }
    }

    if (showNotation) NotationSheet(vm, st, onDismiss = { showNotation = false })
    if (showSettings) {
        SettingsSheet(
            vm, st,
            ExportActions(
                pdf = { pdfLauncher.launch(vm.fileName("pdf")) },
                musicXml = { xmlLauncher.launch(vm.fileName("musicxml")) },
                midi = { midiLauncher.launch(vm.fileName("mid")) },
                backup = { backupLauncher.launch(vm.fileName("json")) },
                newScore = { showSettings = false; scope.launch { vm.saveNow(); onNewScore() } },
            ),
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun TopBar(vm: EditorViewModel, st: EditorState, onBack: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Row(
            Modifier.statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver") }
            var title by remember(st.id) { mutableStateOf(st.score.title) }
            LaunchedEffect(st.score.title) { if (title != st.score.title) title = st.score.title }
            BasicTextField(
                value = title,
                onValueChange = { title = it.take(80); vm.setTitle(title) },
                singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 10.dp),
            )
            IconButton(onClick = vm::undo, enabled = st.canUndo) { Icon(AppIcons.Undo, contentDescription = "Deshacer") }
            IconButton(onClick = vm::redo, enabled = st.canRedo) { Icon(AppIcons.Redo, contentDescription = "Rehacer") }
            if (st.cursor != null && !st.isPlaying && st.cursor.measure > 0) {
                TextButton(onClick = { vm.togglePlay(fromStart = true) }) { Text("Desde el inicio") }
            }
            IconButton(
                onClick = { vm.togglePlay() },
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                if (st.isPlaying) Icon(AppIcons.Stop, contentDescription = "Parar")
                else Icon(Icons.Default.PlayArrow, contentDescription = "Reproducir")
            }
        }
    }
}

@Composable
private fun Dock(vm: EditorViewModel, st: EditorState, onMore: () -> Unit, onNotation: () -> Unit) {
    val shown = vm.shownDuration(st)
    val event = st.cursor?.let { c ->
        st.score.parts.getOrNull(c.part)?.measures?.getOrNull(c.measure)
            ?.let { Timeline.events(it, st.score.time.measureTicks) }?.getOrNull(c.event)
    }
    val hasNote = event != null && !event.isRest
    var tupletMenu by remember { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Column(
            Modifier.navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                infoText(vm, st),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            VoiceBar(vm, st)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NoteType.entries.forEach { t ->
                    DockButton(shown.type == t, Modifier.weight(1f), onClick = { vm.setType(t) }) { NoteGlyph(t) }
                }
                DockButton(shown.dots > 0, Modifier.weight(1f), onClick = vm::cycleDots) { DotGlyph() }
                Box(Modifier.weight(1f)) {
                    DockButton(shown.tuplet != 0, Modifier.fillMaxWidth(), onClick = { tupletMenu = true }) {
                        DockText(if (shown.tuplet != 0) shown.tuplet.toString() else "3")
                    }
                    DropdownMenu(expanded = tupletMenu, onDismissRequest = { tupletMenu = false }) {
                        listOf(0 to "Sin grupo irregular", 3 to "Tresillo (3 en el tiempo de 2)", 5 to "Quintillo (5 en 4)",
                            6 to "Seisillo (6 en 4)", 7 to "Septillo (7 en 4)").forEach { (n, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { tupletMenu = false; vm.setTuplet(if (n == 0) shown.tuplet else n) },
                            )
                        }
                    }
                }
                DockButton(st.restMode, Modifier.weight(1f), onClick = vm::toggleRest) { RestGlyph() }
            }
            if (st.tab != null && st.mode == EditMode.WRITE) {
                TabPad(vm)
            } else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DockButton(false, Modifier.weight(1f), enabled = hasNote, onClick = { vm.accidental(1) }) { DockText("♯") }
                DockButton(false, Modifier.weight(1f), enabled = hasNote, onClick = { vm.accidental(-1) }) { DockText("♭") }
                DockButton(false, Modifier.weight(1f), enabled = hasNote, onClick = { vm.accidental(0) }) { DockText("♮") }
                DockButton(false, Modifier.weight(1f), enabled = hasNote, onClick = { vm.step(1) }) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Subir")
                }
                DockButton(false, Modifier.weight(1f), enabled = hasNote, onClick = { vm.step(-1) }) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Bajar")
                }
                DockButton(false, Modifier.weight(1f), enabled = st.cursor != null, onClick = { vm.move(-1) }) {
                    Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Anterior")
                }
                DockButton(false, Modifier.weight(1f), enabled = st.cursor != null, onClick = { vm.move(1) }) {
                    Icon(Icons.Default.KeyboardArrowRight, contentDescription = "Siguiente")
                }
                DockButton(false, Modifier.weight(1f), enabled = hasNote, onClick = vm::deleteSelected) {
                    Icon(Icons.Default.Delete, contentDescription = "Borrar", tint = MaterialTheme.colorScheme.error)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(3.4f).height(46.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DockButton(st.mode == EditMode.WRITE, Modifier.weight(1f), onClick = { vm.setMode(EditMode.WRITE) }) {
                        Text("Escribir", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    DockButton(st.mode == EditMode.SELECT, Modifier.weight(1f), onClick = { vm.setMode(EditMode.SELECT) }) {
                        Text("Elegir", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    DockButton(st.mode == EditMode.DRAW, Modifier.weight(1f), onClick = { vm.setMode(EditMode.DRAW) }) {
                        Text("Dibujar", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                DockButton(st.chordMode, Modifier.weight(1f), onClick = vm::toggleChordMode) {
                    Text("Acorde", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                DockButton(false, Modifier.weight(1.1f), onClick = onNotation) {
                    Text("Notación", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                DockButton(false, Modifier.weight(0.9f), onClick = onMore) {
                    Text("Más", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Fret numbers 0..24 (swipe sideways) and the string selector, used after tapping a string of the tablature. */
@Composable
private fun TabPad(vm: EditorViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        DockButton(false, Modifier.width(44.dp), onClick = { vm.tabStringStep(1) }) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Cuerda más aguda")
        }
        DockButton(false, Modifier.width(44.dp), onClick = { vm.tabStringStep(-1) }) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Cuerda más grave")
        }
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (fret in 0..Tab.MAX_FRET) {
                DockButton(false, Modifier.width(44.dp), onClick = { vm.tabFret(fret) }) { DockText(fret.toString(), 17) }
            }
        }
        DockButton(false, Modifier.width(44.dp), onClick = vm::closeTab) {
            Icon(Icons.Default.Close, contentDescription = "Cerrar tablatura")
        }
    }
}

private fun infoText(vm: EditorViewModel, st: EditorState): String {
    val tabTarget = st.tab
    if (tabTarget != null && st.mode == EditMode.WRITE) {
        val part = st.score.parts.getOrNull(tabTarget.part)
        if (part != null && tabTarget.string in part.tuning.indices) {
            val open = Spelling.name(Spelling.spell(part.tuning[tabTarget.string] + part.capo, 0))
            return "Tablatura · ${part.name} · cuerda ${tabTarget.string + 1} ($open) · pulsa un traste"
        }
    }
    val shown = vm.shownDuration(st)
    val typeName = when (shown.type) {
        NoteType.WHOLE -> "redonda"
        NoteType.HALF -> "blanca"
        NoteType.QUARTER -> "negra"
        NoteType.EIGHTH -> "corchea"
        NoteType.SIXTEENTH -> "semicorchea"
    }
    val extras = buildString {
        if (shown.dots > 0) append(if (shown.dots == 1) " con puntillo" else " con doble puntillo")
        if (shown.tuplet != 0) append(" · grupo de ${shown.tuplet}")
    }
    if (st.mode == EditMode.WRITE) {
        val what = if (st.restMode) "silencio de $typeName" else typeName
        val chord = if (st.chordMode) " · acorde" else ""
        val oct = when (st.ottava) { 1 -> " · 8va"; -1 -> " · 8vb"; else -> "" }
        return "Escribir · $what$extras$chord$oct · toca un hueco a la altura de la nota"
    }
    if (st.mode == EditMode.DRAW) {
        return "Dibujar · traza la nota sobre el pentagrama (cabeza, plica, corchete) y espera un momento"
    }
    val c = st.cursor ?: return "Seleccionar · toca una nota o un silencio"
    val part = st.score.parts[c.part]
    val ev = Timeline.events(part.measures[c.measure], st.score.time.measureTicks).getOrNull(c.event)
    val names = ev?.notes?.joinToString(", ") {
        val fifths = com.pintagrama.core.music.Editing.partFifths(st.score, part)
        Spelling.name(Spelling.spell(com.pintagrama.core.music.Editing.writtenMidi(part, it.midi, ev.ottava), fifths, it.alter))
    }
    val subject = if (ev == null || ev.isRest) "silencio" else names
    return "Compás ${c.measure + 1} · ${part.name} · $subject · $typeName$extras"
}

/** Which voice of the selected staff the next notes go to: one coloured button per voice, plus add and remove. */
@Composable
private fun VoiceBar(vm: EditorViewModel, st: EditorState) {
    val staff = Voices.owner(st.score.parts, st.cursor?.part ?: 0)
    val group = Voices.group(st.score.parts, staff)
    var confirmRemove by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Voz", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        group.indices.forEach { k ->
            val color = if (group.size > 1) VoiceColors[(k + 1).coerceAtMost(VoiceColors.lastIndex)] else MaterialTheme.colorScheme.onSurface
            val selected = st.activeVoice.coerceAtMost(group.lastIndex) == k
            Surface(
                onClick = { vm.setActiveVoice(k) },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                color = if (selected) color.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
                border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, color) else null,
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(color, androidx.compose.foundation.shape.CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("${k + 1}", fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (group.size < Voices.MAX) {
            TextButton(onClick = vm::addVoice, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                Text("＋ Añadir voz")
            }
        }
        if (st.activeVoice > 0 && st.activeVoice < group.size) {
            TextButton(onClick = { confirmRemove = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                Text("Quitar voz ${st.activeVoice + 1}", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirmRemove) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("¿Quitar la voz ${st.activeVoice + 1}?") },
            text = { Text("Se borran las notas que has escrito en ella. Puedes deshacerlo con el botón de deshacer.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; vm.removeActiveVoice() }) { Text("Quitar") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancelar") } },
        )
    }
}
