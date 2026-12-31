package com.ahuman.assistant.learning

import com.ahuman.assistant.model.ContactPreferences
import java.util.Calendar
import kotlin.math.min

enum class SuggestionOutcome { ACCEPTED, EDITED, REJECTED, IGNORED, REGENERATED }

/**
 * Incremental, bounded, on-device learning engine.
 *
 * Every update:
 *  1. applies exponential decay (60-day half-life) so preferences adapt over time;
 *  2. folds the new example into exponential moving averages and bounded counters;
 *  3. prunes bounded maps so the profile stays small and never reconstructs
 *     private conversations (no raw text, only short aggregate tokens).
 */
class LearningEngine {

    fun newProfile(contactId: String, nowMs: Long): LearningProfile = LearningProfile(
        contactId = contactId,
        createdAtMs = nowMs,
        lastUpdatedAtMs = nowMs,
        lastDecayAtMs = nowMs,
    )

    // ---- decay ---------------------------------------------------------------

    fun decay(profile: LearningProfile, nowMs: Long): LearningProfile {
        val last = profile.lastDecayAtMs
        if (last <= 0L) return profile.copy(lastDecayAtMs = nowMs)
        val days = (nowMs - last).coerceAtLeast(0L) / DAY_MS.toFloat()
        if (days < 0.05f) return profile
        val factor = Math.pow(0.5, (days / DECAY_HALF_LIFE_DAYS).toDouble()).toFloat()
        return profile.copy(
            style = profile.style.copy(weight = profile.style.weight * factor),
            languageMix = LanguageMix(
                hi = profile.languageMix.hi * factor,
                en = profile.languageMix.en * factor,
                hinglish = profile.languageMix.hinglish * factor,
            ),
            patterns = PatternStats(
                greetings = decayMap(profile.patterns.greetings, factor, MAX_PATTERN_ENTRIES),
                acknowledgements = decayMap(profile.patterns.acknowledgements, factor, MAX_PATTERN_ENTRIES),
                closers = decayMap(profile.patterns.closers, factor, MAX_PATTERN_ENTRIES),
                laughter = decayMap(profile.patterns.laughter, factor, MAX_LAUGHTER_ENTRIES),
                emoji = decayMap(profile.patterns.emoji, factor, MAX_EMOJI_ENTRIES),
                commonOpeners = decayMap(profile.patterns.commonOpeners, factor, MAX_OPENER_ENTRIES),
            ),
            timing = profile.timing.copy(
                replyBuckets = decayMap(profile.timing.replyBuckets, factor, 5),
                activeHours = profile.timing.activeHours.map { it * factor },
            ),
            vocab = VocabStats(
                words = decayMap(profile.vocab.words, factor, MAX_VOCAB_WORDS),
                phrases = decayMap(profile.vocab.phrases, factor, MAX_VOCAB_PHRASES),
            ),
            lastDecayAtMs = nowMs,
        )
    }

    // ---- reply learning ------------------------------------------------------

