package com.pintagrama.audio

import android.content.Context
import com.pintagrama.core.music.BasicEngine
import com.pintagrama.core.music.SoundEngine
import com.pintagrama.core.music.SoundFont
import com.pintagrama.core.music.SoundFontEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Loads the bundled General MIDI SoundFont once; falls back to the basic synthesizer if it cannot be read. */
@Singleton
class AudioEngine @Inject constructor(@ApplicationContext private val context: Context) {
    private val lock = Mutex()
    private var engine: SoundEngine? = null

    /** True when the realistic SoundFont is in use (false means the simple fallback synth). */
    var usingSoundFont: Boolean = false
        private set

    suspend fun get(): SoundEngine = lock.withLock {
        engine ?: withContext(Dispatchers.Default) {
            runCatching {
                val bytes = context.assets.open(SOUNDFONT_ASSET).use { it.readBytes() }
                SoundFontEngine(SoundFont.parse(bytes)).also { usingSoundFont = true } as SoundEngine
            }.getOrElse { BasicEngine() }
        }.also { engine = it }
    }

    companion object {
        const val SOUNDFONT_ASSET = "soundfont/GeneralUser-GS.sf2"
    }
}
