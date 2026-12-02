package com.pintagrama.separation

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Remembers where the person's separation service lives. Stored privately in the app; it never leaves the phone. */
@Singleton
class SeparationSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("separation", Context.MODE_PRIVATE)

    var address: String
        get() = prefs.getString("address", "").orEmpty()
        set(value) = prefs.edit().putString("address", value.trim()).apply()

    var token: String
        get() = prefs.getString("token", "").orEmpty()
        set(value) = prefs.edit().putString("token", value.trim()).apply()
}
