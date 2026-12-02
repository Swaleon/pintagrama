package com.pintagrama.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pintagrama.data.ScoreSummary
import com.pintagrama.ui.NewScoreDialog
import com.pintagrama.ui.readUriText
import com.pintagrama.ui.writeUri
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpen: (Long) -> Unit,
    onTranscribe: () -> Unit,
    onSeparate: () -> Unit,
    onHelp: () -> Unit,
    newRequested: Boolean,
    onNewHandled: () -> Unit,
    vm: LibraryViewModel = hiltViewModel(),
) {
    val scores by vm.scores.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var showNew by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<ScoreSummary?>(null) }

    LaunchedEffect(newRequested) {
        if (newRequested) {
            showNew = true
            onNewHandled()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val text = context.readUriText(uri)
                if (text.trimStart().startsWith("{")) vm.importBackup(text) else vm.importMusicXml(text)
            }.onSuccess { snackbar.showSnackbar(it) }
                .onFailure { snackbar.showSnackbar(it.message ?: "No se pudo importar el archivo") }
        }
    }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching { context.writeUri(uri, vm.backupText().toByteArray(Charsets.UTF_8)) }
                .onSuccess { snackbar.showSnackbar("Copia de seguridad guardada") }
                .onFailure { snackbar.showSnackbar("No se pudo guardar la copia") }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Pintagrama") },
                actions = {
                    TextButton(onClick = onTranscribe) { Text("Audio a partitura") }
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Más") }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Ayuda y tutorial") },
                                onClick = { menuOpen = false; onHelp() },
                            )
                            DropdownMenuItem(
                                text = { Text("Separar canción (experimental)") },
                                onClick = { menuOpen = false; onSeparate() },
                            )
                            DropdownMenuItem(
                                text = { Text("Importar MusicXML o copia") },
                                onClick = { menuOpen = false; importLauncher.launch(arrayOf("*/*")) },
                            )
                            DropdownMenuItem(
                                text = { Text("Copia de seguridad de todo") },
                                onClick = { menuOpen = false; backupLauncher.launch("pintagrama-copia.json") },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showNew = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Nueva") },
            )
        },
    ) { padding ->
        if (scores.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "Aún no hay partituras.\nPulsa «Nueva» para empezar.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp),
                )
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(scores, key = { it.id }) { s ->
                    var open by remember { mutableStateOf(false) }
                    Card(
                        Modifier.fillMaxWidth().clickable { onOpen(s.id) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.title.ifBlank { "Sin título" }, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.updatedAt)),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Opciones") }
                                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                    DropdownMenuItem(text = { Text("Duplicar") }, onClick = { open = false; vm.duplicate(s.id) })
                                    DropdownMenuItem(text = { Text("Eliminar") }, onClick = { open = false; toDelete = s })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNew) {
        NewScoreDialog(
            onDismiss = { showNew = false },
            onCreate = { config ->
                showNew = false
                scope.launch { onOpen(vm.create(config)) }
            },
        )
    }
    toDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("¿Eliminar «${s.title.ifBlank { "Sin título" }}»?") },
            text = { Text("Esta acción no se puede deshacer. Si quieres conservarla, haz antes una copia de seguridad.") },
            confirmButton = { TextButton(onClick = { vm.delete(s.id); toDelete = null }) { Text("Eliminar") } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancelar") } },
        )
    }
}