    /**
     * Learns from one user-authored reply. [incomingText] is only used for
     * intent classification and is never stored. Sensitive exchanges must be
     * excluded by the caller (see [recordSensitiveSkip]).
     */
    fun recordReply(
        profile: LearningProfile,
        incomingText: String,
        replyText: String,
        incomingTimestampMs: Long?,
        nowMs: Long,
        source: ReplySource,
    ): LearningProfile {
        val weightStep = if (source == ReplySource.IMPORTED) IMPORT_WEIGHT else 1f
        var p = decay(profile, nowMs)
        val features = FeatureExtractor.extract(replyText)
        val incomingIntent = IntentClassifier.classifyIncoming(incomingText)

        // ---- style EMA -------------------------------------------------------
        val styleWeight = min(p.style.weight + weightStep, MAX_STYLE_WEIGHT)
        val alpha = (weightStep / styleWeight).coerceIn(0.01f, 1f)
        fun ema(current: Float, value: Float): Float = current + (value - current) * alpha

        val s = p.style
        val newStyle = StyleStats(
            weight = styleWeight,
            avgChars = ema(s.avgChars, features.charCount.toFloat()),
            avgWords = ema(s.avgWords, features.wordCount.toFloat()),
            formality = ema(s.formality, features.formality).coerceIn(0f, 1f),
            emojiPerMessage = ema(s.emojiPerMessage, features.emojiCount.toFloat()),
            emojiMessageRate = ema(s.emojiMessageRate, if (features.hasEmoji) 1f else 0f).coerceIn(0f, 1f),
            lowercaseRatio = ema(s.lowercaseRatio, features.lowercaseRatio).coerceIn(0f, 1f),
            exclamationRate = ema(s.exclamationRate, features.exclamationCount.toFloat()),
            questionRate = ema(s.questionRate, features.questionCount.toFloat()),
            ellipsisRate = ema(s.ellipsisRate, if (features.hasEllipsis) 1f else 0f).coerceIn(0f, 1f),
            periodEndRate = ema(s.periodEndRate, if (features.endsWithPeriod) 1f else 0f).coerceIn(0f, 1f),
            punctuationDensity = ema(s.punctuationDensity, features.punctuationCount.toFloat()),
            friendliness = ema(s.friendliness, features.friendliness).coerceIn(0f, 1f),
            humour = ema(s.humour, features.humour).coerceIn(0f, 1f),
            directness = ema(s.directness, features.directness).coerceIn(0f, 1f),
        )

        // ---- language mix ----------------------------------------------------
        val lm = p.languageMix
        val newLang = when (features.language) {
            LanguageDetector.HI -> lm.copy(hi = lm.hi + weightStep)
            LanguageDetector.HINGLISH -> lm.copy(hinglish = lm.hinglish + weightStep)
            else -> lm.copy(en = lm.en + weightStep)
        }

        // ---- patterns --------------------------------------------------------
        val pat = p.patterns
        val newPatterns = PatternStats(
            greetings = bump(pat.greetings, features.greeting, weightStep, MAX_PATTERN_ENTRIES),
            acknowledgements = bump(pat.acknowledgements, features.acknowledgement, weightStep, MAX_PATTERN_ENTRIES),
            closers = bump(pat.closers, features.closer, weightStep, MAX_PATTERN_ENTRIES),
            laughter = bump(pat.laughter, features.laughter, weightStep, MAX_LAUGHTER_ENTRIES),
            emoji = features.emojis.distinct().fold(pat.emoji) { acc, e -> bump(acc, e, weightStep, MAX_EMOJI_ENTRIES) },
            commonOpeners = bump(pat.commonOpeners, features.opener, weightStep, MAX_OPENER_ENTRIES),
        )

        // ---- context-dependent intent style ----------------------------------
        val existingIntent = p.intents[incomingIntent.name] ?: IntentStyle()
        val newCount = existingIntent.count + 1
        val iAlpha = 1f / min(newCount, 20)
        val updatedIntent = IntentStyle(
            count = newCount,
            avgChars = existingIntent.avgChars + (features.charCount - existingIntent.avgChars) * iAlpha,
            avgEmoji = existingIntent.avgEmoji + (features.emojiCount - existingIntent.avgEmoji) * iAlpha,
            formality = (existingIntent.formality + (features.formality - existingIntent.formality) * iAlpha).coerceIn(0f, 1f),
            usesQuestion = (existingIntent.usesQuestion + ((if (features.questionCount > 0) 1f else 0f) - existingIntent.usesQuestion) * iAlpha).coerceIn(0f, 1f),
        )
        val newIntents = LinkedHashMap(p.intents)
        newIntents[incomingIntent.name] = updatedIntent
        val boundedIntents = if (newIntents.size > MAX_INTENT_ENTRIES) {
            newIntents.entries.sortedByDescending { it.value.count }.take(MAX_INTENT_ENTRIES)
                .associateTo(LinkedHashMap()) { it.key to it.value }
        } else newIntents

        // ---- timing ----------------------------------------------------------
        val timing = p.timing
        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val hours = timing.activeHours.mapIndexed { idx, v -> if (idx == hour) v + weightStep else v }
        var newTiming = timing.copy(activeHours = hours)
        if (incomingTimestampMs != null && incomingTimestampMs > 0L && nowMs >= incomingTimestampMs) {
            val latency = (nowMs - incomingTimestampMs).coerceIn(0L, MAX_LATENCY_MS)
            val tAlpha = min(0.5f, weightStep / min(styleWeight, 10f))
            val bucket = latencyBucket(latency)
            newTiming = newTiming.copy(
                avgReplyLatencyMs = timing.avgReplyLatencyMs + (latency - timing.avgReplyLatencyMs) * tAlpha,
                replyBuckets = bump(timing.replyBuckets, bucket, weightStep, 5),
            )
        }

        // ---- bounded vocabulary ----------------------------------------------
        var words = p.vocab.words
        for (w in features.words) words = bump(words, w, weightStep, MAX_VOCAB_WORDS)
        var phrases = p.vocab.phrases
        for (ph in features.phrases) phrases = bump(phrases, ph, weightStep * 0.6f, MAX_VOCAB_PHRASES)

        p = p.copy(
            style = newStyle,
            languageMix = newLang,
            patterns = newPatterns,
            intents = boundedIntents,
            timing = newTiming,
            vocab = VocabStats(words = words, phrases = phrases),
            totalExamples = p.totalExamples + 1,
            manualExamples = if (source == ReplySource.IMPORTED) p.manualExamples else p.manualExamples + 1,
            importedExamples = if (source == ReplySource.IMPORTED) p.importedExamples + 1 else p.importedExamples,
            lastUpdatedAtMs = nowMs,
            lastDecayAtMs = nowMs,
        )
        return p
    }

