package com.ahuman.assistant.learning

import kotlin.math.min
import kotlin.math.sqrt

/** Metrics comparing one private AI draft (or suggestion) with the user's actual reply. */
data class ShadowEvaluation(
    val overall: Float,
    val semantic: Float,
    val languageMatch: Boolean,
    val tone: Float,
    val lengthScore: Float,
    val emojiScore: Float,
    val intentMatch: Boolean,
    val draftLanguage: String,
    val replyLanguage: String,
)

/**
 * Lightweight, deterministic comparison between a generated draft and the
 * user's real reply. No embeddings or network calls: token, bigram and
 * character-trigram statistics plus style features extracted on-device.
 */
object ShadowEvaluator {

    private val TOKEN = Regex("[\\p{L}\\p{N}]+")

    fun evaluate(draft: String, actualReply: String): ShadowEvaluation {
        val d = draft.trim()
        val a = actualReply.trim()
        val draftFeatures = FeatureExtractor.extract(d)
        val replyFeatures = FeatureExtractor.extract(a)

        val semantic = semanticSimilarity(d, a)
        val languageMatch = draftFeatures.language == replyFeatures.language
        val tone = (0.7f * (1f - kotlin.math.abs(draftFeatures.formality - replyFeatures.formality)) +
            0.3f * (1f - kotlin.math.abs(draftFeatures.lowercaseRatio - replyFeatures.lowercaseRatio))).coerceIn(0f, 1f)
        val lengthScore = lengthScore(d.length, a.length)
        val emojiScore = emojiScore(draftFeatures.emojis, replyFeatures.emojis)
        val intentMatch = draftFeatures.replyIntent == replyFeatures.replyIntent

        val languageScore = if (languageMatch) 1f else 0f
        val intentScore = if (intentMatch) 1f else 0f
        var overall = 0.45f * semantic + 0.15f * languageScore + 0.12f * tone +
            0.10f * lengthScore + 0.08f * emojiScore + 0.10f * intentScore
        if (!languageMatch) overall *= 0.75f
        return ShadowEvaluation(
            overall = overall.coerceIn(0f, 1f),
            semantic = semantic,
            languageMatch = languageMatch,
            tone = tone,
            lengthScore = lengthScore,
            emojiScore = emojiScore,
            intentMatch = intentMatch,
            draftLanguage = draftFeatures.language,
            replyLanguage = replyFeatures.language,
        )
    }

    /** Combined lexical similarity in 0..1. */
    fun semanticSimilarity(a: String, b: String): Float {
        val tokensA = tokens(a)
        val tokensB = tokens(b)
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
        val uni = multisetDice(tokensA, tokensB)
        val biA = bigrams(tokensA)
        val biB = bigrams(tokensB)
        val bi = if (biA.isEmpty() || biB.isEmpty()) uni else multisetDice(biA, biB)
        val chars = trigramCosine(normalizeChars(a), normalizeChars(b))
        return (0.5f * uni + 0.25f * bi + 0.25f * chars).coerceIn(0f, 1f)
    }

    /** 1.0 for identical text, 0.0 for completely different text (character Levenshtein). */
    fun editSimilarity(a: String, b: String): Float {
        val x = normalizeChars(a)
        val y = normalizeChars(b)
        if (x.isEmpty() && y.isEmpty()) return 1f
        val maxLen = maxOf(x.length, y.length)
        if (maxLen == 0) return 1f
        val dist = levenshtein(x, y)
        return (1f - dist.toFloat() / maxLen).coerceIn(0f, 1f)
    }

    fun lengthScore(aLen: Int, bLen: Int): Float {
        val maxLen = maxOf(aLen, bLen)
        if (maxLen == 0) return 1f
        return min(aLen, bLen).toFloat() / maxLen
    }

    fun emojiScore(a: List<String>, b: List<String>): Float {
        if (a.isEmpty() && b.isEmpty()) return 1f
        if (a.isEmpty() || b.isEmpty()) return 0.25f
        val countScore = 1f - (kotlin.math.abs(a.size - b.size).toFloat() / maxOf(a.size, b.size))
        val overlap = multisetDice(a, b)
        return (0.6f * countScore + 0.4f * overlap).coerceIn(0f, 1f)
    }

    private fun tokens(text: String): List<String> =
        TOKEN.findAll(text.lowercase()).map { it.value }.toList()

    private fun bigrams(tokens: List<String>): List<String> =
        if (tokens.size < 2) emptyList() else (0 until tokens.size - 1).map { "${tokens[it]} ${tokens[it + 1]}" }

    private fun multisetDice(a: List<String>, b: List<String>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        val countsA = HashMap<String, Int>()
        for (t in a) countsA[t] = (countsA[t] ?: 0) + 1
        var overlap = 0
        val countsB = HashMap<String, Int>()
        for (t in b) countsB[t] = (countsB[t] ?: 0) + 1
        for ((key, countB) in countsB) {
            val countA = countsA[key] ?: 0
            overlap += min(countA, countB)
        }
        return (2f * overlap) / (a.size + b.size)
    }

    private fun normalizeChars(text: String): String =
        text.lowercase().replace(Regex("\\s+"), " ").trim()

    private fun trigramCosine(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        val ta = trigrams(a)
        val tb = trigrams(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (v in ta.values) na += v * v
        for (v in tb.values) nb += v * v
        val (small, large) = if (ta.size <= tb.size) ta to tb else tb to ta
        for ((k, v) in small) {
            val other = large[k] ?: continue
            dot += v * other
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom == 0.0) 0f else (dot / denom).toFloat().coerceIn(0f, 1f)
    }

    private fun trigrams(s: String): Map<String, Double> {
        if (s.length < 3) return mapOf(s to 1.0)
        val map = HashMap<String, Double>()
        for (i in 0..s.length - 3) {
            val key = s.substring(i, i + 3)
            map[key] = (map[key] ?: 0.0) + 1.0
        }
        return map
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.length]
    }
}
