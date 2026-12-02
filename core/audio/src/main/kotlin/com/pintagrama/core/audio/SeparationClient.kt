package com.pintagrama.core.audio

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

/** The separation service could not be reached, refused the key, or failed; [message] is ready to show to the person. */
class SeparationException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Client of the separation service that runs on the user's own computer (see tools/separation-server).
 * Protocol: POST the WAV to /jobs, poll /jobs/{id}, download /jobs/{id}/stems, then delete the job.
 */
class SeparationClient(address: String, private val token: String) {
    private val base: String = normalise(address)

    /** [models] and [drumPieces] are empty / false for services that predate them. */
    class Health(val separator: String, val device: String, val models: List<String> = emptyList(), val drumPieces: Boolean = false, val engines: List<String> = emptyList())

    /** Checks that the server answers and speaks this version of the protocol. */
    fun health(): Health {
        val json = getJson("/health", authenticated = false)
        val version = json["version"]?.jsonPrimitive?.doubleOrNull?.toInt()
        if (version != 1) throw SeparationException("El servicio tiene una versión distinta ($version). Actualiza la app o el servicio.")
        return Health(
            json["separator"]?.jsonPrimitive?.content.orEmpty(),
            json["device"]?.jsonPrimitive?.content.orEmpty(),
            (json["models"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
            json["drumPieces"]?.jsonPrimitive?.booleanOrNull ?: false,
            (json["engines"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
        )
    }

    /**
     * Sends [wav] for separation and returns the four stems as audio. [onProgress] gets 0..1 and a message;
     * uploading counts for the first 10 %, separating for the rest. [isCancelled] is checked while waiting.
     * [model] picks one of the service's models (null = its default); [drumPieces] also asks for the drum stem
     * split into pieces, returned as extra `drums_*` stems.
     */
    fun separate(
        wav: ByteArray,
        model: String? = null,
        drumPieces: Boolean = false,
        pollMillis: Long = 1000,
        timeoutMillis: Long = 30 * 60 * 1000,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Map<String, Wav.Audio> {
        val query = listOfNotNull(
            model?.let { "model=" + URLEncoder.encode(it, "UTF-8") },
            if (drumPieces) "drumPieces=1" else null,
        )
        return runJob(wav, query, pollMillis, timeoutMillis, isCancelled, onProgress) { id ->
            onProgress(0.9f, "Recibiendo las pistas…")
            Stems.readArchive(request("GET", "/jobs/$id/stems", null))
        }
    }

    /** One instrument's notes as the service's whole-mix transcriber returns them. */
    class EngineNotes(val instrument: String, val notes: List<DetectedNote>)

    /** What a whole-mix engine returns: the notes of each instrument and, when the service tracked them, the beats. */
    class EngineResult(val instruments: List<EngineNotes>, val beats: BeatGrid?)

    /**
     * Sends [wav] to a whole-mix transcriber of the service ([engine], one of [Health.engines]) and returns the notes of
     * every instrument it heard, keyed by the engine's own instrument names.
     */
    fun transcribe(
        wav: ByteArray,
        engine: String,
        pollMillis: Long = 1000,
        timeoutMillis: Long = 60 * 60 * 1000,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): EngineResult =
        runJob(wav, listOf("engine=" + URLEncoder.encode(engine, "UTF-8")), pollMillis, timeoutMillis, isCancelled, onProgress) { id ->
            onProgress(0.95f, "Recibiendo las notas…")
            parseNotes(request("GET", "/jobs/$id/notes", null))
        }

    private fun parseNotes(body: ByteArray): EngineResult {
        val whole = try {
            Json.parseToJsonElement(String(body)).jsonObject
        } catch (e: Exception) {
            throw SeparationException("Respuesta inesperada del ordenador", e)
        }
        val root = whole["instruments"] as? JsonObject ?: throw SeparationException("Respuesta inesperada del ordenador")
        val notes = root.map { (instrument, rows) ->
            EngineNotes(
                instrument,
                (rows as JsonArray).map { row ->
                    val r = row as JsonArray
                    DetectedNote(r[0].jsonPrimitive.double, r[1].jsonPrimitive.double, r[2].jsonPrimitive.double.toInt(), r[3].jsonPrimitive.double.toInt())
                },
            )
        }
        return EngineResult(notes, BeatGrid.fromJson(whole["beats"] as? JsonObject))
    }

    private fun <T> runJob(
        wav: ByteArray,
        query: List<String>,
        pollMillis: Long,
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float, String) -> Unit,
        collect: (String) -> T,
    ): T {
        onProgress(0f, "Enviando el audio al ordenador…")
        val id = upload(wav, query) { onProgress(0.1f * it, "Enviando el audio al ordenador…") }
        try {
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (true) {
                if (isCancelled()) throw SeparationException("Cancelado")
                val status = getJson("/jobs/$id")
                val state = status["status"]?.jsonPrimitive?.content
                val message = status["message"]?.jsonPrimitive?.content.orEmpty()
                val progress = status["progress"]?.jsonPrimitive?.doubleOrNull?.toFloat() ?: 0f
                when (state) {
                    "done" -> break
                    "error" -> throw SeparationException(message.ifEmpty { "El ordenador no pudo separar la canción" })
                    else -> onProgress(0.1f + 0.8f * progress, message.ifEmpty { "Separando…" })
                }
                if (System.currentTimeMillis() > deadline) throw SeparationException("El ordenador tarda demasiado. Prueba con una canción más corta.")
                Thread.sleep(pollMillis)
            }
            return collect(id)
        } finally {
            runCatching { request("DELETE", "/jobs/$id", null) }
        }
    }

    private fun upload(wav: ByteArray, query: List<String>, onProgress: (Float) -> Unit): String {
        val conn = open("POST", "/jobs" + if (query.isEmpty()) "" else "?" + query.joinToString("&"), authenticated = true)
        conn.setRequestProperty("Content-Type", "audio/wav")
        conn.setFixedLengthStreamingMode(wav.size)
        conn.doOutput = true
        try {
            conn.outputStream.use { out ->
                var sent = 0
                while (sent < wav.size) {
                    val n = minOf(64 * 1024, wav.size - sent)
                    out.write(wav, sent, n)
                    sent += n
                    onProgress(sent.toFloat() / wav.size)
                }
            }
            val body = readResponse(conn)
            return Json.parseToJsonElement(String(body)).jsonObject["id"]?.jsonPrimitive?.content
                ?: throw SeparationException("Respuesta inesperada del ordenador")
        } catch (e: IOException) {
            throw translate(e)
        } finally {
            conn.disconnect()
        }
    }

    private fun getJson(path: String, authenticated: Boolean = true): JsonObject =
        try {
            Json.parseToJsonElement(String(request("GET", path, null, authenticated))).jsonObject
        } catch (e: SeparationException) {
            throw e
        } catch (e: Exception) {
            throw SeparationException("Respuesta inesperada del ordenador", e)
        }

    private fun request(method: String, path: String, body: ByteArray?, authenticated: Boolean = true): ByteArray {
        val conn = open(method, path, authenticated)
        try {
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body) }
            }
            return readResponse(conn)
        } catch (e: IOException) {
            throw translate(e)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(method: String, path: String, authenticated: Boolean): HttpURLConnection {
        val conn = URL(base + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 8000
        conn.readTimeout = 60_000
        if (authenticated) conn.setRequestProperty("X-Token", token)
        return conn
    }

    private fun readResponse(conn: HttpURLConnection): ByteArray {
        val code = conn.responseCode
        if (code in 200..299) return conn.inputStream.use { it.readBytes() }
        val detail = runCatching { conn.errorStream?.use { String(it.readBytes()) } }.getOrNull().orEmpty()
        throw SeparationException(
            when (code) {
                401 -> "La clave de acceso no es correcta. Revisa la que muestra el ordenador al arrancar el servicio."
                404 -> "El ordenador no reconoce el trabajo. Vuelve a intentarlo."
                409 -> "Las pistas todavía no están listas."
                413 -> "El audio es demasiado grande para el servicio. Prueba con una canción más corta."
                else -> "El ordenador respondió con un error ($code). $detail".trim()
            },
        )
    }

    private fun translate(e: IOException): SeparationException = when (e) {
        is ConnectException -> SeparationException("No se puede conectar con el ordenador. ¿Está el servicio en marcha y en la misma wifi?", e)
        is UnknownHostException -> SeparationException("No se encuentra esa dirección. Revisa la dirección del ordenador.", e)
        is SocketTimeoutException -> SeparationException("El ordenador no responde. Comprueba la dirección y el cortafuegos.", e)
        else -> SeparationException("Fallo de comunicación con el ordenador: ${e.message}", e)
    }

    companion object {
        /** Accepts "192.168.1.20", "192.168.1.20:8765" or a full URL, and gives the base URL without a trailing slash. */
        fun normalise(address: String): String {
            val trimmed = address.trim().trimEnd('/')
            require(trimmed.isNotEmpty()) { "Escribe la dirección del ordenador" }
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
            val hostPart = withScheme.substringAfter("://")
            return if (hostPart.contains(':')) withScheme else "$withScheme:8765"
        }
    }
}
