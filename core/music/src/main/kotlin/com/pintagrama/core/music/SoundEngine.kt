package com.pintagrama.core.music

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Turns a [PlayPlan] into mono 16-bit PCM. */
interface SoundEngine {
    val sampleRate: Int

    /** [programs] gives the General MIDI program of each part, in part order. */
    fun render(plan: PlayPlan, programs: List<Int>, tuningHz: Double): ShortArray

    /** A single short note, used as feedback while writing. */
    fun renderNote(program: Int, midi: Int, durationSec: Double, velocity: Int, tuningHz: Double): ShortArray {
        val note = PlayNote(0, midi, 0.0, durationSec, velocity, 0, 0)
        val plan = PlayPlan(listOf(note), emptyList(), listOf(0), durationSec)
        return render(plan, listOf(program), tuningHz)
    }
}

/** Scales the mix so its loudest point sits at 80 % of full scale, whatever the instruments' own levels. */
internal fun toPcm(mix: FloatArray): ShortArray {
    var peak = 0f
    for (v in mix) peak = max(peak, abs(v))
    val gain = if (peak > 1e-6f) 0.8f / peak else 0f
    return ShortArray(mix.size) { (mix[it] * gain * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }
}

/** Frequency of [midi] when A4 is tuned to [tuningHz]. */
fun frequency(midi: Int, tuningHz: Double): Double = tuningHz * 2.0.pow((midi - 69) / 12.0)

/** Sample-based playback of a General MIDI SoundFont. */
class SoundFontEngine(private val font: SoundFont, override val sampleRate: Int = 32000) : SoundEngine {

    override fun render(plan: PlayPlan, programs: List<Int>, tuningHz: Double): ShortArray {
        val tail = 1.5
        val frames = ((plan.totalSeconds + tail) * sampleRate).toInt().coerceAtLeast(1)
        val mix = FloatArray(frames)
        val tuningCents = 1200.0 * log2(tuningHz / 440.0)
        for (n in plan.notes) {
            val program = programs.getOrElse(n.part) { 0 }
            addNote(mix, font, program, n, tuningCents)
        }
        return toPcm(mix)
    }

    private fun addNote(mix: FloatArray, font: SoundFont, program: Int, n: PlayNote, tuningCents: Double) {
        val velocityGain = (n.velocity / 127.0).pow(1.5).toFloat()
        val offset = (n.startSec * sampleRate).toInt()
        // On a drum staff each written note is a drum; a drum rings out whatever the written length.
        val drums = program >= SoundFont.PERCUSSION
        val key = if (drums) DrumKit.gmKey(n.midi) else n.midi
        val held = if (drums) max(n.durationSec, 1.6) else n.durationSec
        for (r in font.regions(program, key, n.velocity)) {
            val cents = (key - r.rootKey) * r.scale + r.coarse * 100 + r.fine + r.sample.correction + tuningCents
            val step = 2.0.pow(cents / 1200.0) * r.sample.rate / sampleRate
            val gain = velocityGain * 10.0.pow(-r.attenuationCb / 200.0).toFloat() * 0.5f
            val sustain = 10.0.pow(-r.sustainCb / 200.0)
            val total = ((held + r.releaseSec) * sampleRate).toInt()
            val loopLen = r.loopEnd - r.loopStart
            val canLoop = r.loop && loopLen > 8
            var pos = r.start.toDouble()
            var offLevel = -1.0
            for (i in 0 until total) {
                val out = offset + i
                if (out >= mix.size) break
                val t = i.toDouble() / sampleRate
                if (canLoop) {
                    if (pos >= r.loopEnd) pos -= loopLen * floor((pos - r.loopStart) / loopLen)
                } else if (pos >= r.end - 1) break
                val idx = pos.toInt()
                val frac = (pos - idx).toFloat()
                val s0 = font.samples[idx].toInt()
                val s1 = font.samples[min(idx + 1, font.samples.size - 1)].toInt()
                val sample = (s0 + (s1 - s0) * frac) / 32768f

                val level: Double = when {
                    t < r.attackSec -> t / r.attackSec
                    t < r.attackSec + r.holdSec -> 1.0
                    t < r.attackSec + r.holdSec + r.decaySec ->
                        10.0.pow(-(r.sustainCb * (t - r.attackSec - r.holdSec) / r.decaySec) / 200.0)
                    else -> sustain
                }
                val env = if (t < held) {
                    level
                } else {
                    if (offLevel < 0) offLevel = level
                    offLevel * 10.0.pow(-3.0 * (t - held) / r.releaseSec)
                }
                mix[out] += sample * (env * gain).toFloat()
                pos += step
            }
        }
    }
}

/** Fallback when no SoundFont is available: a triangle wave with a quiet octave sine and a plucked envelope. */
class BasicEngine(override val sampleRate: Int = 22050) : SoundEngine {
    private val attack = 0.012
    private val peak = 0.26
    private val floorLevel = 0.0008
    private val octaveGain = 0.18

    override fun render(plan: PlayPlan, programs: List<Int>, tuningHz: Double): ShortArray {
        val frames = ((plan.totalSeconds + 0.35) * sampleRate).toInt().coerceAtLeast(1)
        val mix = FloatArray(frames)
        for (n in plan.notes) {
            if (programs.getOrElse(n.part) { 0 } >= SoundFont.PERCUSSION) addHit(mix, n) else addNote(mix, n, tuningHz)
        }
        return toPcm(mix)
    }

    /** Without a SoundFont a drum is a short burst of noise, higher for the lighter drums. */
    private fun addHit(mix: FloatArray, n: PlayNote) {
        val key = DrumKit.gmKey(n.midi)
        val start = (n.startSec * sampleRate).toInt()
        val length = (0.18 * sampleRate).toInt()
        val bright = ((key - 35) / 46.0).coerceIn(0.0, 1.0)
        var state = key * 7919L
        var low = 0.0
        for (i in 0 until length) {
            val idx = start + i
            if (idx >= mix.size) break
            state = (state * 6364136223846793005L + 1442695040888963407L)
            val noise = ((state shr 33).toInt() / 1073741824.0) - 1.0
            low += (noise - low) * (0.05 + 0.9 * bright)
            val env = exp(-i.toDouble() / (sampleRate * (0.09 - 0.05 * bright)))
            mix[idx] += (low * env * n.velocity / 127.0 * 0.5).toFloat()
        }
    }

    private fun addNote(mix: FloatArray, n: PlayNote, tuningHz: Double) {
        val decay = max(0.12, n.durationSec * 0.96)
        val length = max(0.15, n.durationSec * 0.96) + 0.05
        val start = (n.startSec * sampleRate).toInt()
        val count = (length * sampleRate).toInt()
        val f = frequency(n.midi, tuningHz)
        val k = ln(floorLevel / peak) / (decay - attack)
        val amp = n.velocity / 100.0
        for (i in 0 until count) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / sampleRate
            val env = when {
                t < attack -> peak * t / attack
                t < decay -> peak * exp(k * (t - attack))
                else -> 0.0
            }
            val p = f * t
            val tri = 4.0 * abs(p - floor(p + 0.5)) - 1.0
            val oct = sin(2.0 * Math.PI * 2.0 * p)
            mix[idx] += ((tri + octaveGain * oct) * env * amp).toFloat()
        }
    }
}
