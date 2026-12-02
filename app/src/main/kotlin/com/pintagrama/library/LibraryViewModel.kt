package com.pintagrama.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pintagrama.core.io.Backup
import com.pintagrama.core.io.MusicXml
import com.pintagrama.core.music.Editing
import com.pintagrama.data.ScoreRepository
import com.pintagrama.data.ScoreSummary
import com.pintagrama.ui.NewScoreConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(private val repo: ScoreRepository) : ViewModel() {

    val scores: StateFlow<List<ScoreSummary>> =
        repo.observeSummaries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    suspend fun create(config: NewScoreConfig): Long = repo.create(
        Editing.newScore(
            title = config.title,
            instruments = config.instruments,
            measures = config.measures,
            time = config.time,
            fifths = config.fifths,
        ),
    )

    fun delete(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun duplicate(id: Long) {
        viewModelScope.launch { repo.duplicate(id) }
    }

    /** Adds the score of a MusicXML file; returns the message to show. */
    suspend fun importMusicXml(text: String): String {
        val score = MusicXml.import(text)
        repo.create(score)
        return "«${score.title}» importada"
    }

    /** Adds every score of a backup file; returns the message to show. */
    suspend fun importBackup(text: String): String {
        val n = repo.importAll(Backup.decode(text))
        return if (n == 1) "1 partitura importada" else "$n partituras importadas"
    }

    suspend fun backupText(): String = Backup.encode(repo.exportAll())
}
