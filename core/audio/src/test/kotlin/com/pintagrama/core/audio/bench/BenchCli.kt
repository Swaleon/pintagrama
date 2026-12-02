package com.pintagrama.core.audio.bench

import com.pintagrama.core.audio.ActivationModel
import com.pintagrama.core.audio.BasicPitch
import com.pintagrama.core.audio.BeatGrid
import com.pintagrama.core.audio.QuantizeOptions
import com.pintagrama.core.audio.Quantizer
import com.pintagrama.core.model.TICKS_PER_QUARTER
import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.ModelOutput
import com.pintagrama.core.audio.Resampler
import com.pintagrama.core.audio.SongTranscription
import com.pintagrama.core.audio.Stems
import com.pintagrama.core.audio.pipeline.GroupNotes
import com.pintagrama.core.audio.pipeline.MixConfig
import com.pintagrama.core.audio.pipeline.MixPipeline
import com.pintagrama.core.audio.pipeline.MixResult
import com.pintagrama.core.audio.pipeline.MixTranscriber
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.pintagrama.core.audio.Transcription
import com.pintagrama.core.audio.Wav
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs the app's real audio pipeline on files for tools/transcription-bench, so the bench measures exactly the code
 * that ships. The Basic Pitch network itself cannot run on a desktop JVM, so a Python worker (scripts/bp_worker.py)
 * executes the same .tflite file and this program talks to it through pipes.
 *
 * Arguments: `<python> <bp_worker.py> <model.tflite> (<mode> <input> <output>)...`
 *  - `mix <wav> <json>`: Basic Pitch on a whole mix (what "Audio a partitura" does with several notes).
 *  - `stems <dir> <json>`: the song pipeline on `vocals.wav`, `bass.wav`, `drums.wav` and `other.wav` of `<dir>`.
 *    The directory may also hold `drums_*.wav` pieces.
 *  - `engine <raw.json> <json>`: what the service returns for a whole-mix engine (`{"instruments": {"group": [[start,
 *    end, midi, velocity]...]}, "beats": {...}}`) through the app's mix pipeline: instrument mapping, drum lines,
 *    noise filter, onset delay and staff split. Next to `<json>` it writes `<json>.mv2h.txt` (the quantized score in the
 *    MV2H text format, with the beats of the recording) and `<json>.mv2h-fixed.txt` (the same notes quantized with no
 *    beat information: the 4/4 fixed-meter baseline).
 */
object BenchCli {
    @JvmStatic
    fun main(args: Array<String>) {
        // Modes that need no Basic Pitch worker: `tab <events> <costs|-> <out>` and `tab-tune <events> <out>`.
        if (args.firstOrNull() == "tab") return TabBench.run(File(args[1]), File(args[2]).takeIf { args[2] != "-" }, File(args[3]))
        if (args.firstOrNull() == "fuzz") return Fuzz.run(File(args[1]))
        if (args.firstOrNull() == "render") return SyntheticRender.run(File(args[1]), File(args[2]))
        if (args.firstOrNull() == "tab-tune") return TabBench.tune(File(args[1]), File(args[2]))
        require(args.size >= 3 && (args.size - 3) % 3 == 0) { "Uso: python worker modelo (modo entrada salida)..." }
        val process = ProcessBuilder(args[0], args[1], args[2]).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        val model = PipeModel(process)
        try {
            var i = 3
            while (i < args.size) {
                val (mode, input, output) = Triple(args[i], args[i + 1], args[i + 2])
                i += 3
                when (mode) {
                    "mix" -> writeJson(File(output), mapOf("mix" to mix(File(input), model)))
                    "stems" -> writeJson(File(output), stems(File(input), model))
                    "engine" -> writeJson(File(output), engine(File(input)))
                    "fusion" -> writeJson(File(output), fusion(input))
                    else -> error("Modo desconocido: $mode")
                }
                println("hecho $mode $input")
            }
        } finally {
            process.outputStream.close()
            process.destroy()
        }
    }

    private fun mix(file: File, model: ActivationModel): List<DetectedNote> {
        val wav = Wav.read(file.readBytes())
        val audio = Resampler.normalise(Resampler.resample(wav.samples, wav.sampleRate, BasicPitch.SAMPLE_RATE))
        return Transcription.polyphonic(audio, model)
    }

