package com.ahuman.assistant.learning

/** Per-contact operating mode (Phase 7). Always chosen explicitly by the user. */
enum class ContactMode(val title: String) {
    /** Every reply is typed by the user. AHuman learns from replies and evaluates private drafts. */
    MANUAL_LEARNING("Manual learning"),

    /** AHuman suggests a personalised reply; the user must explicitly send, edit or ignore it. */
    ASSISTED("Assisted reply"),

    /** Low-risk routine replies may be sent automatically when every safety gate passes. Off by default. */
    LIMITED_AUTOMATION("Limited automation"),
}

/** How a sent reply came to be. Used for learning and acceptance statistics. */
enum class ReplySource {
    /** Typed by the user in the notification or the app. */
    MANUAL,

    /** The user tapped "Send suggestion" on an unmodified suggestion. */
    SUGGESTION_ACCEPTED,

    /** The user edited the suggestion and sent the edited text. */
    SUGGESTION_EDITED,

    /** Sent by limited automation after all safety gates passed. */
    AUTOMATION,

    /** Historical example from an imported WhatsApp chat export. */
    IMPORTED,
}

/** Aggregated writing-style statistics, updated with exponential moving averages. */
data class StyleStats(
    /** Decayed effective sample weight. */
    val weight: Float = 0f,
    val avgChars: Float = 0f,
    val avgWords: Float = 0f,
    /** 0 = casual … 1 = formal. */
    val formality: Float = 0.5f,
    /** EMA of emoji count per message. */
    val emojiPerMessage: Float = 0f,
    /** EMA of "message contains at least one emoji" (0..1). */
    val emojiMessageRate: Float = 0f,
    /** 0 = all caps style … 1 = lowercase style. */
    val lowercaseRatio: Float = 0.5f,
    /** EMA of '!' count per message. */
    val exclamationRate: Float = 0f,
    /** EMA of '?' count per message. */
    val questionRate: Float = 0f,
    /** EMA of "contains ..." (0..1). */
    val ellipsisRate: Float = 0f,
    /** EMA of "ends with a full stop" (0..1). */
    val periodEndRate: Float = 0f,
    /** EMA of punctuation marks per message. */
    val punctuationDensity: Float = 0f,
    /** 0 = reserved … 1 = very friendly. */
    val friendliness: Float = 0.5f,
    /** 0 = serious … 1 = playful/humorous. */
    val humour: Float = 0.2f,
    /** 0 = elaborate … 1 = terse/direct. */
    val directness: Float = 0.5f,
)

data class LanguageMix(
    val hi: Float = 0f,
    val en: Float = 0f,
    val hinglish: Float = 0f,
) {
    val total: Float get() = hi + en + hinglish

    fun normalized(): LanguageMix {
        val t = total
        return if (t <= 0.0001f) LanguageMix() else LanguageMix(hi / t, en / t, hinglish / t)
    }

    fun dominant(): String = when {
        total <= 0.0001f -> "unknown"
        hi >= en && hi >= hinglish -> "hi"
        hinglish >= en -> "hinglish"
        else -> "en"
    }

    /** Languages with a meaningful share (≥ [threshold] after normalisation). */
    fun significant(threshold: Float = 0.15f): List<String> {
        val n = normalized()
        return buildList {
            if (n.hi >= threshold) add("hi")
            if (n.hinglish >= threshold) add("hinglish")
            if (n.en >= threshold) add("en")
        }
    }
}

/** Bounded, decayed pattern counters. Keys are short normalised tokens/phrases, never full messages. */
data class PatternStats(
    val greetings: Map<String, Float> = emptyMap(),
    val acknowledgements: Map<String, Float> = emptyMap(),
    val closers: Map<String, Float> = emptyMap(),
    val laughter: Map<String, Float> = emptyMap(),
    val emoji: Map<String, Float> = emptyMap(),
    val commonOpeners: Map<String, Float> = emptyMap(),
)

/** Context-dependent reply statistics keyed by the incoming message's intent. */
data class IntentStyle(
    val count: Int = 0,
    val avgChars: Float = 0f,
    val avgEmoji: Float = 0f,
    val formality: Float = 0.5f,
    val usesQuestion: Float = 0f,
)

data class TimingStats(
    /** EMA of reply latency in milliseconds (capped at 24 h). */
    val avgReplyLatencyMs: Float = 0f,
    /** Decayed weights per latency bucket: "<1m", "1-5m", "5-30m", "30m-2h", ">2h". */
    val replyBuckets: Map<String, Float> = emptyMap(),
    /** Decayed weight per hour of day (0..23). */
    val activeHours: List<Float> = List(24) { 0f },
)

