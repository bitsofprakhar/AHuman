package com.ahuman.assistant.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAnalysisTest {

    @Test
    fun languageDetectionBasicCases() {
        assertEquals(LanguageDetector.EN, LanguageDetector.detect("Hello, how are you doing today?"))
        assertEquals(LanguageDetector.HI, LanguageDetector.detect("मैं ठीक हूँ, तुम कैसे हो?"))
        assertEquals(LanguageDetector.HINGLISH, LanguageDetector.detect("kaha hai bhai, main ghar pe hu"))
        assertEquals(LanguageDetector.HINGLISH, LanguageDetector.detect("aaj college jaunga yaar"))
        // Plain English with a single ambiguous word stays English.
        assertEquals(LanguageDetector.EN, LanguageDetector.detect("I am going to the office now"))
        assertEquals(LanguageDetector.EN, LanguageDetector.detect("ok"))
    }

    @Test
    fun emojiExtractionHandlesSequences() {
        assertEquals(listOf("😂", "😂"), EmojiUtil.extract("haha 😂😂"))
        assertEquals(1, EmojiUtil.count("good 👍"))
        assertEquals(1, EmojiUtil.count("nice ❤️")) // variation selector kept with heart
        assertEquals(1, EmojiUtil.count("hello 👋🏽 friend")) // skin tone modifier kept with wave
        assertEquals(0, EmojiUtil.count("plain text 123"))
    }

    @Test
    fun intentClassificationIncoming() {
        assertEquals(ConversationIntent.GREETING, IntentClassifier.classifyIncoming("Hi"))
        assertEquals(ConversationIntent.GREETING, IntentClassifier.classifyIncoming("namaste ji"))
        assertEquals(ConversationIntent.THANKS, IntentClassifier.classifyIncoming("thank you so much"))
        assertEquals(ConversationIntent.APOLOGY, IntentClassifier.classifyIncoming("sorry"))
        assertEquals(ConversationIntent.QUESTION_WHERE, IntentClassifier.classifyIncoming("Kaha hai?"))
        assertEquals(ConversationIntent.QUESTION_PLAN, IntentClassifier.classifyIncoming("Kal college aaega?"))
        assertEquals(ConversationIntent.QUESTION_WHEN, IntentClassifier.classifyIncoming("kab aayega?"))
        assertEquals(ConversationIntent.ACKNOWLEDGEMENT, IntentClassifier.classifyIncoming("ok"))
        assertEquals(ConversationIntent.ACKNOWLEDGEMENT, IntentClassifier.classifyIncoming("👍"))
        assertEquals(ConversationIntent.REQUEST, IntentClassifier.classifyIncoming("please bhej do"))
        assertEquals(ConversationIntent.INVITE, IntentClassifier.classifyIncoming("chalo milte hai"))
        assertEquals(ConversationIntent.STATEMENT, IntentClassifier.classifyIncoming("aaj mausam accha hai"))
    }

    @Test
    fun replyIntentClassification() {
        assertEquals(ReplyIntent.ACKNOWLEDGEMENT, IntentClassifier.classifyReply("haan"))
        assertEquals(ReplyIntent.GREETING, IntentClassifier.classifyReply("hello"))
        assertEquals(ReplyIntent.THANKS, IntentClassifier.classifyReply("thanks yaar"))
        assertEquals(ReplyIntent.APOLOGY, IntentClassifier.classifyReply("sorry"))
        assertEquals(ReplyIntent.REFUSAL, IntentClassifier.classifyReply("nahi"))
        assertEquals(ReplyIntent.QUESTION, IntentClassifier.classifyReply("tu bata kaha hai?"))
        assertEquals(ReplyIntent.STATEMENT, IntentClassifier.classifyReply("main ghar pe hu"))
    }

    @Test
    fun featureExtractorMeasuresLengthEmojiAndTone() {
        val f = FeatureExtractor.extract("Haan bhai 😂😂 theek hai!!")
        assertTrue(f.hasEmoji)
        assertEquals(2, f.emojiCount)
        assertEquals(2, f.exclamationCount)
        assertTrue(f.wordCount >= 4)
        assertTrue(f.friendliness > 0.5f)
        assertTrue(f.humour > 0.4f)
    }

    @Test
    fun featureExtractorDetectsLowLowercaseAndNoPeriod() {
        val f = FeatureExtractor.extract("haan bhai chal aata hu")
        assertTrue(f.lowercaseRatio > 0.9f)
        assertFalse(f.endsWithPeriod)
        assertTrue(f.directness > 0.5f)
    }

    @Test
    fun featureExtractorDetectsFormalStyle() {
        val f = FeatureExtractor.extract("Sure, I will send it shortly. Thank you for your patience.")
        assertTrue(f.formality > 0.5f)
        assertTrue(f.endsWithPeriod)
    }

    @Test
    fun shadowEvaluatorScoresIdenticalTextNearOne() {
        val e = ShadowEvaluator.evaluate("Haan bhai, kaise ho?", "Haan bhai, kaise ho?")
        assertTrue(e.overall > 0.95f)
        assertTrue(e.semantic > 0.95f)
        assertTrue(e.intentMatch)
        assertTrue(e.languageMatch)
    }

    @Test
    fun shadowEvaluatorScoresDifferentTextLow() {
        val e = ShadowEvaluator.evaluate("Hello, how are you?", "nahi yaar baad me baat karte hai")
        assertTrue(e.overall < 0.45f)
        assertTrue(e.semantic < 0.3f)
    }

    @Test
    fun shadowEvaluatorPenalisesLanguageMismatch() {
        val sameLang = ShadowEvaluator.evaluate("Haan bhai theek hai", "Haan bhai theek hai")
        val diffLang = ShadowEvaluator.evaluate("Yes brother it's fine", "हाँ भाई ठीक है")
        assertFalse(diffLang.languageMatch)
        assertTrue(diffLang.overall < sameLang.overall)
    }

    @Test
    fun editSimilarityBehavesAsExpected() {
        assertEquals(1f, ShadowEvaluator.editSimilarity("hello", "hello"), 0.001f)
        assertTrue(ShadowEvaluator.editSimilarity("Haan bhai kal aaunga", "Haan bhai kal aaunga pakka") > 0.6f)
        assertTrue(ShadowEvaluator.editSimilarity("hello", "completely different") < 0.4f)
    }

    @Test
    fun emojiScoreAndLengthScore() {
        assertEquals(1f, ShadowEvaluator.emojiScore(emptyList(), emptyList()), 0.001f)
        assertEquals(1f, ShadowEvaluator.emojiScore(listOf("😂"), listOf("😂")), 0.001f)
        assertEquals(1f, ShadowEvaluator.lengthScore(10, 10), 0.001f)
        assertEquals(0.5f, ShadowEvaluator.lengthScore(5, 10), 0.001f)
    }
}