    fun recordSensitiveSkip(profile: LearningProfile, nowMs: Long): LearningProfile =
        profile.copy(sensitiveSkipped = profile.sensitiveSkipped + 1, lastUpdatedAtMs = nowMs)

    // ---- suggestion feedback -------------------------------------------------

    fun recordSuggestionShown(profile: LearningProfile, nowMs: Long): LearningProfile =
        profile.copy(
            corrections = profile.corrections.copy(suggestionsShown = profile.corrections.suggestionsShown + 1),
            lastUpdatedAtMs = nowMs,
        )

    fun recordRegenerated(profile: LearningProfile, nowMs: Long): LearningProfile =
        profile.copy(
            corrections = profile.corrections.copy(regenerated = profile.corrections.regenerated + 1),
            lastUpdatedAtMs = nowMs,
        )

    /**
     * Records the user's response to a shown suggestion and folds the outcome
     * into the confidence evidence. [incomingIntent] and [language] add
     * context diversity even when no private shadow draft exists.
     */
    fun recordSuggestionOutcome(
        profile: LearningProfile,
        outcome: SuggestionOutcome,
        editSimilarity: Float?,
        incomingIntent: ConversationIntent,
        language: String,
        nowMs: Long,
    ): LearningProfile {
        var p = decay(profile, nowMs)
        val c = p.corrections
        val quality: Float
        val acceptedOutcome: Boolean
        var newCorrections = c
        when (outcome) {
            SuggestionOutcome.ACCEPTED -> {
                quality = 1.0f
                acceptedOutcome = true
                newCorrections = c.copy(accepted = c.accepted + 1)
            }
            SuggestionOutcome.EDITED -> {
                val sim = (editSimilarity ?: 0f).coerceIn(0f, 1f)
                quality = 0.5f + 0.5f * sim
                acceptedOutcome = true
                val n = c.edited + 1
                val eAlpha = 1f / min(n, 10)
                newCorrections = c.copy(
                    edited = n,
                    avgEditSimilarity = if (c.edited == 0) sim else c.avgEditSimilarity + (sim - c.avgEditSimilarity) * eAlpha,
                )
            }
            SuggestionOutcome.REJECTED -> {
                quality = 0.0f
                acceptedOutcome = false
                newCorrections = c.copy(rejected = c.rejected + 1)
            }
            SuggestionOutcome.IGNORED -> {
                quality = 0.2f
                acceptedOutcome = false
                newCorrections = c.copy(ignored = c.ignored + 1)
            }
            SuggestionOutcome.REGENERATED -> {
                quality = 0.25f
                acceptedOutcome = false
                newCorrections = c.copy(regenerated = c.regenerated + 1)
            }
        }
        val recent = (c.recentOutcomes + acceptedOutcome).takeLast(10)
        newCorrections = newCorrections.copy(recentOutcomes = recent)

        // Context diversity for the evidence.
        val sh = p.shadow
        val newIntentCounts = bumpInt(sh.intentCounts, incomingIntent.name, MAX_CONTEXT_KEYS)
        val newLangCounts = bumpInt(sh.languageCounts, language, 6)
        val newShadow = sh.copy(
            intentCounts = newIntentCounts,
            languageCounts = newLangCounts,
        )
        val newEvidence = ConfidenceEngine.addOutcome(p.confidence, quality, nowMs)
        return p.copy(
            corrections = newCorrections,
            shadow = newShadow,
            confidence = newEvidence,
            lastUpdatedAtMs = nowMs,
            lastDecayAtMs = nowMs,
        )
    }

