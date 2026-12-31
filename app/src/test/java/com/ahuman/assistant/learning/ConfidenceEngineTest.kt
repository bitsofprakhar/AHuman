package com.ahuman.assistant.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfidenceEngineTest {

    private val day = 86_400_000L
    private val t0 = 1_700_000_000_000L

    @Test
    fun wilsonLowerBoundIsZeroWithoutEvidence() {
        assertEquals(0.0, ConfidenceEngine.wilsonLowerBound(0.0, 0.0), 1e-9)
        assertEquals(0.0, ConfidenceEngine.wilsonLowerBound(0.0, 10.0), 1e-9)
    }

    @Test
    fun wilsonLowerBoundIsConservativeForSmallSamples() {
        // 3/3 perfect outcomes → still far below 1.0 because n is small.
        val low = ConfidenceEngine.wilsonLowerBound(3.0, 3.0)
        val high = ConfidenceEngine.wilsonLowerBound(60.0, 60.0)
        assertTrue(low < 0.7)
        assertTrue(high > low)
        assertTrue(high > 0.9)
    }

    @Test
    fun receivingMessagesNeverChangesConfidence() {
        val p = LearningEngine().newProfile("ct_1", t0)
        assertEquals(0f, ConfidenceEngine.confidenceOf(p, t0))
        // totalExamples without outcomes (e.g. messages seen) still yields zero.
        val p2 = p.copy(totalExamples = 500)
        assertEquals(0f, ConfidenceEngine.confidenceOf(p2, t0))
    }

    @Test
    fun addingOutcomeUpdatesRawConfidence() {
        var ev = ConfidenceEvidence()
        repeat(30) { ev = ConfidenceEngine.addOutcome(ev, 0.9f, t0) }
        assertEquals(30, ev.totalOutcomes)
        assertTrue(ev.lastConfidence > 0.75f)
        assertEquals(ev.successSum, 27f, 0.001f)
    }

    @Test
    fun evidenceDecaysOverTime() {
        var ev = ConfidenceEvidence()
        repeat(20) { ev = ConfidenceEngine.addOutcome(ev, 1.0f, t0) }
        val before = ev.weight
        val decayed = ConfidenceEngine.decayEvidence(ev, t0 + 90L * day)
        assertEquals(before / 2f, decayed.weight, 0.01f)
    }

    @Test
    fun readinessRequiresEvidenceWeightAndDiversity() {
        val engine = LearningEngine()
        var p = engine.newProfile("ct_1", t0)
        // Few perfect outcomes: high ratio but not enough weight/diversity.
        repeat(5) { i ->
            p = engine.recordSuggestionOutcome(
                p, SuggestionOutcome.ACCEPTED, null,
                ConversationIntent.values()[i % ConversationIntent.values().size], "hinglish", t0,
            )
        }
        val summary = ConfidenceEngine.summarize(p, t0, 80)
        assertFalse(summary.readyForAssisted)
        assertTrue(summary.areasNeedingLearning.any { it.contains("More evaluated") })

        // Many outcomes across contexts → ready.
        repeat(60) { i ->
            p = engine.recordSuggestionOutcome(
                p, SuggestionOutcome.ACCEPTED, null,
                ConversationIntent.values()[i % ConversationIntent.values().size], "hinglish", t0,
            )
        }
        val readySummary = ConfidenceEngine.summarize(p, t0, 80)
        assertTrue(readySummary.readyForAssisted)
        assertTrue(readySummary.confidencePercent >= 80)
        assertTrue(readySummary.confidencePercent <= 100)
    }

    @Test
    fun rejectionsDriveConfidenceDown() {
        val engine = LearningEngine()
        var good = engine.newProfile("ct_good", t0)
        var bad = engine.newProfile("ct_bad", t0)
        repeat(30) { i ->
            val intent = ConversationIntent.values()[i % ConversationIntent.values().size]
            good = engine.recordSuggestionOutcome(good, SuggestionOutcome.ACCEPTED, null, intent, "en", t0)
            bad = engine.recordSuggestionOutcome(bad, SuggestionOutcome.REJECTED, null, intent, "en", t0)
        }
        assertTrue(ConfidenceEngine.confidenceOf(good, t0) > 0.8f)
        assertTrue(ConfidenceEngine.confidenceOf(bad, t0) < 0.1f)
    }

    @Test
    fun editedSuggestionScoresByEditSimilarity() {
        val engine = LearningEngine()
        val p = engine.newProfile("ct_1", t0)
        val close = engine.recordSuggestionOutcome(p, SuggestionOutcome.EDITED, 0.95f, ConversationIntent.GREETING, "en", t0)
        val far = engine.recordSuggestionOutcome(close, SuggestionOutcome.EDITED, 0.1f, ConversationIntent.GREETING, "en", t0)
        // close edit quality = 0.975; far edit quality = 0.55
        assertEquals(0.975f, close.confidence.successSum, 0.01f)
        assertEquals(0.975f + 0.55f, far.confidence.successSum, 0.01f)
    }

    @Test
    fun shadowEvaluationFeedsConfidence() {
        val engine = LearningEngine()
        var p = engine.newProfile("ct_1", t0)
        repeat(10) {
            val eval = ShadowEvaluator.evaluate("Haan bhai, kaise ho?", "Haan bhai, kaise ho?")
            p = engine.recordShadowEvaluation(p, eval, ConversationIntent.GREETING, t0)
        }
        assertEquals(10, p.shadow.evaluated)
        assertEquals(10, p.confidence.totalOutcomes)
        assertTrue(p.shadow.avgOverall > 0.95f)
        assertTrue(p.shadow.languageMatchRate > 0.95f)
    }

    @Test
    fun confidenceIsAlwaysWithinBounds() {
        val engine = LearningEngine()
        var p = engine.newProfile("ct_1", t0)
        repeat(200) { p = engine.recordSuggestionOutcome(p, SuggestionOutcome.ACCEPTED, null, ConversationIntent.GREETING, "en", t0 + it) }
        val c = ConfidenceEngine.confidenceOf(p, t0 + 200)
        assertTrue(c in 0f..1f)
    }

    @Test
    fun toneAndLengthLabels() {
        val engine = LearningEngine()
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = engine.recordReply(p, "hi", "Okay great thanks for the update.", null, t0, ReplySource.MANUAL) }
        assertEquals("Medium", ConfidenceEngine.replyLengthLabel(60f, 10))
        assertEquals("Short", ConfidenceEngine.replyLengthLabel(20f, 10))
        assertEquals("Detailed", ConfidenceEngine.replyLengthLabel(120f, 10))
        assertEquals("Not learned yet", ConfidenceEngine.replyLengthLabel(0f, 0))
    }
}
