package com.pintagrama.data

import com.pintagrama.core.io.Backup
import com.pintagrama.core.model.Score
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ScoreRepository @Inject constructor(private val dao: ScoreDao) {

    fun observeSummaries(): Flow<List<ScoreSummary>> = dao.observeSummaries()

    suspend fun create(score: Score = Score()): Long =
        dao.insert(ScoreEntity(title = score.title, updatedAt = System.currentTimeMillis(), json = encode(score)))

    suspend fun load(id: Long): Score? = dao.get(id)?.let { decode(it.json) }

    suspend fun save(id: Long, score: Score) {
        dao.update(ScoreEntity(id, score.title, System.currentTimeMillis(), encode(score)))
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun duplicate(id: Long): Long? {
        val original = load(id) ?: return null
        return create(original.copy(title = original.title + " (copia)"))
    }

    suspend fun exportAll(): List<Score> = dao.all().mapNotNull { decode(it.json) }

    /** Adds every score of a backup as a new score; returns how many were added. */
    suspend fun importAll(scores: List<Score>): Int {
        scores.forEach { create(it) }
        return scores.size
    }

    private fun encode(score: Score) = Backup.encode(listOf(score))

    private fun decode(json: String): Score? =
        runCatching { Backup.decode(json).firstOrNull() }.getOrNull()
}
