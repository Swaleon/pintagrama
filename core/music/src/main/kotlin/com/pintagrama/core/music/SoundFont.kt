package com.pintagrama.core.music

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Minimal SoundFont 2 reader: presets, instruments, key/velocity zones, sample loops and the
 * volume envelope, which is what a General MIDI bank needs for plain melodic playback.
 * Modulators, filters, effects and stereo panning are ignored (output is mono).
 */
class SoundFont private constructor(
    val samples: ShortArray,
    private val presets: List<Preset>,
) {
    class Sample(
        val start: Int, val end: Int, val loopStart: Int, val loopEnd: Int,
        val rate: Int, val rootKey: Int, val correction: Int,
    )

    class Region(
        val keyLo: Int, val keyHi: Int, val velLo: Int, val velHi: Int,
        val sample: Sample,
        val rootKey: Int,
        val coarse: Int, val fine: Int, val scale: Int,
        val loop: Boolean,
        val attenuationCb: Int,
        val attackSec: Double, val holdSec: Double, val decaySec: Double,
        val sustainCb: Int, val releaseSec: Double,
        val start: Int, val end: Int, val loopStart: Int, val loopEnd: Int,
    )

    class Preset(val bank: Int, val program: Int, val name: String, val regions: List<Region>)

    val presetNames: List<String> get() = presets.map { it.name }

    /**
     * Regions that sound for [midi] at [velocity] for [program]: a General MIDI melodic program (0..127, bank 0) or, from
     * [PERCUSSION], a drum kit (bank 128, kit number = program - 128) where each key is a different drum. Falls back to the
     * first program or kit.
     */
    fun regions(program: Int, midi: Int, velocity: Int): List<Region> {
        val preset = presetOf(program) ?: return emptyList()
        return preset.regions.filter { midi in it.keyLo..it.keyHi && velocity in it.velLo..it.velHi }
    }

    private fun presetOf(program: Int): Preset? {
        val drums = program >= PERCUSSION
        val bank = if (drums) 128 else 0
        val number = if (drums) program - PERCUSSION else program
        return presets.firstOrNull { it.bank == bank && it.program == number }
            ?: presets.firstOrNull { it.bank == bank && it.program == 0 }
    }

    fun hasProgram(program: Int): Boolean {
        val drums = program >= PERCUSSION
        return presets.any { it.bank == (if (drums) 128 else 0) && it.program == (if (drums) program - PERCUSSION else program) }
    }

    companion object {
        /** Program number of the General MIDI drum kit: 128 is the standard kit, 129 the next one, and so on. */
        const val PERCUSSION = 128

        private const val GEN_START_OFS = 0
        private const val GEN_END_OFS = 1
        private const val GEN_STARTLOOP_OFS = 2
        private const val GEN_ENDLOOP_OFS = 3
        private const val GEN_START_COARSE = 4
        private const val GEN_END_COARSE = 12
        private const val GEN_STARTLOOP_COARSE = 45
        private const val GEN_ENDLOOP_COARSE = 50
        private const val GEN_ATTACK = 34
        private const val GEN_HOLD = 35
        private const val GEN_DECAY = 36
        private const val GEN_SUSTAIN = 37
        private const val GEN_RELEASE = 38
        private const val GEN_INSTRUMENT = 41
        private const val GEN_KEYRANGE = 43
        private const val GEN_VELRANGE = 44
        private const val GEN_ATTENUATION = 48
        private const val GEN_COARSE_TUNE = 51
        private const val GEN_FINE_TUNE = 52
        private const val GEN_SAMPLE_ID = 53
        private const val GEN_SAMPLE_MODES = 54
        private const val GEN_SCALE_TUNING = 56
        private const val GEN_ROOT_KEY = 58

        private class Gen(val oper: Int, val raw: Int)

        private fun signed(raw: Int) = raw.toShort().toInt()

        /** Parses a .sf2 file. Throws [IllegalArgumentException] if the data is not a valid SoundFont 2. */
        fun parse(bytes: ByteArray): SoundFont {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bytes.size > 12 && tag(buf, 0) == "RIFF" && tag(buf, 8) == "sfbk") { "No es un SoundFont 2" }

            var smplOffset = -1
            var smplSize = 0
            val pdta = HashMap<String, Pair<Int, Int>>()

            var pos = 12
            while (pos + 8 <= bytes.size) {
                val id = tag(buf, pos)
                val size = buf.getInt(pos + 4)
                val body = pos + 8
                if (id == "LIST") {
                    val type = tag(buf, body)
                    var p = body + 4
                    val end = body + size
                    while (p + 8 <= end && p + 8 <= bytes.size) {
                        val sid = tag(buf, p)
                        val ssize = buf.getInt(p + 4)
                        if (type == "sdta" && sid == "smpl") { smplOffset = p + 8; smplSize = ssize }
                        if (type == "pdta") pdta[sid] = (p + 8) to ssize
                        p += 8 + ssize + (ssize and 1)
                    }
                }
                pos = body + size + (size and 1)
            }
            require(smplOffset >= 0) { "El SoundFont no contiene muestras" }
            for (k in listOf("phdr", "pbag", "pgen", "inst", "ibag", "igen", "shdr")) {
                require(pdta.containsKey(k)) { "SoundFont incompleto: falta $k" }
            }

            val samples = ShortArray(smplSize / 2)
            buf.position(smplOffset)
            buf.asShortBuffer().get(samples)

            fun records(name: String, recSize: Int) = (pdta.getValue(name).second / recSize)
            fun at(name: String, index: Int, recSize: Int) = pdta.getValue(name).first + index * recSize

            // Samples
            val sampleCount = records("shdr", 46) - 1
            val sampleList = (0 until sampleCount).map { i ->
                val o = at("shdr", i, 46)
                val start = buf.getInt(o + 20)
                val end = buf.getInt(o + 24)
                val type = buf.getShort(o + 44).toInt() and 0xFFFF
                Sample(
                    start = start, end = end,
                    loopStart = buf.getInt(o + 28), loopEnd = buf.getInt(o + 32),
                    rate = buf.getInt(o + 36),
                    rootKey = buf.get(o + 40).toInt() and 0xFF,
                    correction = buf.get(o + 41).toInt(),
                ).takeUnless { type and 0x8000 != 0 }
            }

            fun gens(listName: String, bagName: String, bagIndex: Int): List<Gen> {
                val from = buf.getShort(at(bagName, bagIndex, 4)).toInt() and 0xFFFF
                val to = buf.getShort(at(bagName, bagIndex + 1, 4)).toInt() and 0xFFFF
                return (from until to).map { g ->
                    val o = at(listName, g, 4)
                    Gen(buf.getShort(o).toInt() and 0xFFFF, buf.getShort(o + 2).toInt() and 0xFFFF)
                }
            }

            /** Zones of an instrument or preset: global generators merged into every local zone. */
            fun zones(headerName: String, headerSize: Int, bagField: Int, index: Int, bagName: String, genName: String, terminal: Int): List<Map<Int, Int>> {
                val b0 = buf.getShort(at(headerName, index, headerSize) + bagField).toInt() and 0xFFFF
                val b1 = buf.getShort(at(headerName, index + 1, headerSize) + bagField).toInt() and 0xFFFF
                var global: Map<Int, Int> = emptyMap()
                val out = mutableListOf<Map<Int, Int>>()
                for (b in b0 until b1) {
                    val g = gens(genName, bagName, b)
                    val map = HashMap<Int, Int>()
                    g.forEach { map[it.oper] = it.raw }
                    if (map.containsKey(terminal)) out += (global + map)
                    else if (b == b0) global = map
                }
                return out
            }

            fun envSec(tc: Int): Double = 2.0.pow(tc / 1200.0)

            val instCount = records("inst", 22) - 1
            val instRegions: List<List<Map<Int, Int>>> = (0 until instCount).map { i ->
                zones("inst", 22, 20, i, "ibag", "igen", GEN_SAMPLE_ID)
            }

            val presetCount = records("phdr", 38) - 1
            val presets = (0 until presetCount).map { pi ->
                val ho = at("phdr", pi, 38)
                val name = String(bytes, ho, 20, Charsets.US_ASCII).trimEnd('\u0000', ' ')
                val program = buf.getShort(ho + 20).toInt() and 0xFFFF
                val bank = buf.getShort(ho + 22).toInt() and 0xFFFF
                val regions = mutableListOf<Region>()
                for (pz in zones("phdr", 38, 24, pi, "pbag", "pgen", GEN_INSTRUMENT)) {
                    val inst = pz[GEN_INSTRUMENT] ?: continue
                    if (inst !in instRegions.indices) continue
                    for (iz in instRegions[inst]) {
                        val sampleId = iz[GEN_SAMPLE_ID] ?: continue
                        val sample = sampleList.getOrNull(sampleId) ?: continue

                        fun sum(op: Int, default: Int) = (iz[op]?.let(::signed) ?: default) + (pz[op]?.let(::signed) ?: 0)
                        fun range(op: Int): Pair<Int, Int> {
                            val a = iz[op]?.let { (it and 0xFF) to ((it shr 8) and 0xFF) } ?: (0 to 127)
                            val b = pz[op]?.let { (it and 0xFF) to ((it shr 8) and 0xFF) } ?: (0 to 127)
                            return maxOf(a.first, b.first) to minOf(a.second, b.second)
                        }
                        val (kLo, kHi) = range(GEN_KEYRANGE)
                        val (vLo, vHi) = range(GEN_VELRANGE)
                        if (kLo > kHi || vLo > vHi) continue

                        val startOfs = sum(GEN_START_OFS, 0) + sum(GEN_START_COARSE, 0) * 32768
                        val endOfs = sum(GEN_END_OFS, 0) + sum(GEN_END_COARSE, 0) * 32768
                        val loopStartOfs = sum(GEN_STARTLOOP_OFS, 0) + sum(GEN_STARTLOOP_COARSE, 0) * 32768
                        val loopEndOfs = sum(GEN_ENDLOOP_OFS, 0) + sum(GEN_ENDLOOP_COARSE, 0) * 32768
                        val root = iz[GEN_ROOT_KEY]?.let(::signed)?.takeIf { it in 0..127 } ?: sample.rootKey
                        val mode = (iz[GEN_SAMPLE_MODES] ?: 0) and 3

                        regions += Region(
                            keyLo = kLo, keyHi = kHi, velLo = vLo, velHi = vHi,
                            sample = sample, rootKey = root,
                            coarse = sum(GEN_COARSE_TUNE, 0), fine = sum(GEN_FINE_TUNE, 0),
                            scale = sum(GEN_SCALE_TUNING, 100),
                            loop = mode == 1 || mode == 3,
                            attenuationCb = sum(GEN_ATTENUATION, 0).coerceIn(0, 960),
                            attackSec = envSec(sum(GEN_ATTACK, -12000)).coerceIn(0.002, 10.0),
                            holdSec = envSec(sum(GEN_HOLD, -12000)).coerceIn(0.0, 10.0),
                            decaySec = envSec(sum(GEN_DECAY, -12000)).coerceIn(0.002, 20.0),
                            sustainCb = sum(GEN_SUSTAIN, 0).coerceIn(0, 1000),
                            releaseSec = envSec(sum(GEN_RELEASE, -12000)).coerceIn(0.03, 3.0),
                            start = (sample.start + startOfs).coerceIn(0, samples.size - 1),
                            end = (sample.end + endOfs).coerceIn(1, samples.size),
                            loopStart = (sample.loopStart + loopStartOfs).coerceIn(0, samples.size - 1),
                            loopEnd = (sample.loopEnd + loopEndOfs).coerceIn(1, samples.size),
                        )
                    }
                }
                Preset(bank, program, name, regions)
            }
            return SoundFont(samples, presets)
        }

        private fun tag(buf: ByteBuffer, offset: Int): String =
            String(ByteArray(4) { buf.get(offset + it) }, Charsets.US_ASCII)
    }
}
