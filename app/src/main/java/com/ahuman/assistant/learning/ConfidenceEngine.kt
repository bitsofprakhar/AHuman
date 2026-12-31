package com.ahuman.assistant.learning

import kotlin.math.sqrt

/**
 * Evidence-based confidence for one contact.
 *
 * Confidence is the Wilson score lower bound of the weighted outcome quality
 * (private draft similarity, suggestion acceptance, edits and rejections),
 * with an explicit sample-size requirement and context diversity requirement
 * before "assisted suggestion readiness" is reached. Receiving messages
 * without an evaluated outcome never increases confidence.
 */
object ConfidenceEngine {

    /** 90% one-sided normal quantile — deliberately conservative. */
    const val Z = 1.2816

    /** Minimum decayed evidence weight required for readiness. */
    const val MIN_EVIDENCE_WEIGHT = 20f

    /** Minimum distinct incoming contexts in which drafts were evaluated. */
    const val MIN_CONTEXT_DIVERSITY = 3

    /** Half-life for outcome evidence decay: confidence follows recent history. */
    const val EVIDENCE_HALF_LIFE_DAYS = 90f

    const val DEFAULT_TARGET_PERCENT = 80

    fun wilsonLowerBound(successes: Double, n: Double, z: Double = Z): Double {
        if (n <= 0.0 || successes <= 0.0) return 0.0
        val p = (successes / n).coerceIn(0.0, 1.0)
        val z2 = z * z
        val denom = 1.0 + z2 / n
        val centre = p + z2 / (2.0 * n)
        val margin = z * sqrt(p * (1.0 - p) / n + z2 / (4.0 * n * n))
        return ((centre - margin) / denom).coerceIn(0.0, 1.0)
    }

    /** Adds one evaluated outcome with quality in 0..1, applying time decay first. */
    fun addOutcome(evidence: ConfidenceEvidence, quality: Float, nowMs: Long): ConfidenceEvidence {
        val decayed = decayEvidence(evidence, nowMs)
        val q = quality.coerceIn(0f, 1f)
        val sum = decayed.successSum + q
        val weight = decayed.weight + 1f
        val confidence = wilsonLowerBound(sum.toDouble(), weight.toDouble()).toFloat()
        return ConfidenceEvidence(
            successSum = sum,
            weight = weight,
            totalOutcomes = evidence.totalOutcomes + 1,
            lastConfidence = confidence,
            lastComputedAtMs = nowMs,
        )
    }

    fun decayEvidence(evidence: ConfidenceEvidence, nowMs: Long): ConfidenceEvidence {
        if (evidence.weight <= 0f || evidence.lastComputedAtMs <= 0L) return evidence
        val elapsedDays = ((nowMs - evidence.lastComputedAtMs).coerceAtLeast(0L)) / DAY_MS.toFloat()
        if (elapsedDays < 0.01f) return evidence
        val factor = Math.pow(0.5, (elapsedDays / EVIDENCE_HALF_LIFE_DAYS).toDouble()).toFloat()
        return evidence.copy(
            successSum = evidence.successSum * factor,
            weight = evidence.weight * factor,
            lastConfidence = wilsonLowerBound((evidence.successSum * factor).toDouble(), (evidence.weight * factor).toDouble()).toFloat(),
            lastComputedAtMs = nowMs,
        )
    }

    fun confidenceOf(profile: LearningProfile, nowMs: Long): Float {
        val ev = decayEvidence(profile.confidence, nowMs)
        if (ev.weight <= 0f) return 0f
        return wilsonLowerBound(ev.successSum.toDouble(), ev.weight.toDouble()).toFloat()
    }

