package com.pintagrama.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** A score stored as JSON (see core:io Backup) plus the columns needed to list and sort them. */
@Entity(tableName = "scores")
data class ScoreEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val updatedAt: Long,
    val json: String,
)

/** Light projection for the library list, so the full JSON is not loaded. */
data class ScoreSummary(val id: Long, val title: String, val updatedAt: Long)

@Dao
interface ScoreDao {
    @Query("SELECT id, title, updatedAt FROM scores ORDER BY updatedAt DESC")
    fun observeSummaries(): Flow<List<ScoreSummary>>

    @Query("SELECT * FROM scores WHERE id = :id")
    suspend fun get(id: Long): ScoreEntity?

    @Query("SELECT * FROM scores ORDER BY updatedAt DESC")
    suspend fun all(): List<ScoreEntity>

    @Insert
    suspend fun insert(entity: ScoreEntity): Long

    @Update
    suspend fun update(entity: ScoreEntity)

    @Query("DELETE FROM scores WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [ScoreEntity::class], version = 1, exportSchema = false)
abstract class ScoreDatabase : RoomDatabase() {
    abstract fun scoreDao(): ScoreDao
}
