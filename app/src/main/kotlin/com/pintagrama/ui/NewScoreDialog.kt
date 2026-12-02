package com.pintagrama.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import com.pintagrama.core.model.TimeSignature
import com.pintagrama.core.music.Instrument
import com.pintagrama.core.music.Instruments

/** What the person chose when starting a score: the staves exist (empty) before any note is written. */
data class NewScoreConfig(
    val title: String,
    val instruments: List<Instrument>,
    val measures: Int,
    val time: TimeSignature,
    val fifths: Int,
)

@Composable
fun NewScoreDialog(onDismiss: () -> Unit, onCreate: (NewScoreConfig) -> Unit) {
    var title by remember { mutableStateOf("Sin título") }
    var instruments by remember { mutableStateOf(listOf(Instruments.byId("piano")!!)) }
    var measures by remember { mutableStateOf(16) }
    var time by remember { mutableStateOf(TimeSignature(4, 4)) }
    var fifths by remember { mutableStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nueva partitura") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title, onValueChange = { title = it.take(80) },
                    label = { Text("Título") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Text("Instrumentos (un pentagrama cada uno)", style = MaterialTheme.typography.labelLarge)
                instruments.forEachIndexed { i, inst ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. ${inst.name}", Modifier.weight(1f))
                        if (instruments.size > 1) {
                            IconButton(onClick = { instruments = instruments.filterIndexed { k, _ -> k != i } }) {
                                Icon(Icons.Default.Close, contentDescription = "Quitar")
                            }
                        }
                    }
                }
                Selector(
                    label = "Añadir instrumento", current = "Elegir…",
                    options = Instruments.ALL.map { it.name to it },
                ) { instruments = instruments + it }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Compases: $measures", Modifier.weight(1f))
                    OutlinedButton(onClick = { measures = (measures - 4).coerceAtLeast(1) }) { Text("−4") }
                    OutlinedButton(onClick = { measures = (measures - 1).coerceAtLeast(1) }) { Text("−1") }
                    OutlinedButton(onClick = { measures = (measures + 1).coerceAtMost(200) }) { Text("+1") }
                    OutlinedButton(onClick = { measures = (measures + 4).coerceAtMost(200) }) { Text("+4") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Selector(
                        label = "Compás", current = Options.meterName(time),
                        options = Options.METERS.map { Options.meterName(it) to it }, modifier = Modifier.weight(1f),
                    ) { time = it }
                    Selector(
                        label = "Armadura", current = Options.keyName(fifths),
                        options = (-7..7).map { Options.keyName(it) to it }, modifier = Modifier.weight(1f),
                    ) { fifths = it }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onCreate(NewScoreConfig(title.trim().ifEmpty { "Sin título" }, instruments, measures, time, fifths)) }) {
                Text("Crear")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