/** Bounded vocabulary counters. Only frequently repeated words/phrases are retained. */
data class VocabStats(
    val words: Map<String, Float> = emptyMap(),
    val phrases: Map<String, Float> = emptyMap(),
)

data class CorrectionStats(
    val suggestionsShown: Int = 0,
    val accepted: Int = 0,
    val edited: Int = 0,
    val rejected: Int = 0,
    val regenerated: Int = 0,
    val ignored: Int = 0,
    /** EMA of similarity between the original suggestion and the edited text sent. */
    val avgEditSimilarity: Float = 0f,
    /** Last (at most 10) suggestion outcomes, newest last: true = accepted or edited. */
    val recentOutcomes: List<Boolean> = emptyList(),
) {
    val acceptanceRate: Float
        get() {
            val decided = accepted + edited + rejected + ignored
            return if (decided == 0) 0f else (accepted + edited).toFloat() / decided
        }
}

/** Shadow-learning evaluation history (private AI draft vs. the user's actual reply). */
data class ShadowStats(
    val draftsGenerated: Int = 0,
    val draftsFailed: Int = 0,
    val evaluated: Int = 0,
    val avgOverall: Float = 0f,
    val avgSemantic: Float = 0f,
    val avgLength: Float = 0f,
    val avgTone: Float = 0f,
    val avgEmoji: Float = 0f,
    val avgIntent: Float = 0f,
    /** EMA of 1.0/0.0 language matches. */
    val languageMatchRate: Float = 0f,
    /** Number of evaluated examples per language ("hi", "en", "hinglish"). */
    val languageCounts: Map<String, Int> = emptyMap(),
    /** Number of evaluated examples per incoming intent. */
    val intentCounts: Map<String, Int> = emptyMap(),
    val lastEvaluatedAtMs: Long = 0,
)

/** Evidence behind the confidence score. Only real evaluation outcomes update it. */
data class ConfidenceEvidence(
    /** Decayed sum of outcome quality (0..1) used for the Wilson lower bound. */
    val successSum: Float = 0f,
    /** Decayed number of weighted outcomes. */
    val weight: Float = 0f,
    /** Lifetime count of evaluated outcomes (shadow evaluations + suggestion outcomes). */
    val totalOutcomes: Int = 0,
    val lastConfidence: Float = 0f,
    val lastComputedAtMs: Long = 0,
)

data class AutomationStats(
    val totalSent: Int = 0,
    val lastSentAtMs: Long = 0,
    /** Epoch day (ms / 86_400_000) for [sentToday]. */
    val sentDay: Long = 0,
    val sentToday: Int = 0,
    val blockedTotal: Int = 0,
    val lastBlockedReason: String? = null,
)

/**
 * Complete per-contact learned profile. Persisted only as Keystore-encrypted
 * JSON. Contains aggregate statistics and bounded counters — never raw
 * messages, replies, drafts or conversations.
 */
data class LearningProfile(
    val contactId: String,
    val version: Int = 1,
    val mode: ContactMode = ContactMode.MANUAL_LEARNING,
    /** Total learning examples processed (manual replies + accepted edits + imports). */
    val totalExamples: Int = 0,
    val manualExamples: Int = 0,
    val importedExamples: Int = 0,
    val sensitiveSkipped: Int = 0,
    val style: StyleStats = StyleStats(),
    val languageMix: LanguageMix = LanguageMix(),
    val patterns: PatternStats = PatternStats(),
    val intents: Map<String, IntentStyle> = emptyMap(),
    val timing: TimingStats = TimingStats(),
    val vocab: VocabStats = VocabStats(),
    val corrections: CorrectionStats = CorrectionStats(),
    val shadow: ShadowStats = ShadowStats(),
    val confidence: ConfidenceEvidence = ConfidenceEvidence(),
    val automation: AutomationStats = AutomationStats(),
    val createdAtMs: Long = 0,
    val lastUpdatedAtMs: Long = 0,
    val lastDecayAtMs: Long = 0,
) {
    val hasLearningData: Boolean get() = totalExamples > 0
}

/** Small, user-facing summary derived from a profile. */
data class LearningSummary(
    val confidencePercent: Int,
    val confidenceLabel: String,
    val readinessPercent: Int,
    val readyForAssisted: Boolean,
    val examples: Int,
    val shadowEvaluations: Int,
    val suggestionAcceptancePercent: Int?,
    val dominantLanguage: String,
    val replyLengthLabel: String,
    val toneLabel: String,
    val areasNeedingLearning: List<String>,
    val evidenceNote: String,
)
