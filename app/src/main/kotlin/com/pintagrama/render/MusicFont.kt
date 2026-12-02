package com.pintagrama.render

import android.content.Context
import android.graphics.Typeface

/** Bravura (SMuFL, SIL OFL 1.1), the music font that [com.pintagrama.core.render.GlyphCmd]s are drawn with. */
object MusicFont {
    private const val ASSET = "fonts/Bravura.otf"

    @Volatile
    private var loaded: Typeface? = null

    /** Called once from [com.pintagrama.PintagramaApp]. */
    fun init(context: Context) {
        if (loaded == null) loaded = Typeface.createFromAsset(context.applicationContext.assets, ASSET)
    }

    val typeface: Typeface
        get() = loaded ?: error("MusicFont.init must run before the first score is drawn")
}
