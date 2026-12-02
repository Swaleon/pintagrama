package com.pintagrama.transcribe

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pintagrama.core.audio.Grid
import com.pintagrama.core.music.Instruments
import com.pintagrama.ui.Options
import com.pintagrama.ui.SectionTitle
import com.pintagrama.ui.Selector

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TranscribeScreen(onBack: () -> Unit, onDone: (Long) -> Unit, vm: TranscribeViewModel = hiltViewModel()) {
    val st by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    fun leave() {
        vm.cancelRecording()
        onBack()
    }
    BackHandler(enabled = st.phase != Phase.WORKING) { leave() }

    LaunchedEffect(st.resultId) {
        st.resultId?.let {
            vm.consumeResult()
            onDone(it)
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startRecording()
        else vm.update { it.copy(error = "Sin permiso de micrófono no se puede grabar. Puedes dárselo en los ajustes del móvil, o elegir un archivo de audio.") }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.transcribeFile(uri)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Audio a partitura") },
                navigationIcon = {
                    IconButton(onClick = ::leave, enabled = st.phase != Phase.WORKING) {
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
            Text(
                "Canta, silba o toca, y la app escribe lo que oye. Todo se procesa en el móvil; no se sube nada a internet. " +
                    "El resultado se abre en el editor para que lo corrijas a mano.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val busy = st.phase != Phase.IDLE

            SectionTitle("Qué hay en el audio")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(st.mode == TranscribeMode.VOICE, { if (!busy) vm.update { it.copy(mode = TranscribeMode.VOICE) } },
                    { Text("Una voz o un instrumento") })
                FilterChip(st.mode == TranscribeMode.CHORDS, { if (!busy) vm.update { it.copy(mode = TranscribeMode.CHORDS) } },
                    { Text("Varias notas a la vez") })
            }
            Text(
                if (st.mode == TranscribeMode.VOICE)
                    "Detecta una sola melodía (voz, silbido, flauta, violín…). Es lo más fiable."
                else
                    "Detecta acordes y varias voces (piano, guitarra…) con una red neuronal. Es más lenta y puede equivocarse más.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionTitle("Ritmo")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Detectar el tempo automáticamente", Modifier.weight(1f))
                Switch(st.autoTempo, { if (!busy) vm.update { s -> s.copy(autoTempo = it) } })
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
            } else {
                Text(
                    "Si la música es muy rápida, puede salir a la mitad de su tempo; en ese caso indícalo tú.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Selector(
                    "Notas más cortas", if (st.grid == Grid.SIXTEENTH) "Semicorcheas" else "Corcheas",
                    listOf("Semicorcheas" to Grid.SIXTEENTH, "Corcheas" to Grid.EIGHTH), Modifier.weight(1f),
                ) { g -> if (!busy) vm.update { it.copy(grid = g) } }
                Selector(
                    "Compás", Options.meterName(st.time), Options.METERS.map { Options.meterName(it) to it }, Modifier.weight(1f),
                ) { t -> if (!busy) vm.update { it.copy(time = t) } }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Permitir tresillos", Modifier.weight(1f))
                Switch(st.triplets, { if (!busy) vm.update { s -> s.copy(triplets = it) } })
            }

            SectionTitle("Resultado")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Selector(
                    "Instrumento", st.instrument.name, Instruments.ALL.map { it.name to it }, Modifier.weight(1f),
                ) { i -> if (!busy) vm.update { it.copy(instrument = i) } }
                Selector(
                    "Afinación (La4)", "${st.tuningHz.toInt()} Hz", Options.TUNINGS.map { "${it.toInt()} Hz" to it }, Modifier.weight(1f),
                ) { hz -> if (!busy) vm.update { it.copy(tuningHz = hz) } }
            }

            st.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }

            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (st.phase) {
                    Phase.IDLE -> {
                        Button(
                            onClick = {
                                vm.clearError()
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (granted) vm.startRecording() else permission.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("Grabar con el micrófono") }
                        OutlinedButton(
                            onClick = { vm.clearError(); picker.launch(arrayOf("audio/*")) },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("Elegir un archivo de audio") }
                    }
                    Phase.RECORDING -> {
                        Text(
                            "Grabando… %d:%02d".format(st.seconds.toInt() / 60, st.seconds.toInt() % 60),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        LinearProgressIndicator(progress = { st.level.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(10.dp))
                        Text(
                            "Si la barra casi no se mueve, acércate al micrófono. Mejor un sitio silencioso.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = vm::stopRecording, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Text("Parar y transcribir")
                        }
                        OutlinedButton(onClick = vm::cancelRecording, modifier = Modifier.fillMaxWidth()) { Text("Descartar") }
                    }
                    Phase.WORKING -> {
                        Text(st.stage, style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(progress = { st.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(10.dp))
                        Text(
                            "Puede tardar un poco con audios largos. No cierres la pantalla.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
