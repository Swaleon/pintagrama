package com.pintagrama.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pintagrama.core.model.Anchor
import com.pintagrama.core.model.Jump
import com.pintagrama.core.model.StaffDisplay
import com.pintagrama.core.music.Instruments
import com.pintagrama.core.music.Spelling
import com.pintagrama.core.music.Tunings
import com.pintagrama.ui.Options
import com.pintagrama.ui.SectionTitle
import com.pintagrama.ui.Selector

class ExportActions(
    val pdf: () -> Unit,
    val musicXml: () -> Unit,
    val midi: () -> Unit,
    val backup: () -> Unit,
    val newScore: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(vm: EditorViewModel, st: EditorState, export: ExportActions, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val score = st.score
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
        ) {
            Text("Más ajustes", style = MaterialTheme.typography.titleLarge)

            // ------------------------------------------------------------ score
            SectionTitle("Partitura")
            var title by remember(st.id) { mutableStateOf(score.title) }
            var composer by remember(st.id) { mutableStateOf(score.composer) }
            OutlinedTextField(
                value = title, onValueChange = { title = it.take(80); vm.setTitle(title) },
                label = { Text("Título (aparece en el PDF)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = composer, onValueChange = { composer = it.take(80); vm.setComposer(composer) },
                label = { Text("Compositor (opcional)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Selector(
                    "Compás", Options.meterName(score.time), Options.METERS.map { Options.meterName(it) to it },
                    Modifier.weight(1f),
                ) { vm.setTimeSignature(it) }
                Selector(
                    "Armadura (sonido real)", Options.keyName(score.fifths), (-7..7).map { Options.keyName(it) to it },
                    Modifier.weight(1f),
                ) { vm.setKey(it) }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                var tempo by remember(st.id, score.tempo) { mutableStateOf(score.tempo.toString()) }
                OutlinedTextField(
                    value = tempo,
                    onValueChange = { v ->
                        tempo = v.filter { it.isDigit() }.take(3)
                        tempo.toIntOrNull()?.takeIf { it in 30..300 }?.let(vm::setTempo)
                    },
                    label = { Text("Tempo (negras/min)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Selector(
                    "Afinación (La4)", "${trimHz(score.tuningHz)} Hz",
                    Options.TUNINGS.map { "${trimHz(it)} Hz" to it }, Modifier.weight(1f),
                ) { vm.setTuning(it) }
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.setTuning(score.tuningHz - 1.0) }, modifier = Modifier.weight(1f)) { Text("La4 −1 Hz") }
                OutlinedButton(onClick = { vm.setTuning(score.tuningHz + 1.0) }, modifier = Modifier.weight(1f)) { Text("La4 +1 Hz") }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Selector(
                    "Compases por línea",
                    if (score.barsPerSystem == 0) "Automático" else "${score.barsPerSystem} (igual anchura)",
                    listOf("Automático" to 0) + (1..8).map { "$it compases, igual anchura" to it },
                    Modifier.weight(1f),
                ) { vm.setBarsPerSystem(it) }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Selector(
                    "Dirección de las plicas",
                    if (score.stemMode == com.pintagrama.core.model.StemMode.AUTO) "Automática" else "Formal (solo por altura)",
                    listOf(
                        "Automática: por altura y opuestas si dos voces suenan a la vez" to com.pintagrama.core.model.StemMode.AUTO,
                        "Formal: solo por altura (Si de la 3.ª línea)" to com.pintagrama.core.model.StemMode.FORMAL,
                    ),
                    Modifier.weight(1f),
                ) { vm.setStemMode(it) }
            }
            OutlinedButton(onClick = vm::reflowLines, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("Recolocar los compases en las líneas")
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.zoom(-1f) }, modifier = Modifier.weight(1f)) { Text("Partitura más pequeña") }
                OutlinedButton(onClick = { vm.zoom(1f) }, modifier = Modifier.weight(1f)) { Text("Más grande") }
            }

            // ------------------------------------------------------ instruments
            SectionTitle("Instrumentos")
            val staffs = com.pintagrama.core.model.Voices.owners(score.parts)
            staffs.forEachIndexed { k, i ->
                val part = score.parts[i]
                val voices = com.pintagrama.core.model.Voices.group(score.parts, i).size
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Selector(
                        "Pentagrama ${k + 1}" + if (voices > 1) " ($voices voces)" else "", part.name, Instruments.ALL.map { it.name to it },
                        Modifier.weight(1f),
                    ) { vm.setInstrument(i, it) }
                    IconButton(onClick = { vm.movePart(i, staffs[k - 1]) }, enabled = k > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Subir")
                    }
                    IconButton(onClick = { vm.movePart(i, staffs[k + 1]) }, enabled = k < staffs.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Bajar")
                    }
                    IconButton(onClick = { vm.removePart(i) }, enabled = staffs.size > 1) {
                        Icon(Icons.Default.Close, contentDescription = "Quitar")
                    }
                }
                Selector(
                    "Clave del pentagrama ${i + 1}", "Clave de ${part.clef.label}",
                    com.pintagrama.core.model.Clef.entries.map { "Clave de ${it.label}" to it },
                ) { vm.setPartClef(i, it) }
            }
            Selector(
                "Añadir instrumento", "Elegir…", Instruments.ALL.map { it.name to it },
                Modifier.padding(top = 4.dp),
            ) { vm.addPart(it) }
            Text(
                "Cada instrumento escribe en su propia tonalidad (por ejemplo, el clarinete en Si♭ se ve un tono más alto) y suena con su sonido.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            // ---------------------------------------------------------- tablature
            SectionTitle("Tablatura")
            var customFor by remember { mutableStateOf<Int?>(null) }
            score.parts.forEachIndexed { i, part ->
                if (part.voice > 0) return@forEachIndexed
                Text(part.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                val tuningName = if (part.tuning.isEmpty()) "Sin tablatura"
                else Tunings.matching(part.tuning)?.name ?: "Afinación personalizada"
                Selector(
                    "Afinación", tuningName,
                    listOf<Pair<String, List<Int>?>>("Sin tablatura" to emptyList()) +
                        Tunings.ALL.map { it.name to it.strings } + listOf("Personalizada…" to null),
                ) { choice -> if (choice == null) customFor = i else vm.setPartTuning(i, choice) }
                if (part.tuning.isNotEmpty()) {
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                        Selector(
                            "Mostrar",
                            when (part.display) {
                                StaffDisplay.STAFF -> "Solo pentagrama"
                                StaffDisplay.BOTH -> "Pentagrama y tablatura"
                                StaffDisplay.TAB -> "Solo tablatura"
                            },
                            listOf("Solo pentagrama" to StaffDisplay.STAFF, "Pentagrama y tablatura" to StaffDisplay.BOTH, "Solo tablatura" to StaffDisplay.TAB),
                            Modifier.weight(1.4f),
                        ) { vm.setPartDisplay(i, it) }
                        OutlinedButton(onClick = { vm.setPartCapo(i, part.capo - 1) }, enabled = part.capo > 0, modifier = Modifier.height(46.dp)) { Text("−") }
                        Text("Cejilla ${part.capo}", Modifier.padding(bottom = 12.dp))
                        OutlinedButton(onClick = { vm.setPartCapo(i, part.capo + 1) }, enabled = part.capo < 12, modifier = Modifier.height(46.dp)) { Text("+") }
                    }
                    OutlinedButton(onClick = { vm.bakeFingering(i) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text("Fijar la digitación automática")
                    }
                }
            }
            Text(
                "Escribe en la tablatura tocando una cuerda y pulsando el traste: la nota aparece también en el pentagrama. Si escribes en el pentagrama, la app elige la cuerda y el traste que menos mueven la mano; «Fijar» convierte esa elección en la tuya.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            customFor?.let { i ->
                CustomTuningDialog(
                    initial = score.parts[i].tuning.ifEmpty { Tunings.byId("guitar-standard")!!.strings },
                    onDismiss = { customFor = null },
                    onConfirm = { vm.setPartTuning(i, it); customFor = null },
                )
            }

            // -------------------------------------------------------------- view
            SectionTitle("Vista")
            Selector(
                "Ver",
                st.view.solo?.let { i -> score.parts.getOrNull(i)?.let { "Solo ${it.name}" } } ?: "Todos los instrumentos",
                listOf<Pair<String, Int?>>("Todos los instrumentos" to null) +
                    score.parts.mapIndexed { i, p -> i to p }.filter { it.second.voice == 0 }.map { (i, p) -> "Solo ${p.name}" to i },
            ) { vm.setSoloView(it) }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sonido real (sin transponer instrumentos)", Modifier.weight(1f))
                Switch(checked = st.view.concert, onCheckedChange = vm::setConcertView)
            }
            Text(
                "Es la misma partitura vista de otra forma: la tonalidad escrita de cada instrumento, la de sonido real, o solo la parte de uno. El PDF sigue la vista elegida.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            // ---------------------------------------------------------- measure
            val measure = st.cursor?.measure
            SectionTitle(if (measure != null) "Compás ${measure + 1} (el seleccionado)" else "Compases")
            val mark = measure?.let { score.mark(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.insertMeasure(EditorViewModel.InsertAt.BEFORE) }, Modifier.weight(1f), enabled = measure != null) { Text("Insertar antes") }
                OutlinedButton(onClick = { vm.insertMeasure(EditorViewModel.InsertAt.AFTER) }, Modifier.weight(1f), enabled = measure != null) { Text("Insertar después") }
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.insertMeasure(EditorViewModel.InsertAt.END) }, Modifier.weight(1f)) { Text("Añadir al final") }
                OutlinedButton(onClick = { vm.deleteMeasure() }, Modifier.weight(1f), enabled = measure != null) { Text("Eliminar compás") }
            }
            if (mark != null) {
                Text("Repeticiones", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(mark.repeatStart, { vm.editMark { it.copy(repeatStart = !it.repeatStart) } }, { Text("Inicio ‖:") })
                    FilterChip(mark.repeatEnd, { vm.editMark { it.copy(repeatEnd = !it.repeatEnd) } }, { Text("Fin :‖") })
                    if (mark.repeatEnd) {
                        FilterChip(mark.repeatTimes == 2, { vm.editMark { it.copy(repeatTimes = 2) } }, { Text("2 veces") })
                        FilterChip(mark.repeatTimes == 3, { vm.editMark { it.copy(repeatTimes = 3) } }, { Text("3 veces") })
                    }
                }
                Text("Finales distintos", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "1ª vez", 2 to "2ª vez", 3 to "3ª vez").forEach { (n, label) ->
                        FilterChip(mark.volta == n, { vm.editMark { it.copy(volta = if (it.volta == n) 0 else n) } }, { Text(label) })
                    }
                }
                Text("Coda, segno y saltos", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Anchor.SEGNO to "Segno", Anchor.CODA to "Coda", Anchor.TO_CODA to "A la coda", Anchor.FINE to "Fine").forEach { (a, label) ->
                        FilterChip(mark.anchor == a, { vm.editMark { it.copy(anchor = if (it.anchor == a) null else a) } }, { Text(label) })
                    }
                }
                Selector(
                    "Salto al final de este compás",
                    mark.jump?.let(::jumpName) ?: "Ninguno",
                    listOf<Pair<String, Jump?>>("Ninguno" to null) + Jump.entries.map { jumpName(it) to it },
                    Modifier.padding(top = 4.dp),
                ) { j -> vm.editMark { it.copy(jump = j) } }
                Text("Tempo y expresión", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Options.EXPRESSIONS.forEach { (word, bpm) ->
                        FilterChip(
                            mark.text == word,
                            { vm.editMark { m -> if (m.text == word) m.copy(text = null, tempo = null) else m.copy(text = word, tempo = bpm ?: m.tempo) } },
                            { Text(if (bpm != null) "$word ♩=$bpm" else word) },
                        )
                    }
                }
            }

            // -------------------------------------------------------- transpose
            SectionTitle("Transponer")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.transpose(-1) }, Modifier.weight(1f)) { Text("−1 semitono") }
                OutlinedButton(onClick = { vm.transpose(1) }, Modifier.weight(1f)) { Text("+1 semitono") }
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.transpose(-12) }, Modifier.weight(1f)) { Text("−1 octava") }
                OutlinedButton(onClick = { vm.transpose(12) }, Modifier.weight(1f)) { Text("+1 octava") }
            }

            // ----------------------------------------------------------- export
            SectionTitle("Exportar y guardar")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = export.pdf, Modifier.weight(1f)) { Text("PDF") }
                OutlinedButton(onClick = export.musicXml, Modifier.weight(1f)) { Text("MusicXML") }
                OutlinedButton(onClick = export.midi, Modifier.weight(1f)) { Text("MIDI") }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = export.backup, Modifier.weight(1f)) { Text("Copia de seguridad") }
                OutlinedButton(onClick = export.newScore, Modifier.weight(1f)) { Text("Nueva partitura") }
            }
            Text(
                "La partitura se guarda sola en este dispositivo.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NotationSheet(vm: EditorViewModel, st: EditorState, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val cursor = st.cursor
        val event = cursor?.let { c ->
            st.score.parts.getOrNull(c.part)?.measures?.getOrNull(c.measure)
                ?.let { com.pintagrama.core.music.Timeline.events(it, st.score.time.measureTicks) }?.getOrNull(c.event)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding()) {
            Text("Notación de la nota seleccionada", style = MaterialTheme.typography.titleLarge)
            if (event == null || event.isRest) {
                Text(
                    "Selecciona una nota (modo Seleccionar) para aplicarle dinámica, ligadura, notas de gracia u octava.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            SectionTitle("Dinámica")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Options.DYNAMICS.forEach { d ->
                    FilterChip(event?.dynamic == d, { vm.setDynamic(if (event?.dynamic == d) null else d) }, { Text(d) })
                }
            }
            SectionTitle("Ligadura")
            OutlinedButton(onClick = vm::toggleTie, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp)) {
                Text("Ligar con la nota siguiente (o quitar)")
            }
            SectionTitle("Notas de gracia (adorno)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.addGrace(1) }, Modifier.weight(1f)) { Text("Por arriba") }
                OutlinedButton(onClick = { vm.addGrace(-1) }, Modifier.weight(1f)) { Text("Por abajo") }
                OutlinedButton(onClick = vm::clearGrace, Modifier.weight(1f)) { Text("Quitar") }
            }
            SectionTitle("Octava")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.octave(1) }, Modifier.weight(1f)) { Text("Subir una octava") }
                OutlinedButton(onClick = { vm.octave(-1) }, Modifier.weight(1f)) { Text("Bajar una octava") }
            }
            Text("Signo de octava (suena distinto de lo escrito)", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(event?.ottava == 1, { vm.setSelectedOttava(1) }, { Text("8va a la nota") })
                FilterChip(event?.ottava == -1, { vm.setSelectedOttava(-1) }, { Text("8vb a la nota") })
                FilterChip(st.ottava == 1, { vm.setOttavaMode(1) }, { Text("Escribir en 8va") })
                FilterChip(st.ottava == -1, { vm.setOttavaMode(-1) }, { Text("Escribir en 8vb") })
            }
            Text(
                "Con 8va, lo que ves escrito suena una octava más agudo; con 8vb, una más grave.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
            )
        }
    }
}