    private fun stems(dir: File, model: ActivationModel): Map<String, List<DetectedNote>> {
        val names = Stems.ALL + (dir.listFiles { f -> f.name.startsWith(Stems.DRUM_PIECE_PREFIX) && f.extension == "wav" }.orEmpty()
            .map { it.nameWithoutExtension }.sorted())
        val stems = names.associateWith { Wav.read(File(dir, "$it.wav").readBytes()) }
        return SongTranscription.transcribe(stems, model).groupBy { it.instrument.id.removeSuffix("-left") }
            .mapValues { (_, p) -> p.flatMap { it.notes }.sortedBy { it.startSec } }
    }

    /** What the service returned for a whole-mix engine, read back through the app's own mix pipeline. */
    private fun readEngine(raw: File): com.pintagrama.core.audio.pipeline.MixTranscription {
        val whole = Json.parseToJsonElement(raw.readText()).jsonObject
        // Experiment switch (system property): bench.onsetDelay=false leaves the notes where the engine put them.
        val keepDelay = System.getProperty("bench.onsetDelay") != "false"
        val groups = whole.getValue("instruments").jsonObject.map { (group, rows) ->
            GroupNotes(
                group,
                rows.jsonArray.map { r ->
                    val a = r.jsonArray
                    DetectedNote(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double, a[2].jsonPrimitive.double.toInt(), a[3].jsonPrimitive.double.toInt())
                },
            )
        }
        val replay = object : MixTranscriber {
            override fun transcribe(audio: Wav.Audio, onProgress: (Float, String) -> Unit) =
                MixResult(groups, BeatGrid.fromJson((whole["beats"] as? kotlinx.serialization.json.JsonObject)?.let { b -> if (keepDelay) b else kotlinx.serialization.json.JsonObject(b - "onsetDelay") }))
        }
        // Experiment switch: bench.mix=<file> replaces the shipped mix configuration (instrument mapping, thresholds).
        val config = System.getProperty("bench.mix")?.let { MixConfig.parse(File(it).readText()) } ?: MixConfig.default()
        return MixPipeline(config, replay).transcribe(Wav.Audio(FloatArray(0), 22050))
    }

    /**
     * `fusion`: the engine's notes completed with those found in separated stems. [spec] is
     * `<engine raw.json>@@<stems notes.json>@@<rules.json or empty for the shipped ones>`.
     */
    private fun fusion(spec: String): Map<String, List<DetectedNote>> {
        val (rawPath, stemsPath, rulesPath) = spec.split("@@").let { Triple(it[0], it[1], it.getOrElse(2) { "" }) }
        val primary = readEngine(File(rawPath)).parts
        val stems = Json.parseToJsonElement(File(stemsPath).readText()).jsonObject.map { (id, rows) ->
            val instrument = com.pintagrama.core.audio.pipeline.InstrumentCatalog.resolve(id)
            com.pintagrama.core.audio.StemNotes(
                instrument,
                rows.jsonArray.map { r ->
                    val a = r.jsonArray
                    DetectedNote(a[0].jsonPrimitive.double, a[1].jsonPrimitive.double, a[2].jsonPrimitive.double.toInt(), a[3].jsonPrimitive.double.toInt())
                },
                pitched = id != "drums",
            )
        }
        val rules = if (rulesPath.isBlank()) com.pintagrama.core.audio.pipeline.FusionRules.default()
        else com.pintagrama.core.audio.pipeline.FusionRules.parse(File(rulesPath).readText())
        val duration = (primary + stems).flatMap { it.notes }.maxOfOrNull { it.endSec } ?: 0.0
        val merged = com.pintagrama.core.audio.pipeline.HybridFusion.merge(primary, stems, rules, maxOf(duration, 60.0))
        return merged.groupBy { it.instrument.id.removeSuffix("-left") }
            .mapValues { (_, p) -> p.flatMap { it.notes }.sortedBy { it.startSec } }
    }

    private fun engine(raw: File): Map<String, List<DetectedNote>> {
        // Experiment switches (system properties): bench.tag renames the MV2H files, bench.joinGaps=false turns gap joining off.
        val tag = System.getProperty("bench.tag").orEmpty()
        val joinGaps = System.getProperty("bench.joinGaps") != "false"
        val result = readEngine(raw)
        writeMv2h(File(raw.path.removeSuffix(".json") + ".mv2h$tag.txt"), result.parts, QuantizeOptions(beats = result.beats, joinGaps = joinGaps))
        writeMv2h(File(raw.path.removeSuffix(".json") + ".mv2h-fixed$tag.txt"), result.parts, QuantizeOptions(joinGaps = joinGaps))
        // The bench scores note times, so the staff split (a writing choice) is undone by merging the hands back.
        return result.parts.groupBy { it.instrument.id.removeSuffix("-left") }
            .mapValues { (_, p) -> p.flatMap { it.notes }.sortedBy { it.startSec } }
    }

