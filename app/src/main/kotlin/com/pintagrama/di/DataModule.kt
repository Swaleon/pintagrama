package com.pintagrama.di

import android.content.Context
import androidx.room.Room
import com.pintagrama.data.ScoreDao
import com.pintagrama.data.ScoreDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): ScoreDatabase =
        Room.databaseBuilder(context, ScoreDatabase::class.java, "pintagrama.db").build()

    @Provides
    fun scoreDao(db: ScoreDatabase): ScoreDao = db.scoreDao()
}
