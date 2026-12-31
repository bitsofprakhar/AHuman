package com.ahuman.assistant.learning

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON (de)serialisation of [LearningProfile]. The encoded string is always
 * encrypted before it reaches disk. Decoding is defensive: unknown or missing
 * fields fall back to neutral defaults so a profile written by an older build
 * never crashes the app.
 */
object LearningProfileCodec {

    fun encode(p: LearningProfile): String {
        val json = JSONObject()
        json.put("v", p.version)
        json.put("contactId", p.contactId)
        json.put("mode", p.mode.name)
        json.put("totalExamples", p.totalExamples)
        json.put("manualExamples", p.manualExamples)
        json.put("importedExamples", p.importedExamples)
        json.put("sensitiveSkipped", p.sensitiveSkipped)

        json.put("style", JSONObject().apply {
            put("weight", p.style.weight.toDouble())
            put("avgChars", p.style.avgChars.toDouble())
            put("avgWords", p.style.avgWords.toDouble())
            put("formality", p.style.formality.toDouble())
            put("emojiPerMessage", p.style.emojiPerMessage.toDouble())
            put("emojiMessageRate", p.style.emojiMessageRate.toDouble())
            put("lowercaseRatio", p.style.lowercaseRatio.toDouble())
            put("exclamationRate", p.style.exclamationRate.toDouble())
            put("questionRate", p.style.questionRate.toDouble())
            put("ellipsisRate", p.style.ellipsisRate.toDouble())
            put("periodEndRate", p.style.periodEndRate.toDouble())
            put("punctuationDensity", p.style.punctuationDensity.toDouble())
            put("friendliness", p.style.friendliness.toDouble())
            put("humour", p.style.humour.toDouble())
            put("directness", p.style.directness.toDouble())
        })

        json.put("languageMix", JSONObject().apply {
            put("hi", p.languageMix.hi.toDouble())
            put("en", p.languageMix.en.toDouble())
            put("hinglish", p.languageMix.hinglish.toDouble())
        })

        json.put("patterns", JSONObject().apply {
            put("greetings", encodeMap(p.patterns.greetings))
            put("acknowledgements", encodeMap(p.patterns.acknowledgements))
            put("closers", encodeMap(p.patterns.closers))
            put("laughter", encodeMap(p.patterns.laughter))
            put("emoji", encodeMap(p.patterns.emoji))
            put("commonOpeners", encodeMap(p.patterns.commonOpeners))
        })

        json.put("intents", JSONObject().apply {
            p.intents.forEach { (key, value) ->
                put(key, JSONObject().apply {
                    put("count", value.count)
                    put("avgChars", value.avgChars.toDouble())
                    put("avgEmoji", value.avgEmoji.toDouble())
                    put("formality", value.formality.toDouble())
                    put("usesQuestion", value.usesQuestion.toDouble())
                })
            }
        })

        json.put("timing", JSONObject().apply {
            put("avgReplyLatencyMs", p.timing.avgReplyLatencyMs.toDouble())
            put("replyBuckets", encodeMap(p.timing.replyBuckets))
            put("activeHours", JSONArray().apply { p.timing.activeHours.forEach { put(it.toDouble()) } })
        })

        json.put("vocab", JSONObject().apply {
            put("words", encodeMap(p.vocab.words))
            put("phrases", encodeMap(p.vocab.phrases))
        })

        json.put("corrections", JSONObject().apply {
            put("suggestionsShown", p.corrections.suggestionsShown)
            put("accepted", p.corrections.accepted)
            put("edited", p.corrections.edited)
            put("rejected", p.corrections.rejected)
            put("regenerated", p.corrections.regenerated)
            put("ignored", p.corrections.ignored)
            put("avgEditSimilarity", p.corrections.avgEditSimilarity.toDouble())
            put("recentOutcomes", JSONArray().apply { p.corrections.recentOutcomes.forEach { put(it) } })
        })

        json.put("shadow", JSONObject().apply {
            put("draftsGenerated", p.shadow.draftsGenerated)
            put("draftsFailed", p.shadow.draftsFailed)
            put("evaluated", p.shadow.evaluated)
            put("avgOverall", p.shadow.avgOverall.toDouble())
            put("avgSemantic", p.shadow.avgSemantic.toDouble())
            put("avgLength", p.shadow.avgLength.toDouble())
            put("avgTone", p.shadow.avgTone.toDouble())
            put("avgEmoji", p.shadow.avgEmoji.toDouble())
            put("avgIntent", p.shadow.avgIntent.toDouble())
            put("languageMatchRate", p.shadow.languageMatchRate.toDouble())
            put("languageCounts", encodeIntMap(p.shadow.languageCounts))
            put("intentCounts", encodeIntMap(p.shadow.intentCounts))
            put("lastEvaluatedAtMs", p.shadow.lastEvaluatedAtMs)
        })

        json.put("confidence", JSONObject().apply {
            put("successSum", p.confidence.successSum.toDouble())
            put("weight", p.confidence.weight.toDouble())
            put("totalOutcomes", p.confidence.totalOutcomes)
            put("lastConfidence", p.confidence.lastConfidence.toDouble())
            put("lastComputedAtMs", p.confidence.lastComputedAtMs)
        })

        json.put("automation", JSONObject().apply {
            put("totalSent", p.automation.totalSent)
            put("lastSentAtMs", p.automation.lastSentAtMs)
            put("sentDay", p.automation.sentDay)
            put("sentToday", p.automation.sentToday)
            put("blockedTotal", p.automation.blockedTotal)
            p.automation.lastBlockedReason?.let { put("lastBlockedReason", it) }
        })

        json.put("createdAtMs", p.createdAtMs)
        json.put("lastUpdatedAtMs", p.lastUpdatedAtMs)
        json.put("lastDecayAtMs", p.lastDecayAtMs)
        return json.toString()
    }

