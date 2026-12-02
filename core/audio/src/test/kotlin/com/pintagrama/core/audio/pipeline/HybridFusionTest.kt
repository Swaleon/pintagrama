package com.pintagrama.core.audio.pipeline

import com.pintagrama.core.audio.DetectedNote
import com.pintagrama.core.audio.StemNotes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HybridFusionTest {
    private fun inst(id: String) = InstrumentCatalog.resolve(id)
    private fun n(t: Double, midi: Int) = DetectedNote(t, t + 0.2, midi, 80)
    private fun part(id: String, vararg notes: DetectedNote) = StemNotes(inst(id), notes.toList(), pitched = id != "drums")
    private val rules = FusionRules.default().let {
        FusionRules(
            bass = true, bassIds = setOf("bass-electric", "double-bass"), bassBelowPerMinute = 20.0, bassToleranceSec = 0.06,
            drums = true, drumsId = "drums", drumsToleranceSec = 0.05, drumsOnlyBelowShare = 0.7,
            other = false, otherIds = setOf("piano"), otherTargetId = "piano", otherToleranceSec = 0.05,
        )
    }

    private fun notesOf(parts: List<StemNotes>, id: String) = parts.firstOrNull { it.instrument.id == id }?.notes.orEmpty()

    @Test
    fun theShippedRulesParse() {
        val r = FusionRules.default()
        assertTrue(r.bass && r.drums)
        assertTrue("bass-electric" in r.bassIds)
        assertEquals(0.06, r.bassToleranceSec, 1e-9)
    }

    @Test
    fun aMissingBassIsTakenFromTheStems() {
        val primary = listOf(part("piano", n(0.0, 60), n(1.0, 62)))
        val stems = listOf(part("bass-electric", n(0.0, 40), n(0.5, 43), n(1.0, 45)))
        val out = HybridFusion.merge(primary, stems, rules, 60.0)
        assertEquals(listOf(40, 43, 45), notesOf(out, "bass-electric").map { it.midi })
        assertEquals(2, notesOf(out, "piano").size, "lo que ya había no cambia")
    }

    @Test
    fun aBassThatIsWrittenWellIsLeftAlone() {
        val own = (0 until 60).map { n(it * 0.5, 40) }.toTypedArray()                // 120 notes a minute
        val primary = listOf(part("bass-electric", *own))
        val stems = listOf(part("bass-electric", n(0.25, 47), n(0.75, 52)))
        val out = HybridFusion.merge(primary, stems, rules, 30.0)
        assertEquals(60, notesOf(out, "bass-electric").size)
    }

    @Test
    fun aSparseBassIsCompletedWithoutRepeatingWhatIsThere() {
        val primary = listOf(part("double-bass", n(0.0, 40)))
        val stems = listOf(part("bass-electric", n(0.01, 40), n(2.0, 43)))             // the first one is the same note
        val out = HybridFusion.merge(primary, stems, rules, 60.0)
        assertEquals(listOf(40, 43), notesOf(out, "double-bass").map { it.midi })
        assertTrue(out.none { it.instrument.id == "bass-electric" }, "se añade a la parte de bajo que ya hay")
    }

    @Test
    fun drumHitsTheEngineMissedAreAdded() {
        val primary = listOf(part("drums", n(0.0, 36), n(1.0, 40)))
        val stems = listOf(part("drums", n(0.02, 36), n(0.5, 43), n(1.0, 40), n(1.5, 43), n(2.0, 36)))
        val out = HybridFusion.merge(primary, stems, rules, 60.0)
        assertEquals(listOf(0.0, 0.5, 1.0, 1.5, 2.0), notesOf(out, "drums").map { it.startSec })
    }

    @Test
    fun drumsAreNotTouchedWhenTheEngineAlreadyHasMostOfTheHits() {
        val own = (0 until 10).map { n(it * 0.5, 36) }.toTypedArray()
        val primary = listOf(part("drums", *own))
        val stems = listOf(part("drums", n(0.25, 43), n(0.75, 43), n(1.25, 43)))
        val out = HybridFusion.merge(primary, stems, rules, 60.0)
        assertEquals(10, notesOf(out, "drums").size)
    }

    @Test
    fun theOtherRuleOnlyAddsNotesNobodyWroteAtThatPitchAndTime() {
        val on = FusionRules(
            bass = false, bassIds = emptySet(), bassBelowPerMinute = 0.0, bassToleranceSec = 0.0,
            drums = false, drumsId = "drums", drumsToleranceSec = 0.0, drumsOnlyBelowShare = 0.0,
            other = true, otherIds = setOf("piano"), otherTargetId = "piano", otherToleranceSec = 0.05,
        )
        val primary = listOf(part("guitar-electric", n(0.0, 64)))
        val stems = listOf(part("piano", n(0.01, 64), n(0.0, 67), n(1.0, 64)))
        val out = HybridFusion.merge(primary, stems, on, 60.0)
        assertEquals(listOf(67, 64), notesOf(out, "piano").map { it.midi })
        assertEquals(1, notesOf(out, "guitar-electric").size)
    }

    @Test
    fun brokenRulesSayWhatIsWrong() {
        assertFailsWith<PipelineConfigException> { FusionRules.parse("no es json") }
        assertFailsWith<PipelineConfigException> { FusionRules.parse("{}") }
    }
}
