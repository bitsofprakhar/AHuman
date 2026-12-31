package com.ahuman.assistant.learning

import com.ahuman.assistant.ai.SensitiveContentFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningEngineTest {

    private val engine = LearningEngine()
    private val t0 = 1_700_000_000_000L

    private fun feed(
        incoming: String,
        reply: String,
        profile: LearningProfile,
        now: Long = t0,
        source: ReplySource = ReplySource.MANUAL,
    ) = engine.recordReply(profile, incoming, reply, null, now, source)

    @Test
    fun newProfileIsEmptyAndManual() {
        val p = engine.newProfile("ct_1", t0)
        assertEquals(0, p.totalExamples)
        assertEquals(ContactMode.MANUAL_LEARNING, p.mode)
        assertTrue(p.isEmptyStyle())
    }

    @Test
    fun englishRepliesAreLearned() {
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = feed("hello how are you", "Hey! I'm good, thanks. How about you?", p) }
        assertEquals(10, p.totalExamples)
        assertEquals(LanguageDetector.EN, p.languageMix.dominant())
        assertTrue(p.style.avgChars in 30f..45f)
        assertTrue(p.style.emojiMessageRate < 0.1f)
        assertTrue(p.style.formality < 0.6f)
    }

    @Test
    fun hinglishRepliesAreLearned() {
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = feed("kaha hai bhai", "ghar pe hu yaar, tu bata", p) }
        assertEquals(LanguageDetector.HINGLISH, p.languageMix.dominant())
        assertTrue(p.style.avgChars in 15f..30f)
        assertTrue(p.patterns.acknowledgements.isNotEmpty() || p.patterns.greetings.isNotEmpty() || p.vocab.words.isNotEmpty())
    }

    @Test
    fun hindiDevanagariRepliesAreLearned() {
        var p = engine.newProfile("ct_1", t0)
        repeat(8) { p = feed("कहाँ हो?", "मैं घर पर हूँ भाई, तुम कहाँ हो?", p) }
        assertEquals(LanguageDetector.HI, p.languageMix.dominant())
        assertEquals("hi", p.languageMix.dominant())
    }

    @Test
    fun emojiUsageAndGreetingPatternsAreLearned() {
        var p = engine.newProfile("ct_1", t0)
        repeat(8) { p = feed("hi", "Hi yaaar 😂😂", p) }
        assertTrue(p.style.emojiMessageRate > 0.9f)
        assertTrue(p.style.emojiPerMessage >= 2f)
        assertTrue(p.patterns.greetings.containsKey("hi"))
        assertTrue(p.patterns.laughter.isNotEmpty())
        assertTrue(p.patterns.emoji.isNotEmpty())
        assertTrue(p.style.humour > 0.4f)
    }

    @Test
    fun shortDirectRepliesStayShort() {
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = feed("kya hua", "haan", p) }
        assertTrue(p.style.avgChars < 10f)
        assertTrue(p.style.directness > 0.7f)
        assertEquals("short", engine.derivePreferences(p, t0).replyLength)
    }

    @Test
    fun formalRepliesAreLearnedAsFormal() {
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = feed("please send the report", "Sure, I will send it shortly. Thank you for your patience.", p) }
        assertTrue(p.style.formality > 0.6f)
        assertTrue(engine.derivePreferences(p, t0).preferredTone == "formal" || engine.derivePreferences(p, t0).preferredTone == "warm")
    }

    @Test
    fun decayReducesStyleWeightButKeepsExamplesCount() {
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = feed("hello", "hey there", p, now = t0) }
        val before = p.style.weight
        // 180 days later = 3 half-lives → weight should be ~1/8.
        val later = engine.decay(p, t0 + 180L * 86_400_000L)
        assertTrue(later.style.weight < before / 4f)
        assertTrue(later.style.weight > 0f)
        assertEquals(10, later.totalExamples)
    }

    @Test
    fun vocabularyIsBounded() {
        var p = engine.newProfile("ct_1", t0)
        val words = (0 until 600).map { "word$it" }
        words.forEachIndexed { i, w ->
            p = feed("msg", "hello $w there", p, now = t0 + i)
        }
        assertTrue("vocab words should be bounded, was ${p.vocab.words.size}", p.vocab.words.size <= LearningEngine.MAX_VOCAB_WORDS)
        assertTrue("phrases should be bounded, was ${p.vocab.phrases.size}", p.vocab.phrases.size <= LearningEngine.MAX_VOCAB_PHRASES)
        assertTrue("patterns bounded", p.patterns.commonOpeners.size <= LearningEngine.MAX_OPENER_ENTRIES)
    }

    @Test
    fun contactsLearnIndependently() {
        var a = engine.newProfile("ct_a", t0)
        var b = engine.newProfile("ct_b", t0)
        repeat(10) { a = feed("hi", "Yes sir, good morning. Thank you kindly.", a) }
        repeat(10) { b = feed("hi", "hiii 😂😂 yaar", b) }
        assertTrue(a.style.formality > b.style.formality)
        assertTrue(b.style.emojiMessageRate > a.style.emojiMessageRate)
        assertEquals(LanguageDetector.EN, a.languageMix.dominant())
    }

    @Test
    fun intentStyleIsContextDependent() {
        var p = engine.newProfile("ct_1", t0)
        repeat(4) { p = feed("Kaha hai?", "Ghar pe hu", p) }
        repeat(4) { p = feed("kal college aaega?", "Haan bhai aaunga, 9 baje tak", p) }
        val where = p.intents[ConversationIntent.QUESTION_WHERE.name]
        val plan = p.intents[ConversationIntent.QUESTION_PLAN.name]
        assertNotNull(where)
        assertNotNull(plan)
        assertTrue(plan!!.avgChars > where!!.avgChars)
    }

    @Test
    fun importedExamplesHaveReducedWeightAndDoNotTouchConfidence() {
        var p = engine.newProfile("ct_1", t0)
        repeat(50) { p = feed("hi", "hello da", p, t0, ReplySource.IMPORTED) }
        assertEquals(50, p.importedExamples)
        assertEquals(0, p.manualExamples)
        assertTrue(p.style.weight < 30f)
        // Confidence evidence is untouched by importing: only evaluated outcomes count.
        assertEquals(0, p.confidence.totalOutcomes)
        assertEquals(0f, p.confidence.weight)
    }

    @Test
    fun sensitiveSkipIsCountedWithoutLearning() {
        val p = engine.recordSensitiveSkip(engine.newProfile("ct_1", t0), t0)
        assertEquals(1, p.sensitiveSkipped)
        assertEquals(0, p.totalExamples)
    }

    @Test
    fun resetClearsEverythingButKeepsId() {
        var p = engine.newProfile("ct_secret", t0)
        repeat(5) { p = feed("hi", "hey", p) }
        p = engine.setMode(p, ContactMode.ASSISTED, t0)
        p = engine.recordSuggestionOutcome(p, SuggestionOutcome.ACCEPTED, null, ConversationIntent.GREETING, "en", t0)
        val r = engine.resetLearning(p, t0 + 1000)
        assertEquals("ct_secret", r.contactId)
        assertEquals(0, r.totalExamples)
        assertEquals(ContactMode.MANUAL_LEARNING, r.mode)
        assertEquals(0, r.confidence.totalOutcomes)
        assertEquals(0, r.corrections.suggestionsShown)
    }

    @Test
    fun derivedPreferencesReflectProfile() {
        var p = engine.newProfile("ct_1", t0)
        repeat(20) { p = feed("hello", "haan bhai 😂😂", p) }
        val prefs = engine.derivePreferences(p, t0)
        assertNotNull(prefs.preferredTone)
        assertTrue(prefs.languages.contains("hinglish"))
        assertTrue(prefs.emojiUsage!! > 0.8f)
        assertEquals("short", prefs.replyLength)
        assertNotNull(prefs.personalisationConfidence)
    }

    @Test
    fun sensitiveRepliesAreClassifiableBeforeLearning() {
        // Sanity: the processor/coordinator uses the filter before recordReply.
        assertTrue(SensitiveContentFilter.isSensitive("OTP 482913"))
    }
}

private fun LearningProfile.isEmptyStyle(): Boolean = style.weight == 0f && totalExamples == 0