    // ---- shadow evaluation ---------------------------------------------------

    fun recordDraftGenerated(profile: LearningProfile, success: Boolean, nowMs: Long): LearningProfile {
        val sh = profile.shadow
        return profile.copy(
            shadow = sh.copy(
                draftsGenerated = sh.draftsGenerated + 1,
                draftsFailed = sh.draftsFailed + if (success) 0 else 1,
            ),
            lastUpdatedAtMs = nowMs,
        )
    }

    fun recordShadowEvaluation(
        profile: LearningProfile,
        evaluation: ShadowEvaluation,
        incomingIntent: ConversationIntent,
        nowMs: Long,
    ): LearningProfile {
        var p = decay(profile, nowMs)
        val sh = p.shadow
        val n = sh.evaluated + 1
        val a = 1f / min(n, 20)
        val newShadow = sh.copy(
            evaluated = n,
            avgOverall = sh.avgOverall + (evaluation.overall - sh.avgOverall) * a,
            avgSemantic = sh.avgSemantic + (evaluation.semantic - sh.avgSemantic) * a,
            avgLength = sh.avgLength + (evaluation.lengthScore - sh.avgLength) * a,
            avgTone = sh.avgTone + (evaluation.tone - sh.avgTone) * a,
            avgEmoji = sh.avgEmoji + (evaluation.emojiScore - sh.avgEmoji) * a,
            avgIntent = sh.avgIntent + ((if (evaluation.intentMatch) 1f else 0f) - sh.avgIntent) * a,
            languageMatchRate = sh.languageMatchRate + ((if (evaluation.languageMatch) 1f else 0f) - sh.languageMatchRate) * a,
            languageCounts = bumpInt(sh.languageCounts, evaluation.replyLanguage, 6),
            intentCounts = bumpInt(sh.intentCounts, incomingIntent.name, MAX_CONTEXT_KEYS),
            lastEvaluatedAtMs = nowMs,
        )
        val newEvidence = ConfidenceEngine.addOutcome(p.confidence, evaluation.overall, nowMs)
        return p.copy(
            shadow = newShadow,
            confidence = newEvidence,
            lastUpdatedAtMs = nowMs,
            lastDecayAtMs = nowMs,
        )
    }

    // ---- automation bookkeeping ---------------------------------------------

    fun recordAutomation(profile: LearningProfile, sent: Boolean, blockReason: String?, nowMs: Long): LearningProfile {
        val a = profile.automation
        return if (sent) {
            val day = nowMs / DAY_MS
            val todayCount = if (a.sentDay == day) a.sentToday + 1 else 1
            profile.copy(
                automation = a.copy(
                    totalSent = a.totalSent + 1,
                    lastSentAtMs = nowMs,
                    sentDay = day,
                    sentToday = todayCount,
                ),
                lastUpdatedAtMs = nowMs,
            )
        } else {
            profile.copy(
                automation = a.copy(blockedTotal = a.blockedTotal + 1, lastBlockedReason = blockReason),
                lastUpdatedAtMs = nowMs,
            )
        }
    }

    fun setMode(profile: LearningProfile, mode: ContactMode, nowMs: Long): LearningProfile =
        profile.copy(mode = mode, lastUpdatedAtMs = nowMs)