    /**
     * The quantized score as MV2H reads it: every note with its real onset and the times of the grid positions it was
     * written at, the tatums (sixteenths) and the metrical hierarchy. Times are in milliseconds of the recording.
     */
    private fun writeMv2h(file: File, parts: List<com.pintagrama.core.audio.StemNotes>, options: QuantizeOptions) {
        val score = Quantizer.fromStems(parts, options)
        val timing = Quantizer.timing(parts, options) ?: return file.writeText("")
        val cap = score.time.measureTicks
        val sb = StringBuilder()
        fun ms(tick: Int) = Math.round(timing.secondsOfTick(tick) * 1000).toInt()
        score.parts.forEachIndexed { voice, part ->
            var tick = 0
            val open = HashMap<Int, Int>()                       // pitch -> index of the line to extend while tied
            val lines = ArrayList<IntArray>()                    // pitch, onset tick, offset tick
            part.measures.forEachIndexed { m, measure ->
                var pos = m * cap
                for (e in com.pintagrama.core.music.Timeline.events(measure, cap)) {
                    for (h in e.notes) {
                        val i = open[h.midi]
                        if (i != null) {
                            lines[i][2] = pos + e.ticks
                        } else {
                            lines += intArrayOf(h.midi, pos, pos + e.ticks)
                            open[h.midi] = lines.lastIndex
                        }
                        if (!h.tieToNext) open.remove(h.midi)
                    }
                    if (e.notes.isEmpty()) open.clear()
                    pos += e.ticks
                }
                tick = pos
            }
            for (l in lines) sb.append("Note ").append(l[0]).append(' ').append(ms(l[1])).append(' ').append(ms(l[1])).append(' ').append(ms(l[2])).append(' ').append(voice).append('\n')
        }
        // The recording starts at time 0; a first measure that began earlier (a pick-up) is entered as an anacrusis.
        val tatum = TICKS_PER_QUARTER / 4
        val total = score.measureCount * cap
        var first = 0
        while (ms(first) < 0) first += tatum
        val firstBar = (first + cap - 1) / cap * cap
        var t = first
        while (t <= total) { sb.append("Tatum ").append(ms(t)).append('\n'); t += tatum }
        sb.append("Hierarchy ").append(score.time.beats).append(",2 2 a=").append((firstBar - first) / tatum).append(' ').append(ms(first)).append('\n')
        file.writeText(sb.toString())
    }

    private fun writeJson(file: File, groups: Map<String, List<DetectedNote>>) {
        val sb = StringBuilder("{")
        groups.entries.forEachIndexed { gi, (name, notes) ->
            if (gi > 0) sb.append(',')
            sb.append('"').append(name).append("\":[")
            notes.forEachIndexed { ni, n ->
                if (ni > 0) sb.append(',')
                sb.append('[').append(n.startSec).append(',').append(n.endSec).append(',').append(n.midi).append(',').append(n.velocity).append(']')
            }
            sb.append(']')
        }
        file.writeText(sb.append('}').toString())
    }

    /** One window out, two activation maps back: little-endian float32, note then onset, frames x pitches each. */
    private class PipeModel(process: Process) : ActivationModel {
        private val out = process.outputStream
        private val input = DataInputStream(process.inputStream.buffered())
        private val frames = BasicPitch.FRAMES_PER_WINDOW
        private val pitches = BasicPitch.N_PITCHES

        override fun run(window: FloatArray): ModelOutput {
            val buf = ByteBuffer.allocate(window.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            window.forEach { buf.putFloat(it) }
            out.write(buf.array())
            out.flush()
            val raw = ByteArray(2 * frames * pitches * 4)
            input.readFully(raw)
            val fb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            fun map() = Array(frames) { FloatArray(pitches).also { row -> fb.get(row) } }
            val note = map()
            val onset = map()
            return ModelOutput(note, onset)
        }
    }
}
