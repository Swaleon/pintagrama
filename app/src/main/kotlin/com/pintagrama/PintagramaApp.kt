package com.pintagrama

import android.app.Application
import com.pintagrama.render.MusicFont
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class PintagramaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MusicFont.init(this)
    }
}