    /** Clears every learned statistic and evaluation history; keeps the profile id. */
    fun resetLearning(profile: LearningProfile, nowMs: Long): LearningProfile = LearningProfile(
        contactId = profile.contactId,
        mode = ContactMode.MANUAL_LEARNING,
        createdAtMs = profile.createdAtMs,
        lastUpdatedAtMs = nowMs,
        lastDecayAtMs = nowMs,
    )

    // ---- derived preferences for the contact profile -------------------------

    fun derivePreferences(profile: LearningProfile, nowMs: Long): ContactPreferences {
        val s = profile.style
        if (profile.totalExamples == 0) return ContactPreferences()
        val lang = profile.languageMix
        val languages = lang.significant(0.15f).toSet().ifEmpty {
            setOf(lang.dominant()).filter { it != "unknown" }.toSet()
        }
        val tone = when {
            s.formality >= 0.65f -> "formal"
            s.friendliness >= 0.68f && s.emojiMessageRate >= 0.2f -> "warm"
            s.directness >= 0.7f && s.emojiMessageRate < 0.15f -> "direct"
            else -> "casual"
        }
        val length = when {
            s.avgChars <= 30f -> "short"
            s.avgChars <= 90f -> "medium"
            else -> "long"
        }
        val confidence = ConfidenceEngine.confidenceOf(profile, nowMs)
        return ContactPreferences(
            preferredTone = tone,
            formality = s.formality,
            languages = languages,
            emojiUsage = s.emojiMessageRate,
            replyLength = length,
            personalisationConfidence = confidence,
            evaluatedInteractions = profile.confidence.totalOutcomes,
        )
    }

    // ---- helpers -------------------------------------------------------------

    private fun bump(map: Map<String, Float>, key: String?, weight: Float, maxSize: Int): Map<String, Float> {
        if (key.isNullOrBlank()) return map
        val mutable = LinkedHashMap(map)
        mutable[key] = (mutable[key] ?: 0f) + weight
        if (mutable.size <= maxSize) return mutable
        return mutable.entries.sortedByDescending { it.value }.take(maxSize)
            .associateTo(LinkedHashMap()) { it.key to it.value }
    }

    private fun bumpInt(map: Map<String, Int>, key: String, maxSize: Int): Map<String, Int> {
        val mutable = LinkedHashMap(map)
        mutable[key] = (mutable[key] ?: 0) + 1
        if (mutable.size <= maxSize) return mutable
        return mutable.entries.sortedByDescending { it.value }.take(maxSize)
            .associateTo(LinkedHashMap()) { it.key to it.value }
    }

    private fun decayMap(map: Map<String, Float>, factor: Float, maxSize: Int): Map<String, Float> {
        if (map.isEmpty()) return map
        val out = LinkedHashMap<String, Float>()
        for ((k, v) in map) {
            val nv = v * factor
            if (nv >= MIN_MAP_WEIGHT) out[k] = nv
        }
        if (out.size <= maxSize) return out
        return out.entries.sortedByDescending { it.value }.take(maxSize)
            .associateTo(LinkedHashMap()) { it.key to it.value }
    }

    private fun latencyBucket(latencyMs: Long): String = when {
        latencyMs < 60_000L -> "<1m"
        latencyMs < 300_000L -> "1-5m"
        latencyMs < 1_800_000L -> "5-30m"
        latencyMs < 7_200_000L -> "30m-2h"
        else -> ">2h"
    }

    companion object {
        const val DECAY_HALF_LIFE_DAYS = 60f
        const val MAX_STYLE_WEIGHT = 40f
        const val IMPORT_WEIGHT = 0.5f
        const val MAX_PATTERN_ENTRIES = 10
        const val MAX_LAUGHTER_ENTRIES = 6
        const val MAX_EMOJI_ENTRIES = 12
        const val MAX_OPENER_ENTRIES = 8
        const val MAX_VOCAB_WORDS = 150
        const val MAX_VOCAB_PHRASES = 40
        const val MAX_INTENT_ENTRIES = 12
        const val MAX_CONTEXT_KEYS = 12
        const val MIN_MAP_WEIGHT = 0.05f
        const val MAX_LATENCY_MS = 24L * 60 * 60 * 1000
        const val DAY_MS = 86_400_000L
    }
}
