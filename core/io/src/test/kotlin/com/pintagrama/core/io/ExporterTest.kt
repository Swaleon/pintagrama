package com.pintagrama.core.io

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExporterTest {
    private val score = TestScores.rich()

    @Test
    fun exportersAreFoundByIdAndWriteTheSameBytesAsTheDirectCalls() {
        assertEquals(listOf("musicxml", "midi"), Exporters.ALL.map { it.id })
        assertContentEquals(MusicXml.export(score).toByteArray(Charsets.UTF_8), Exporters.byId("musicxml")!!.export(score))
        assertContentEquals(Midi.export(score), Exporters.byId("midi")!!.export(score))
        assertNull(Exporters.byId("pdf"))
    }

    @Test
    fun everyExporterDeclaresAnExtensionAndMimeType() {
        assertTrue(Exporters.ALL.all { it.extension.isNotBlank() && it.mimeType.contains('/') })
        assertNotNull(Exporters.byId("midi"))
    }
}
