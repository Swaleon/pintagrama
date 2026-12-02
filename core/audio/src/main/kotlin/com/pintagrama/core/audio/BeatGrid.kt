package com.pintagrama.core.audio

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The pulse of a recording as a beat tracker heard it (the service runs Beat This!): the time of every beat, which
 * beat opens a bar and how many beats a bar has. Unlike a single tempo it follows a performer who speeds up and slows
 * down, so notes can be placed against the beats that were actually played.
 */
class BeatGrid(
    /** Time in seconds of every beat, increasing; at least two. */
    val beats: List<Double>,
    /** Beats per bar, or null when the meter could not be determined. */
    val beatsPerBar: Int?,
    /** Time in seconds of the first bar line the tracker found. */
    val firstDownbeat: Double,
    /** Tempo of a straight line through the beats, in beats per minute. */
    val bpm: Double,
    /** Whether the beats fit a constant tempo. */
    val steady: Boolean = true,
    /** Seconds by which the transcribed onsets run late against these beats (null if not measured). Subtract it from them. */
    val onsetDelay: Double? = null,
) {
    init {
        require(beats.size >= 2) { "Hacen falta al menos dos pulsos" }
        require(beats.zipWithNext().all { (a, b) -> b > a }) { "Los pulsos deben ir en orden creciente" }
    }

    /** Index of the beat that opens the first bar. */
    val downbeatIndex: Int = beats.indices.minBy { abs(beats[it] - firstDownbeat) }

    /** Position in beats (the integer part is the beat index) of time [t]; outside the tracked beats the nearest beat length is extended. */
    fun beatAt(t: Double): Double {
        if (t <= beats.first()) return (t - beats.first()) / (beats[1] - beats[0])
        if (t >= beats.last()) return beats.lastIndex + (t - beats.last()) / (beats.last() - beats[beats.size - 2])
        var lo = 0
        var hi = beats.lastIndex
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (beats[mid] <= t) lo = mid else hi = mid
        }
        return lo + (t - beats[lo]) / (beats[hi] - beats[lo])
    }

    /** Inverse of [beatAt]. */
    fun timeAt(beat: Double): Double {
        if (beat <= 0.0) return beats.first() + beat * (beats[1] - beats[0])
        if (beat >= beats.lastIndex) return beats.last() + (beat - beats.lastIndex) * (beats.last() - beats[beats.size - 2])
        val i = floor(beat).toInt()
        return beats[i] + (beat - i) * (beats[i + 1] - beats[i])
    }

    /**
     * The beat position where the measure containing time [t] starts: bars are counted from the first bar line the
     * tracker found, backwards too, so a pick-up (anacrusis) falls at the end of a measure that starts earlier.
     */
    fun barStartBefore(t: Double): Double {
        val bar = beatsPerBar ?: return floor(beatAt(t))
        val relative = beatAt(t) - downbeatIndex
        return downbeatIndex + bar * floor(relative / bar)
    }

    companion object {
        /** Reads the `beats` object the service sends; null when it is absent or unusable. */
        fun fromJson(json: JsonObject?): BeatGrid? {
            json ?: return null
            return try {
                BeatGrid(
                    beats = (json["beats"] as JsonArray).map { it.jsonPrimitive.content.toDouble() },
                    beatsPerBar = json["beatsPerBar"]?.jsonPrimitive?.doubleOrNull?.roundToInt(),
                    firstDownbeat = json["firstDownbeat"]!!.jsonPrimitive.content.toDouble(),
                    bpm = json["bpm"]!!.jsonPrimitive.content.toDouble(),
                    steady = json["steady"]?.jsonPrimitive?.booleanOrNull ?: true,
                    onsetDelay = json["onsetDelay"]?.jsonPrimitive?.doubleOrNull,
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}
