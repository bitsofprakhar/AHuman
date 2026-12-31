package com.ahuman.assistant.importer

import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConversationIntent
import com.ahuman.assistant.learning.LanguageDetector
import com.ahuman.assistant.learning.LearningEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppChatParserTest {

    private val sample = """
        [31/12/2026, 9:41:05 PM] Alice: Hi!
        [31/12/2026, 9:42:10 PM] Me: Hello Alice, how are you?
        [31/12/2026, 9:43:00 PM] Alice: Kaha hai?
        [31/12/2026, 9:44:00 PM] Me: Ghar pe hu yaar
        [31/12/2026, 9:45:00 PM] Alice: <Media omitted>
        [31/12/2026, 9:45:30 PM] Alice: Your OTP is 482913
        [31/12/2026, 9:46:00 PM] Me: 482913
        [31/12/2026, 9:47:00 PM] Alice: kal college aaega?
        [31/12/2026, 9:48:00 PM] Me: Haan bhai aaunga
        12/31/26, 9:40 PM - Messages and calls are end-to-end encrypted.
    """.trimIndent()

    @Test
    fun parsesPairsWithUserConfirmation() {
        val result = WhatsAppChatParser.parse(sample, setOf("Me"))
        assertEquals(3, result.pairs.size)
        assertEquals(3, result.pairs.size)
        assertEquals("Hi!", result.pairs[0].incomingText)
        assertEquals("Hello Alice, how are you?", result.pairs[0].replyText)
        assertEquals("Kaha hai?", result.pairs[1].incomingText)
        assertEquals("Ghar pe hu yaar", result.pairs[1].replyText)
        assertEquals("kal college aaega?", result.pairs[2].incomingText)
        assertEquals("Haan bhai aaunga", result.pairs[2].replyText)
        // Media placeholder and the OTP exchange are excluded.
        assertTrue(result.skippedMedia >= 1)
        assertTrue(result.skippedSensitive >= 1)
        assertEquals(ConversationIntent.QUESTION_WHERE, result.pairs[1].incomingIntent)
        assertEquals(ConversationIntent.QUESTION_PLAN, result.pairs[2].incomingIntent)
    }

    @Test
    fun systemMessagesWithoutSenderAreSkipped() {
        val text = """
            12/31/26, 9:41 PM - Messages and calls are end-to-end encrypted.
            12/31/26, 9:42 PM - Alice: hello
            12/31/26, 9:43 PM - You: hi there
            12/31/26, 9:44 PM - Alice: this message was deleted
            12/31/26, 9:45 PM - Alice: how was the meeting?
            12/31/26, 9:46 PM - You: it went well, thanks for asking
        """.trimIndent()
        val result = WhatsAppChatParser.parse(text, setOf("You"))
        assertEquals(2, result.pairs.size)
        assertTrue(result.skippedSystem >= 2)
        assertEquals("how was the meeting?", result.pairs[1].incomingText)
        assertEquals("it went well, thanks for asking", result.pairs[1].replyText)
    }

    @Test
    fun multiLineMessagesAreJoined() {
        val text = """
            31/12/26, 21:41 - Alice: first line
            second line of the same message
            31/12/26, 21:42 - We: my reply
        """.trimIndent()
        val result = WhatsAppChatParser.parse(text, setOf("We"))
        assertEquals(1, result.pairs.size)
        assertTrue(result.pairs[0].incomingText.contains("second line"))
        assertEquals("my reply", result.pairs[0].replyText)
    }

    @Test
    fun unknownUserNameYieldsNoPairs() {
        val result = WhatsAppChatParser.parse(sample, setOf("Someone Else"))
        assertEquals(0, result.pairs.size)
    }

    @Test
    fun unpairedOutgoingMessagesAreSkippedAndCounted() {
        val text = """
            31/12/26, 21:41 - Me: standalone message
            31/12/26, 21:42 - Alice: hello
            31/12/26, 21:43 - Me: hi
        """.trimIndent()
        val result = WhatsAppChatParser.parse(text, setOf("Me"))
        assertEquals(1, result.pairs.size)
        assertEquals(1, result.skippedUnpaired)
    }

    @Test
    fun distinctSendersListsNames() {
        val senders = WhatsAppChatParser.distinctSenders(sample)
        assertEquals(listOf("Alice", "Me"), senders)
    }

    @Test
    fun mediaAndSystemMarkersAreRecognised() {
        assertTrue(WhatsAppChatParser.isMediaPlaceholder("<Media omitted>"))
        assertTrue(WhatsAppChatParser.isMediaPlaceholder("image omitted"))
        assertTrue(WhatsAppChatParser.isMediaPlaceholder("‎video omitted"))
        assertTrue(WhatsAppChatParser.isSystemText("Messages and calls are end-to-end encrypted."))
        assertTrue(WhatsAppChatParser.isSystemText("This message was deleted"))
        assertFalse(WhatsAppChatParser.isMediaPlaceholder("hello"))
        assertFalse(WhatsAppChatParser.isSystemText("hello"))
    }

    @Test
    fun hindiAndHinglishExportsAreParsedAndClassified() {
        val text = """
            31/12/26, 21:41 - आर्या: कहाँ हो?
            31/12/26, 21:42 - मैं: मैं घर पर हूँ
            31/12/26, 21:43 - आर्या: kal milte hai?
            31/12/26, 21:44 - मैं: haan bhai, kal milte hai
        """.trimIndent()
        val result = WhatsAppChatParser.parse(text, setOf("मैं"))
        assertEquals(2, result.pairs.size)
        assertEquals(LanguageDetector.HI, LanguageDetector.detect(result.pairs[0].replyText))
        assertEquals(LanguageDetector.HINGLISH, LanguageDetector.detect(result.pairs[1].replyText))
    }

    @Test
    fun duplicateUserNamesAreMatchedCaseInsensitively() {
        val text = "31/12/26, 21:41 - Alice: hi\n31/12/26, 21:42 - ME: hello"
        val result = WhatsAppChatParser.parse(text, setOf("me"))
        assertEquals(1, result.pairs.size)
    }

    @Test
    fun emptyInputProducesEmptyResult() {
        val result = WhatsAppChatParser.parse("", setOf("Me"))
        assertEquals(0, result.pairs.size)
        assertEquals(0, result.parsedMessages)
    }

    @Test
    fun previewStatsReportLanguagesAndAverages() {
        val result = WhatsAppChatParser.parse(sample, setOf("Me"))
        val engine = LearningEngine()
        val repo = FakeLearningRepository(engine)
        val processor = ChatImportProcessor(repo::update, repo::profileOrNew, engine)
        val preview = processor.previewStats(result)
        assertEquals(3, preview.usablePairs)
        assertTrue(preview.averageReplyChars > 0)
        assertTrue(preview.skippedSensitive >= 1)
        assertTrue(preview.languages.isNotEmpty())
    }

    @Test
    fun applyFeedsTheContactProfileWithoutTouchingConfidence() = kotlinx.coroutines.runBlocking {
        val result = WhatsAppChatParser.parse(sample, setOf("Me"))
        val engine = LearningEngine()
        val repo = FakeLearningRepository(engine)
        val processor = ChatImportProcessor(repo::update, repo::profileOrNew, engine)
        val applied = processor.apply("ct_1", result)
        assertEquals(3, applied.examplesApplied)
        val profile = repo.profileOrNew("ct_1")
        assertEquals(3, profile.importedExamples)
        assertEquals(0, profile.confidence.totalOutcomes)
        assertTrue(profile.languageMix.total > 0f)
    }

    @Test
    fun applyCanBeCancelled() = kotlinx.coroutines.runBlocking {
        val result = WhatsAppChatParser.parse(sample, setOf("Me"))
        val engine = LearningEngine()
        val repo = FakeLearningRepository(engine)
        val processor = ChatImportProcessor(repo::update, repo::profileOrNew, engine)
        var calls = 0
        val applied = processor.apply("ct_1", result, isCancelled = { ++calls > 1 }) { _, _ -> }
        assertTrue(applied.examplesApplied < 3)
    }
}

private fun com.ahuman.assistant.learning.LearningProfile.sensitivitySkips(): Int = sensitiveSkipped

/** Minimal in-memory LearningRepository substitute used by importer tests (no Android/Room). */
private class FakeLearningRepository(private val engine: LearningEngine) {
    private val profiles = HashMap<String, com.ahuman.assistant.learning.LearningProfile>()
    fun profileOrNew(id: String) = profiles[id] ?: engine.newProfile(id, 1_700_000_000_000L)
    suspend fun update(id: String, transform: (com.ahuman.assistant.learning.LearningProfile) -> com.ahuman.assistant.learning.LearningProfile): com.ahuman.assistant.learning.LearningProfile {
        val updated = transform(profileOrNew(id))
        profiles[id] = updated
        return updated
    }
}