    fun summarize(profile: LearningProfile, nowMs: Long, targetPercent: Int): LearningSummary {
        val target = targetPercent.coerceIn(30, 95)
        val ev = decayEvidence(profile.confidence, nowMs)
        val confidence = confidenceOf(profile, nowMs)
        val percent = (confidence * 100f).toInt().coerceIn(0, 100)
        val weight = ev.weight
        val diversity = profile.shadow.intentCounts.size
        val enoughSamples = weight >= MIN_EVIDENCE_WEIGHT
        val enoughDiversity = diversity >= MIN_CONTEXT_DIVERSITY
        val ready = confidence * 100f >= target && enoughSamples && enoughDiversity

        val label = when {
            ev.totalOutcomes == 0 || weight <= 0f -> "No evidence yet"
            confidence < 0.2f -> "Very low"
            confidence < 0.4f -> "Low"
            confidence < 0.6f -> "Moderate"
            confidence < 0.8f -> "Good"
            else -> "High"
        }

        val areas = buildList {
            if (ev.totalOutcomes == 0) {
                add("No evaluated examples yet. Install the AI model and reply manually so AHuman can privately draft replies and compare them with yours.")
            } else {
                if (!enoughSamples) add("More evaluated examples needed (${weight.toInt()}/${MIN_EVIDENCE_WEIGHT.toInt()}).")
                if (!enoughDiversity) add("More varied conversation contexts needed (${diversity}/${MIN_CONTEXT_DIVERSITY}).")
            }
            if (profile.totalExamples < 10) {
                add("Keep replying manually so your style profile grows (${profile.totalExamples}/10 examples).")
            }
            if (profile.shadow.evaluated > 0 && profile.shadow.languageMatchRate < 0.6f) {
                add("Language matching is still weak — keep replying in your usual language.")
            }
            if (profile.shadow.evaluated >= 3 && profile.style.emojiMessageRate >= 0.3f && profile.shadow.avgEmoji < 0.5f) {
                add("Emoji usage in drafts still differs from your style.")
            }
            if (profile.corrections.suggestionsShown >= 5 &&
                (profile.corrections.rejected + profile.corrections.ignored) > (profile.corrections.accepted + profile.corrections.edited)
            ) {
                add("Recent suggestions were often rejected — edits and rejections are being learned.")
            }
            if (profile.corrections.edited >= 3 && profile.corrections.avgEditSimilarity < 0.7f) {
                add("Suggestions often need editing — your corrections are being learned.")
            }
            if (ready) {
                add("Ready for assisted replies. Readiness never enables automation or sends anything automatically.")
            }
            if (isEmpty()) {
                add("Profile is developing well — keep replying normally.")
            }
        }

        val acceptance = profile.corrections.let { c ->
            val decided = c.accepted + c.edited + c.rejected + c.ignored
            if (decided == 0) null else ((c.accepted + c.edited) * 100 / decided)
        }

        val evidenceNote = if (ev.totalOutcomes == 0) {
            "No evaluation history yet. Confidence is based only on evaluated outcomes, not on message counts."
        } else {
            "${ev.totalOutcomes} evaluated outcome(s); effective evidence ${formatOneDecimal(weight)} of ${MIN_EVIDENCE_WEIGHT.toInt()} required. " +
                "Confidence is a conservative lower bound (90% Wilson) and decays over time."
        }

        return LearningSummary(
            confidencePercent = percent,
            confidenceLabel = label,
            readinessPercent = target,
            readyForAssisted = ready,
            examples = profile.totalExamples,
            shadowEvaluations = profile.shadow.evaluated,
            suggestionAcceptancePercent = acceptance,
            dominantLanguage = profile.languageMix.dominant(),
            replyLengthLabel = replyLengthLabel(profile.style.avgChars, profile.totalExamples),
            toneLabel = toneLabel(profile.style),
            areasNeedingLearning = areas,
            evidenceNote = evidenceNote,
        )
    }

    fun toneLabel(style: StyleStats): String = when {
        style.weight <= 0f -> "Not learned yet"
        style.formality >= 0.65f -> "Formal"
        style.friendliness >= 0.68f && style.emojiMessageRate >= 0.2f -> "Warm and expressive"
        style.directness >= 0.7f && style.emojiMessageRate < 0.15f -> "Short and direct"
        style.humour >= 0.55f -> "Playful"
        else -> "Casual"
    }

    fun replyLengthLabel(avgChars: Float, examples: Int): String = when {
        examples <= 0 -> "Not learned yet"
        avgChars <= 30f -> "Short"
        avgChars <= 90f -> "Medium"
        else -> "Detailed"
    }

    private fun formatOneDecimal(v: Float): String {
        val rounded = Math.round(v * 10f) / 10f
        return rounded.toString()
    }

    private const val DAY_MS = 86_400_000L
}