    fun decode(raw: String): LearningProfile {
        val json = JSONObject(raw)
        val contactId = json.optString("contactId", "")
        require(contactId.isNotEmpty()) { "missing contactId" }
        val mode = runCatching { ContactMode.valueOf(json.optString("mode", ContactMode.MANUAL_LEARNING.name)) }
            .getOrDefault(ContactMode.MANUAL_LEARNING)
        val styleJson = json.optJSONObject("style") ?: JSONObject()
        val style = StyleStats(
            weight = styleJson.optFloat("weight", 0f),
            avgChars = styleJson.optFloat("avgChars", 0f),
            avgWords = styleJson.optFloat("avgWords", 0f),
            formality = styleJson.optFloat("formality", 0.5f),
            emojiPerMessage = styleJson.optFloat("emojiPerMessage", 0f),
            emojiMessageRate = styleJson.optFloat("emojiMessageRate", 0f),
            lowercaseRatio = styleJson.optFloat("lowercaseRatio", 0.5f),
            exclamationRate = styleJson.optFloat("exclamationRate", 0f),
            questionRate = styleJson.optFloat("questionRate", 0f),
            ellipsisRate = styleJson.optFloat("ellipsisRate", 0f),
            periodEndRate = styleJson.optFloat("periodEndRate", 0f),
            punctuationDensity = styleJson.optFloat("punctuationDensity", 0f),
            friendliness = styleJson.optFloat("friendliness", 0.5f),
            humour = styleJson.optFloat("humour", 0.2f),
            directness = styleJson.optFloat("directness", 0.5f),
        )
        val langJson = json.optJSONObject("languageMix") ?: JSONObject()
        val languageMix = LanguageMix(
            hi = langJson.optFloat("hi", 0f),
            en = langJson.optFloat("en", 0f),
            hinglish = langJson.optFloat("hinglish", 0f),
        )
        val patJson = json.optJSONObject("patterns") ?: JSONObject()
        val patterns = PatternStats(
            greetings = decodeMap(patJson.optJSONObject("greetings")),
            acknowledgements = decodeMap(patJson.optJSONObject("acknowledgements")),
            closers = decodeMap(patJson.optJSONObject("closers")),
            laughter = decodeMap(patJson.optJSONObject("laughter")),
            emoji = decodeMap(patJson.optJSONObject("emoji")),
            commonOpeners = decodeMap(patJson.optJSONObject("commonOpeners")),
        )
        val intents = LinkedHashMap<String, IntentStyle>()
        json.optJSONObject("intents")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val o = obj.optJSONObject(key) ?: continue
                intents[key] = IntentStyle(
                    count = o.optInt("count", 0),
                    avgChars = o.optFloat("avgChars", 0f),
                    avgEmoji = o.optFloat("avgEmoji", 0f),
                    formality = o.optFloat("formality", 0.5f),
                    usesQuestion = o.optFloat("usesQuestion", 0f),
                )
            }
        }
        val timingJson = json.optJSONObject("timing") ?: JSONObject()
        val hours = ArrayList<Float>()
        timingJson.optJSONArray("activeHours")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 24)) hours += arr.optDouble(i, 0.0).toFloat()
        }
        while (hours.size < 24) hours += 0f
        val timing = TimingStats(
            avgReplyLatencyMs = timingJson.optFloat("avgReplyLatencyMs", 0f),
            replyBuckets = decodeMap(timingJson.optJSONObject("replyBuckets")),
            activeHours = hours,
        )
        val vocabJson = json.optJSONObject("vocab") ?: JSONObject()
        val vocab = VocabStats(
            words = decodeMap(vocabJson.optJSONObject("words")),
            phrases = decodeMap(vocabJson.optJSONObject("phrases")),
        )
        val corrJson = json.optJSONObject("corrections") ?: JSONObject()
        val recent = ArrayList<Boolean>()
        corrJson.optJSONArray("recentOutcomes")?.let { arr ->
            for (i in 0 until minOf(arr.length(), 20)) recent += arr.optBoolean(i, false)
        }
        val corrections = CorrectionStats(
            suggestionsShown = corrJson.optInt("suggestionsShown", 0),
            accepted = corrJson.optInt("accepted", 0),
            edited = corrJson.optInt("edited", 0),
            rejected = corrJson.optInt("rejected", 0),
            regenerated = corrJson.optInt("regenerated", 0),
            ignored = corrJson.optInt("ignored", 0),
            avgEditSimilarity = corrJson.optFloat("avgEditSimilarity", 0f),
            recentOutcomes = recent,
        )
        val shJson = json.optJSONObject("shadow") ?: JSONObject()
        val shadow = ShadowStats(
            draftsGenerated = shJson.optInt("draftsGenerated", 0),
            draftsFailed = shJson.optInt("draftsFailed", 0),
            evaluated = shJson.optInt("evaluated", 0),
            avgOverall = shJson.optFloat("avgOverall", 0f),
            avgSemantic = shJson.optFloat("avgSemantic", 0f),
            avgLength = shJson.optFloat("avgLength", 0f),
            avgTone = shJson.optFloat("avgTone", 0f),
            avgEmoji = shJson.optFloat("avgEmoji", 0f),
            avgIntent = shJson.optFloat("avgIntent", 0f),
            languageMatchRate = shJson.optFloat("languageMatchRate", 0f),
            languageCounts = decodeIntMap(shJson.optJSONObject("languageCounts")),
            intentCounts = decodeIntMap(shJson.optJSONObject("intentCounts")),
            lastEvaluatedAtMs = shJson.optLong("lastEvaluatedAtMs", 0),
        )
        val confJson = json.optJSONObject("confidence") ?: JSONObject()
        val confidence = ConfidenceEvidence(
            successSum = confJson.optFloat("successSum", 0f),
            weight = confJson.optFloat("weight", 0f),
            totalOutcomes = confJson.optInt("totalOutcomes", 0),
            lastConfidence = confJson.optFloat("lastConfidence", 0f),
            lastComputedAtMs = confJson.optLong("lastComputedAtMs", 0),
        )
        val autoJson = json.optJSONObject("automation") ?: JSONObject()
        val automation = AutomationStats(
            totalSent = autoJson.optInt("totalSent", 0),
            lastSentAtMs = autoJson.optLong("lastSentAtMs", 0),
            sentDay = autoJson.optLong("sentDay", 0),
            sentToday = autoJson.optInt("sentToday", 0),
            blockedTotal = autoJson.optInt("blockedTotal", 0),
            lastBlockedReason = autoJson.optString("lastBlockedReason").takeIf { it.isNotBlank() && autoJson.has("lastBlockedReason") },
        )
        return LearningProfile(
            contactId = contactId,
            version = json.optInt("v", 1),
            mode = mode,
            totalExamples = json.optInt("totalExamples", 0),
            manualExamples = json.optInt("manualExamples", 0),
            importedExamples = json.optInt("importedExamples", 0),
            sensitiveSkipped = json.optInt("sensitiveSkipped", 0),
            style = style,
            languageMix = languageMix,
            patterns = patterns,
            intents = intents,
            timing = timing,
            vocab = vocab,
            corrections = corrections,
            shadow = shadow,
            confidence = confidence,
            automation = automation,
            createdAtMs = json.optLong("createdAtMs", 0),
            lastUpdatedAtMs = json.optLong("lastUpdatedAtMs", 0),
            lastDecayAtMs = json.optLong("lastDecayAtMs", 0),
        )
    }

    private fun encodeMap(map: Map<String, Float>): JSONObject {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v.toDouble()) }
        return obj
    }

    private fun decodeMap(obj: JSONObject?): Map<String, Float> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Float>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.optDouble(key, 0.0)
            if (!value.isNaN() && value > 0.0) out[key] = value.toFloat()
        }
        return out
    }

    private fun encodeIntMap(map: Map<String, Int>): JSONObject {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj
    }

    private fun decodeIntMap(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.optInt(key, 0)
            if (value > 0) out[key] = value
        }
        return out
    }

    private fun JSONObject.optFloat(key: String, default: Float): Float {
        if (!has(key) || isNull(key)) return default
        val d = optDouble(key, default.toDouble())
        return if (d.isNaN()) default else d.toFloat()
    }
}
