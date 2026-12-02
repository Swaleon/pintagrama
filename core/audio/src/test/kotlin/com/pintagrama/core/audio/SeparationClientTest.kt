package com.pintagrama.core.audio

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Talks to a small stand-in for the separation service, built on the JDK's own HTTP server. */
class SeparationClientTest {
    private val token = "clave"
    private var server: HttpServer? = null
    private val received = ArrayList<String>()
    private var uploadedBytes = 0
    private var polls = 0
    private var query: String? = null
    private var withPieces = false
    private var healthExtra = ""

    @AfterTest
    fun stop() {
        server?.stop(0)
    }

    private fun zipOfStems(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            Stems.ALL.forEachIndexed { i, name ->
                z.putNextEntry(ZipEntry("$name.wav"))
                z.write(Wav.write(FloatArray(220) { (i + 1) * 0.1f }, 22050))
                z.closeEntry()
            }
            if (withPieces) for (piece in listOf("drums_kick", "drums_snare")) {
                z.putNextEntry(ZipEntry("$piece.wav"))
                z.write(Wav.write(FloatArray(220) { 0.05f }, 22050))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun reply(ex: HttpExchange, code: Int, body: ByteArray, type: String = "application/json") {
        ex.responseHeaders.add("Content-Type", type)
        ex.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
        ex.close()
    }

    /** A server that behaves like the real one; [finalState] is what the job ends as. */
    private fun start(finalState: String = "done", version: Int = 1, pollsBeforeDone: Int = 2): SeparationClient {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/health") { ex ->
            reply(ex, 200, """{"ok":true,"version":$version,"separator":"fake","device":"cpu"$healthExtra}""".toByteArray())
        }
        s.createContext("/jobs") { ex ->
            received += "${ex.requestMethod} ${ex.requestURI.path}"
            if (ex.requestHeaders.getFirst("X-Token") != token) return@createContext reply(ex, 401, """{"detail":"no"}""".toByteArray())
            val path = ex.requestURI.path
            when {
                ex.requestMethod == "POST" && path == "/jobs" -> {
                    query = ex.requestURI.rawQuery
                    uploadedBytes = ex.requestBody.readBytes().size
                    reply(ex, 200, """{"id":"abc123"}""".toByteArray())
                }
                ex.requestMethod == "GET" && path == "/jobs/abc123" -> {
                    polls++
                    val state = if (polls > pollsBeforeDone) finalState else "running"
                    val message = if (state == "error") "No se pudo separar: sin memoria" else "Separando…"
                    reply(ex, 200, """{"id":"abc123","status":"$state","progress":${minOf(0.4 * polls, 1.0)},"message":"$message"}""".toByteArray())
                }
                ex.requestMethod == "GET" && path == "/jobs/abc123/stems" -> reply(ex, 200, zipOfStems(), "application/zip")
                ex.requestMethod == "GET" && path == "/jobs/abc123/notes" ->
                    reply(
                        ex, 200,
                        """{"instruments":{"electric_bass":[[0.5,1.0,40,90],[1.0,1.5,43,90]],"drums":[[0.0,0.1,36,90]]},
                            "beats":{"bpm":120.0,"beatsPerBar":3,"firstDownbeat":0.5,"beats":[0.0,0.5,1.0,1.5,2.0],"steady":true,"onsetDelay":0.03}}""".toByteArray(),
                    )
                ex.requestMethod == "DELETE" -> reply(ex, 200, """{"deleted":true}""".toByteArray())
                else -> reply(ex, 404, ByteArray(0))
            }
        }
        s.start()
        server = s
        return SeparationClient("127.0.0.1:${s.address.port}", token)
    }

    @Test
    fun healthDescribesTheService() {
        val h = start().health()
        assertEquals("fake", h.separator)
        assertEquals("cpu", h.device)
    }

    @Test
    fun healthListsModelsAndDrumPiecesWhenTheServiceHasThem() {
        healthExtra = ""","models":["htdemucs","roformer-4stem"],"drumPieces":true"""
        val h = start().health()
        assertEquals(listOf("htdemucs", "roformer-4stem"), h.models)
        assertTrue(h.drumPieces)
        healthExtra = ""
        val old = start().health()
        assertTrue(old.models.isEmpty() && !old.drumPieces)
    }

    @Test
    fun theModelAndDrumPiecesAreRequestedInTheUploadAndPiecesComeBack() {
        withPieces = true
        val stems = start().separate(Wav.write(FloatArray(4410), 44100), model = "roformer-4stem", drumPieces = true, pollMillis = 5)
        assertEquals("model=roformer-4stem&drumPieces=1", query)
        assertEquals(Stems.ALL + listOf("drums_kick", "drums_snare"), stems.keys.toList())
    }

    @Test
    fun aWholeMixIsSentToAnEngineAndTheNotesOfEachInstrumentComeBack() {
        healthExtra = ""","engines":["muscriptor-small"]"""
        val client = start()
        assertEquals(listOf("muscriptor-small"), client.health().engines)
        val found = client.transcribe(Wav.write(FloatArray(4410), 44100), "muscriptor-small", pollMillis = 5)
        assertEquals("engine=muscriptor-small", query)
        assertEquals(listOf("electric_bass", "drums"), found.instruments.map { it.instrument })
        assertEquals(listOf(40, 43), found.instruments[0].notes.map { it.midi })
        assertEquals(0.5, found.instruments[0].notes[0].startSec, 1e-9)
        assertEquals(36, found.instruments[1].notes.single().midi)
        val beats = found.beats!!
        assertEquals(3, beats.beatsPerBar)
        assertEquals(5, beats.beats.size)
        assertEquals(0.03, beats.onsetDelay!!, 1e-9)
    }

    @Test
    fun withoutOptionsTheUploadHasNoQuery() {
        start().separate(Wav.write(FloatArray(4410), 44100), pollMillis = 5)
        assertEquals(null, query)
    }

    @Test
    fun aDifferentProtocolVersionIsRefused() {
        val e = assertFailsWith<SeparationException> { start(version = 7).health() }
        assertTrue("versión" in e.message!!)
    }

    @Test
    fun aSongIsUploadedPolledAndDownloaded() {
        val client = start()
        val progress = ArrayList<Float>()
        val stems = client.separate(Wav.write(FloatArray(44100), 44100), pollMillis = 5) { p, _ -> progress += p }
        assertEquals(Stems.ALL, stems.keys.toList())
        assertEquals(0.4f, stems.getValue("other").samples[0], 0.001f)
        assertEquals(44 + 88200, uploadedBytes)
        assertTrue(progress.zipWithNext().all { (a, b) -> b >= a - 1e-6f }, "progreso: $progress")
        assertTrue(progress.last() >= 0.9f)
        // The job is cleaned up on the server at the end.
        assertEquals("DELETE /jobs/abc123", received.last())
    }

    @Test
    fun aWrongKeyGivesAMessageThatSaysWhatToDo() {
        val s = start()
        val wrong = SeparationClient("127.0.0.1:${server!!.address.port}", "mala")
        val e = assertFailsWith<SeparationException> { wrong.separate(Wav.write(FloatArray(100), 44100), pollMillis = 5) }
        assertTrue("clave" in e.message!!.lowercase())
        s.health()
    }

    @Test
    fun aFailureOnTheComputerIsPassedOnToThePerson() {
        val e = assertFailsWith<SeparationException> {
            start(finalState = "error").separate(Wav.write(FloatArray(100), 44100), pollMillis = 5)
        }
        assertTrue("sin memoria" in e.message!!)
        assertEquals("DELETE /jobs/abc123", received.last())
    }

    @Test
    fun cancellingStopsWaitingAndCleansUp() {
        var polled = 0
        val e = assertFailsWith<SeparationException> {
            start(pollsBeforeDone = 1000).separate(Wav.write(FloatArray(100), 44100), pollMillis = 5, isCancelled = { ++polled > 3 })
        }
        assertEquals("Cancelado", e.message)
        assertEquals("DELETE /jobs/abc123", received.last())
    }

    @Test
    fun anUnreachableComputerIsExplainedInPlainWords() {
        val dead = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = dead.address.port
        dead.stop(0)
        val e = assertFailsWith<SeparationException> { SeparationClient("127.0.0.1:$port", token).health() }
        assertTrue("conectar" in e.message!! || "responde" in e.message!!, e.message)
    }

    @Test
    fun addressesAreAcceptedInTheWaysPeopleWriteThem() {
        assertEquals("http://192.168.1.20:8765", SeparationClient.normalise("192.168.1.20"))
        assertEquals("http://192.168.1.20:9000", SeparationClient.normalise(" 192.168.1.20:9000/ "))
        assertEquals("http://mi-pc.local:8765", SeparationClient.normalise("http://mi-pc.local"))
        assertEquals("https://x.org:443", SeparationClient.normalise("https://x.org:443/"))
        assertFailsWith<IllegalArgumentException> { SeparationClient.normalise("   ") }
    }
}
