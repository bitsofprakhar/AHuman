package com.ahuman.assistant.importer

import com.ahuman.assistant.learning.ReplySource

/**
 * Result of learning from an import, kept in memory only. No raw imported
 * chat text is persisted anywhere.
 */
data class ImportApplyResult(
    val examplesApplied: Int,
    val sensitiveSkipped: Int,
    val profileTotalExamples: Int,
)

/**
 * Applies parsed (incoming, reply) pairs to the contact's learning profile.
 * Raw pairs are never stored: each pair is folded into aggregate statistics
 * and then dropped. Cancellation is checked between pairs.
 */
class ChatImportProcessor(
    private val updateProfile: suspend (contactId: String, transform: (com.ahuman.assistant.learning.LearningProfile) -> com.ahuman.assistant.learning.LearningProfile) -> com.ahuman.assistant.learning.LearningProfile,
    private val readProfile: (contactId: String) -> com.ahuman.assistant.learning.LearningProfile,
    private val learningEngine: com.ahuman.assistant.learning.LearningEngine,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(
        learningRepository: com.ahuman.assistant.learning.LearningRepository,
        learningEngine: com.ahuman.assistant.learning.LearningEngine,
        clock: () -> Long = System::currentTimeMillis,
    ) : this(
        updateProfile = { id, transform -> learningRepository.update(id, transform) },
        readProfile = { id -> learningRepository.profileOrNew(id) },
        learningEngine = learningEngine,
        clock = clock,
    )
    fun previewStats(result: ImportResult): ImportPreview {
        val languageCounts = LinkedHashMap<String, Int>()
        for (p in result.pairs) {
            val lang = com.ahuman.assistant.learning.LanguageDetector.detect(p.replyText)
            languageCounts[lang] = (languageCounts[lang] ?: 0) + 1
        }
        val avgChars = if (result.pairs.isEmpty()) 0 else result.pairs.sumOf { it.replyText.length } / result.pairs.size
        val emojiPairs = result.pairs.count { com.ahuman.assistant.learning.EmojiUtil.hasEmoji(it.replyText) }
        return ImportPreview(
            usablePairs = result.pairs.size,
            parsedMessages = result.parsedMessages,
            skippedSystem = result.skippedSystem,
            skippedMedia = result.skippedMedia,
            skippedSensitive = result.skippedSensitive,
            skippedUnpaired = result.skippedUnpaired,
            averageReplyChars = avgChars,
            emojiReplyPercent = if (result.pairs.isEmpty()) 0 else emojiPairs * 100 / result.pairs.size,
            languages = languageCounts,
        )
    }

    /**
     * Applies the pairs incrementally. The imported examples count towards the
     * contact's style profile (with reduced weight so a large export does not
     * swamp recent real replies) but do NOT increase the confidence score,
     * which only comes from evaluated real outcomes.
     */
    suspend fun apply(
        contactId: String,
        result: ImportResult,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): ImportApplyResult {
        val total = result.pairs.size
        if (total == 0) {
            val current = readProfile(contactId)
            return ImportApplyResult(0, 0, current.totalExamples)
        }
        var applied = 0
        val sensitiveSkipped = result.skippedSensitive
        var processed = 0
        val now = clock()
        // Fold in batches by copying the accumulated profile through update().
        val pairs = result.pairs
        updateProfile(contactId) { start ->
            var p = start
            for (pair in pairs) {
                if (isCancelled()) break
                if (com.ahuman.assistant.ai.SensitiveContentFilter.isSensitive(pair.incomingText) ||
                    com.ahuman.assistant.ai.SensitiveContentFilter.isSensitive(pair.replyText)
                ) {
                    p = learningEngine.recordSensitiveSkip(p, now)
                    continue
                }
                p = learningEngine.recordReply(
                    profile = p,
                    incomingText = pair.incomingText,
                    replyText = pair.replyText,
                    incomingTimestampMs = pair.incomingTimestampMs,
                    nowMs = now,
                    source = ReplySource.IMPORTED,
                )
                applied++
                processed++
                if (processed % 25 == 0) onProgress(processed, total)
            }
            p
        }
        onProgress(processed, total)
        val final = readProfile(contactId)
        return ImportApplyResult(applied, sensitiveSkipped, final.totalExamples)
    }
}

data class ImportPreview(
    val usablePairs: Int,
    val parsedMessages: Int,
    val skippedSystem: Int,
    val skippedMedia: Int,
    val skippedSensitive: Int,
    val skippedUnpaired: Int,
    val averageReplyChars: Int,
    val emojiReplyPercent: Int,
    val languages: Map<String, Int>,
)