/** Lets the player tune every string by hand; strings are listed from the top line of the tablature down. */
@Composable
private fun CustomTuningDialog(initial: List<Int>, onDismiss: () -> Unit, onConfirm: (List<Int>) -> Unit) {
    var strings by remember { mutableStateOf(initial) }
    val notes = (24..88).map { m -> "${Spelling.name(Spelling.spell(m, 0))} ($m)" to m }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Afinación personalizada") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                strings.indices.reversed().forEach { i ->
                    Selector(
                        "Cuerda ${strings.size - i}", Spelling.name(Spelling.spell(strings[i], 0)), notes,
                    ) { m -> strings = strings.toMutableList().also { it[i] = m } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { strings = listOf(strings.first() - 5) + strings },
                        enabled = strings.size < 12 && strings.first() > 29,
                        modifier = Modifier.weight(1f),
                    ) { Text("Añadir cuerda grave") }
                    OutlinedButton(
                        onClick = { strings = strings.drop(1) },
                        enabled = strings.size > 1,
                        modifier = Modifier.weight(1f),
                    ) { Text("Quitar una") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(strings) }) { Text("Aceptar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private fun jumpName(j: Jump) = when (j) {
    Jump.DA_CAPO -> "D.C. (da capo)"
    Jump.DAL_SEGNO -> "D.S. (dal segno)"
    Jump.DA_CAPO_AL_FINE -> "D.C. al Fine"
    Jump.DA_CAPO_AL_CODA -> "D.C. al Coda"
    Jump.DAL_SEGNO_AL_FINE -> "D.S. al Fine"
    Jump.DAL_SEGNO_AL_CODA -> "D.S. al Coda"
}

private fun trimHz(hz: Double): String = if (hz % 1.0 == 0.0) hz.toInt().toString() else "%.1f".format(hz)
