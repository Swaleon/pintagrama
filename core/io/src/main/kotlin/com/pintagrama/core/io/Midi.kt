package com.pintagrama.core.io

import com.pintagrama.core.model.Score
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.music.Playback
import java.io.ByteArrayOutputStream
import kotlin.math.log2
import kotlin.math.roundToInt

/**
 * Standard MIDI File (format 1) exporter: a conductor track plus one track per staff, each on its own
 * channel with its General MIDI program. Repeats and jumps are played out, as in a performance.
 */
object Midi {
    private const val PPQ = TICKS_PER_QUARTER

    private class TrackEvent(val tick: Int, val order: Int, val bytes: ByteArray)

    fun export(score: Score): ByteArray {
        val plan = Playback.plan(score)
        val tracks = mutableListOf<ByteArray>()

        // Conductor track.
        val conductor = mutableListOf<TrackEvent>()
        conductor += TrackEvent(0, 0, meta(0x03, score.title.toByteArray(Charsets.UTF_8)))
        val denomExp = Integer.numberOfTrailingZeros(score.time.beatType)
        conductor += TrackEvent(0, 1, meta(0x58, byteArrayOf(score.time.beats.toByte(), denomExp.toByte(), 24, 8)))
        conductor += TrackEvent(0, 1, meta(0x59, byteArrayOf(score.fifths.toByte(), 0)))
        plan.tempoChanges.ifEmpty { listOf(com.pintagrama.core.music.TempoChange(0, score.tempo)) }.forEach { t ->
            val mpq = 60_000_000 / t.bpm.coerceIn(20, 400)
            conductor += TrackEvent(t.tick, 1, meta(0x51, byteArrayOf((mpq shr 16).toByte(), (mpq shr 8).toByte(), mpq.toByte())))
        }
        tracks += buildTrack(conductor)

        val cents = 1200.0 * log2(score.tuningHz / 440.0)
        val bend = (8192 + cents / 200.0 * 8192).roundToInt().coerceIn(0, 16383)

        score.parts.forEachIndexed { pi, part ->
            val drums = part.program >= com.pintagrama.core.music.SoundFont.PERCUSSION
            // Drums go on channel 10 (index 9) of the General MIDI map, which every player treats as a drum kit.
            val channel = if (drums) 9 else (if (pi >= 9) pi + 1 else pi).coerceAtMost(15).let { if (it == 9) 10 else it }
            val events = mutableListOf<TrackEvent>()
            events += TrackEvent(0, 0, meta(0x03, part.name.toByteArray(Charsets.UTF_8)))
            if (!drums) events += TrackEvent(0, 1, byteArrayOf((0xC0 or channel).toByte(), part.program.coerceIn(0, 127).toByte()))
            events += TrackEvent(0, 1, byteArrayOf((0xB0 or channel).toByte(), 7, part.volume.coerceIn(0, 127).toByte()))
            if (cents != 0.0 && kotlin.math.abs(cents) > 0.5) {
                events += TrackEvent(0, 1, byteArrayOf((0xE0 or channel).toByte(), (bend and 0x7F).toByte(), (bend shr 7).toByte()))
            }
            plan.notes.filter { it.part == pi }.forEach { n ->
                val key = (if (drums) com.pintagrama.core.music.DrumKit.gmKey(n.midi) else n.midi).coerceIn(0, 127).toByte()
                val end = n.startTick + maxOf(1, n.durationTicks)
                events += TrackEvent(n.startTick, 3, byteArrayOf((0x90 or channel).toByte(), key, n.velocity.coerceIn(1, 127).toByte()))
                events += TrackEvent(end, 2, byteArrayOf((0x80 or channel).toByte(), key, 0))
            }
            tracks += buildTrack(events)
        }

        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray(Charsets.US_ASCII))
        writeInt(out, 6)
        writeShort(out, 1)
        writeShort(out, tracks.size)
        writeShort(out, PPQ)
        tracks.forEach { t ->
            out.write("MTrk".toByteArray(Charsets.US_ASCII))
            writeInt(out, t.size)
            out.write(t)
        }
        return out.toByteArray()
    }

    private fun meta(type: Int, data: ByteArray): ByteArray {
        val b = ByteArrayOutputStream()
        b.write(0xFF)
        b.write(type)
        writeVarLen(b, data.size)
        b.write(data)
        return b.toByteArray()
    }

    /** Sorts by time (note-offs before note-ons at the same tick) and writes delta times plus end of track. */
    private fun buildTrack(events: List<TrackEvent>): ByteArray {
        val track = ByteArrayOutputStream()
        var last = 0
        events.sortedWith(compareBy({ it.tick }, { it.order })).forEach { e ->
            writeVarLen(track, e.tick - last)
            last = e.tick
            track.write(e.bytes)
        }
        writeVarLen(track, 0)
        track.write(byteArrayOf(0xFF.toByte(), 0x2F, 0x00))
        return track.toByteArray()
    }

    internal fun writeVarLen(out: ByteArrayOutputStream, value: Int) {
        var v = value
        var buffer = v and 0x7F
        while (true) {
            v = v ushr 7
            if (v == 0) break
            buffer = (buffer shl 8) or ((v and 0x7F) or 0x80)
        }
        while (true) {
            out.write(buffer and 0xFF)
            if (buffer and 0x80 != 0) buffer = buffer ushr 8 else break
        }
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(v ushr 24); out.write(v ushr 16); out.write(v ushr 8); out.write(v)
    }

    private fun writeShort(out: ByteArrayOutputStream, v: Int) {
        out.write(v ushr 8); out.write(v)
    }
}
