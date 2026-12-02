package com.pintagrama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.pintagrama.editor.EditorScreen
import com.pintagrama.library.LibraryScreen
import com.pintagrama.separation.SeparationScreen
import com.pintagrama.transcribe.TranscribeScreen
import com.pintagrama.ui.PintagramaTheme
import com.pintagrama.ui.TutorialScreen
import com.pintagrama.ui.TutorialSeen
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PintagramaTheme { AppRoot() }
        }
    }
}

@Composable
private fun AppRoot() {
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var newRequested by rememberSaveable { mutableStateOf(false) }
    var transcribing by rememberSaveable { mutableStateOf(false) }
    var separating by rememberSaveable { mutableStateOf(false) }
    val id = openId
    val context = androidx.compose.ui.platform.LocalContext.current
    val tutorialSeen = remember { TutorialSeen(context) }
    var tutorial by rememberSaveable { mutableStateOf(!tutorialSeen.seen) }
    if (tutorial) {
        TutorialScreen(onClose = { tutorialSeen.seen = true; tutorial = false })
    } else if (separating) {
        SeparationScreen(
            onBack = { separating = false },
            onDone = { scoreId -> separating = false; openId = scoreId },
        )
    } else if (transcribing) {
        TranscribeScreen(
            onBack = { transcribing = false },
            onDone = { scoreId -> transcribing = false; openId = scoreId },
        )
    } else if (id != null) {
        EditorScreen(
            scoreId = id,
            onBack = { openId = null },
            onNewScore = { openId = null; newRequested = true },
        )
    } else {
        LibraryScreen(
            onOpen = { openId = it },
            onTranscribe = { transcribing = true },
            onSeparate = { separating = true },
            onHelp = { tutorial = true },
            newRequested = newRequested,
            onNewHandled = { newRequested = false },
        )
    }
}
