package com.pintagrama.separation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pintagrama.core.audio.Grid
import com.pintagrama.ui.Options
import com.pintagrama.ui.SectionTitle
import com.pintagrama.ui.Selector

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeparationScreen(onBack: () -> Unit, onDone: (Long) -> Unit, vm: SeparationViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<Uri?>(null) }

    BackHandler(enabled = !st.working) { onBack() }
    LaunchedEffect(st.resultId) {
        st.resultId?.let {
            vm.consumeResult()
            onDone(it)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pending = uri
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Separar canción") },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !st.working) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Función experimental: sale un borrador", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Separa una canción en voz, bajo, batería y resto, y transcribe cada pista. Separar una mezcla y " +
                            "transcribirla son tareas difíciles: espera notas que faltan, notas de más y ritmos aproximados. " +
                            "La partitura se abre en el editor para que la corrijas a mano.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            SectionTitle("Tu ordenador")
            Text(
                "La separación la hace un programa que ejecutas en tu ordenador (carpeta tools\\separation-server, " +
                    "lee su README). Al arrancar muestra una dirección y una clave. El móvil y el ordenador deben estar " +
                    "en la misma wifi. Nada se sube a internet.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = st.address, onValueChange = { vm.setConnection(it, st.token) },
                label = { Text("Dirección (por ejemplo 192.168.1.20:8765)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                enabled = !st.working, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = st.token, onValueChange = { vm.setConnection(st.address, it) },
                label = { Text("Clave de acceso") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                enabled = !st.working, modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::testConnection, enabled = !st.working && !st.checking && st.address.isNotBlank()) {
                    Text(if (st.checking) "Probando…" else "Probar conexión")
                }
            }
            st.connection?.let {
                Text(it, color = if (st.connectionOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }

            if (st.engines.isNotEmpty()) {
                SectionTitle("Cómo se transcribe")
                Selector(
                    "Método",
                    st.engine?.let { "Mezcla entera con $it" } ?: "Separar pistas y transcribir cada una",
                    listOf("Separar pistas y transcribir cada una" to null) + st.engines.map { "Mezcla entera con $it" to it },
                ) { e -> if (!st.working) vm.update { it.copy(engine = e) } }
                if (st.engine != null) {
                    Text(
                        "Una sola pasada sobre la mezcla, sin separar: reconoce los instrumentos que suenan y coloca las notas " +
                            "según el pulso de la grabación. En las pruebas de la app es el método que mejor acierta.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Seguir el pulso y el compás de la grabación", Modifier.weight(1f))
                        Switch(st.followBeats, { if (!st.working) vm.update { s -> s.copy(followBeats = it) } })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Modo híbrido: completar con las pistas separadas", Modifier.weight(1f))
                        Switch(st.hybrid, { if (!st.working) vm.update { s -> s.copy(hybrid = it) } })
                    }
                    if (st.hybrid) {
                        Text(
                            "Además de la mezcla entera, el ordenador separa las pistas y añade el bajo, los golpes de batería y las " +
                                "notas que el modelo no escribió. Acierta algo más, pero tarda unas 10 veces la duración de la canción.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Text(
                            "Licencia: el modelo (MuScriptor) es de uso no comercial (CC BY-NC 4.0) y solo debe usarse con música " +
                                "sobre la que tengas derechos. Es para uso personal.",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            SectionTitle("Cuánta canción")
            Selector(
                "Parte de la canción que se procesa",
                when (st.limitSeconds) { 0 -> "Canción completa"; 30 -> "Primeros 30 segundos"; 60 -> "Primeros 60 segundos"; else -> "Primeros ${st.limitSeconds / 60} minutos" },
                listOf("Primeros 30 segundos" to 30, "Primeros 60 segundos" to 60, "Primeros 2 minutos" to 120, "Canción completa" to 0),
            ) { s -> if (!st.working) vm.update { it.copy(limitSeconds = s) } }
            Text(
                "Sin tarjeta gráfica, separar tarda unas 8 veces la duración del audio (en un portátil modesto, 25 segundos " +
                    "de música llevaron unos 3 minutos). Para probar, empieza con 30 o 60 segundos.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionTitle("Ritmo de la partitura")
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Detectar el tempo automáticamente", Modifier.weight(1f))
                Switch(st.autoTempo, { if (!st.working) vm.update { s -> s.copy(autoTempo = it) } })
            }
            if (!st.autoTempo) {
                var text by remember { mutableStateOf(st.bpm.toString()) }
                OutlinedTextField(
                    value = text,
                    onValueChange = { v ->
                        text = v.filter { it.isDigit() }.take(3)
                        text.toIntOrNull()?.takeIf { it in 30..260 }?.let { b -> vm.update { it.copy(bpm = b) } }
                    },
                    label = { Text("Tempo (negras por minuto)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Selector(
                    "Notas más cortas", if (st.grid == Grid.SIXTEENTH) "Semicorcheas" else "Corcheas",
                    listOf("Semicorcheas" to Grid.SIXTEENTH, "Corcheas" to Grid.EIGHTH), Modifier.weight(1f),
                ) { g -> if (!st.working) vm.update { it.copy(grid = g) } }
                Selector(
                    "Compás", Options.meterName(st.time), Options.METERS.map { Options.meterName(it) to it }, Modifier.weight(1f),
                ) { t -> if (!st.working) vm.update { it.copy(time = t) } }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Permitir tresillos", Modifier.weight(1f))
                Switch(st.triplets, { if (!st.working) vm.update { s -> s.copy(triplets = it) } })
            }

            st.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }

            if (st.working) {
                Text(st.stage, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                LinearProgressIndicator(progress = { st.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(10.dp))
                Text(
                    "En un ordenador sin tarjeta gráfica puede tardar varios minutos. Mantén la app abierta.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) { Text("Cancelar") }
            } else {
                Button(
                    onClick = { vm.clearError(); picker.launch(arrayOf("audio/*")) },
                    enabled = st.address.isNotBlank() && st.token.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp),
                ) { Text("Elegir una canción y separarla") }
                if (st.address.isBlank() || st.token.isBlank()) {
                    Text(
                        "Escribe primero la dirección y la clave de tu ordenador.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    pending?.let { uri ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Resultado aproximado") },
            text = {
                Text(
                    (if (st.engine != null) {
                        "La partitura que saldrá es un borrador: los instrumentos se reconocen y transcriben de forma " +
                            "automática y pueden tener errores. Confirmas que tienes derechos sobre esta música para " +
                            "transcribirla (condición de la licencia del modelo). ¿Quieres continuar?"
                    } else {
                        "La partitura que saldrá es un borrador: la voz, el bajo, la batería y el resto se separan y se " +
                            "transcriben de forma automática y pueden tener errores. ¿Quieres continuar?"
                    }),
                )
            },
            confirmButton = { TextButton(onClick = { pending = null; vm.start(uri) }) { Text("Continuar") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancelar") } },
        )
    }
}
