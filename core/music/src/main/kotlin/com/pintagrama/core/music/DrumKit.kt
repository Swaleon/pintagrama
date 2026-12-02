package com.pintagrama.core.music

import java.util.Properties

/** How the notes of a drum staff sound: each line or space is one drum of the General MIDI kit. */
object DrumKit {
    private val map: Map<Int, Int> by lazy {
        val stream = DrumKit::class.java.classLoader.getResourceAsStream("drums/gm-map.properties")
        val p = Properties().also { props -> stream?.use { props.load(it.reader(Charsets.UTF_8)) } }
        p.stringPropertyNames().mapNotNull { k -> k.trim().toIntOrNull()?.let { it to (p.getProperty(k).trim().toIntOrNull() ?: it) } }.toMap()
    }

    /** The General MIDI percussion key (35..81) played by the note written at [staffMidi] on a drum staff. */
    fun gmKey(staffMidi: Int): Int = (map[staffMidi] ?: staffMidi).coerceIn(35, 81)
}
