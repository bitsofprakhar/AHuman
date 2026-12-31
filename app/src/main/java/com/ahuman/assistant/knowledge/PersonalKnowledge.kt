package com.ahuman.assistant.knowledge

import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.learning.LanguageDetector
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class FactCategory(val title: String, val hint: String) {
    STATUS("Current status / location", "e.g. value \"Room\" — used for \"Kaha hai?\" questions"),
    AVAILABILITY("Availability", "e.g. \"Free after 6pm\" or \"Busy till evening\""),
    ROUTINE("Routine / schedule", "e.g. \"College Mon–Fri, 9am–4pm\""),
    NAME("Name / nickname", "How you are known"),
    COLLEGE("College", "Your college or university"),
    PROFESSION("Profession", "What you do"),
    INTERESTS("Interests", "Things you enjoy"),
    LANGUAGES("Preferred languages", "e.g. Hinglish, English, Hindi"),
    CUSTOM("Custom fact", "Anything else you want AHuman to know"),
}

/**
 * A user-controlled personal fact. Encrypted at rest; may expire and may be
 * restricted to specific contacts.
 */
data class PersonalFact(
    val id: String,
    val category: FactCategory,
    val label: String,
    val value: String,
    /** Empty = visible to every authorised contact. Otherwise only these contact ids. */
    val contactIds: Set<String> = emptySet(),
    val createdAtMs: Long,
    val updatedAtMs: Long,
    /** Optional expiry for temporary facts/status. */
    val expiresAtMs: Long? = null,
) {
    fun isExpired(nowMs: Long): Boolean = expiresAtMs != null && nowMs >= expiresAtMs

    fun isVisibleTo(contactId: String): Boolean = contactIds.isEmpty() || contactId in contactIds

    val visibilityLabel: String
        get() = if (contactIds.isEmpty()) "All authorised contacts" else "${contactIds.size} selected contact(s)"
}

object PersonalKnowledgeCodec {
    fun encode(fact: PersonalFact): String = JSONObject().apply {
        put("id", fact.id)
        put("category", fact.category.name)
        put("label", fact.label)
        put("value", fact.value)
        put("contactIds", JSONArray(fact.contactIds.sorted()))
        put("createdAtMs", fact.createdAtMs)
        put("updatedAtMs", fact.updatedAtMs)
        fact.expiresAtMs?.let { put("expiresAtMs", it) }
    }.toString()

    fun decode(raw: String): PersonalFact {
        val json = JSONObject(raw)
        val contacts = LinkedHashSet<String>()
        json.optJSONArray("contactIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotBlank()) contacts += v
            }
        }
        val category = runCatching { FactCategory.valueOf(json.optString("category")) }
            .getOrDefault(FactCategory.CUSTOM)
        return PersonalFact(
            id = json.optString("id"),
            category = category,
            label = json.optString("label"),
            value = json.optString("value"),
            contactIds = contacts,
            createdAtMs = json.optLong("createdAtMs", 0),
            updatedAtMs = json.optLong("updatedAtMs", 0),
            expiresAtMs = if (json.has("expiresAtMs") && !json.isNull("expiresAtMs")) json.optLong("expiresAtMs") else null,
        )
    }
}

/** Why a grounded answer is or is not available. */
enum class GroundedTopic(val label: String) {
    LOCATION("where you are"),
    SCHEDULE("your schedule or plans"),
    PERSONAL_INFO("a personal detail"),
}

sealed interface GroundedResult {
    /** Deterministic reply built only from user-saved facts. */
    data class Suggestion(val text: String, val source: SuggestionSource, val factIds: List<String>) : GroundedResult

    /** AHuman has no reliable fact, so it asks the user instead of guessing. */
    data class NeedsUserInput(val topic: GroundedTopic, val reason: String, val relatedFact: String? = null) : GroundedResult

    /** Not a personal-information question; use the language model with knowledge context. */
    data object NotApplicable : GroundedResult
}

/**
 * Rule-based grounding for questions that ask about the user's own life
 * (location, schedule, personal details). This is intentionally NOT presented
 * as AI: suggestions carry [SuggestionSource.PERSONAL_KNOWLEDGE] and are
 * derived only from facts the user saved. When no reliable fact exists the
 * engine asks the user for input rather than inventing an answer.
 */
object GroundedReplyEngine {

    private val LOCATION_QUESTION = Regex(
        "(?i)(?<![\\p{L}])(kaha+n?\\s+(hai|ho|hu|hain|hai\\s+tu|hai\\s+tum|ho\\s+tum|ho\\s+aap)|kidhar\\s+(hai|ho|hain)|where\\s+(are\\s+you|r\\s+u|are\\s+u)|tu\\s+kaha|tum\\s+kaha|aap\\s+kaha|कहाँ\\s*(हो|है|हैं)|कहां\\s*(हो|है|हैं))(?![\\p{L}])"
    )
    private val LOCATION_SHORT = Regex("(?i)^(kaha+n?|kidhar|where|कहाँ|कहां)[\\s?!.]*$")
    private val SCHEDULE_QUESTION = Regex(
        "(?i)(?<![\\p{L}])(kal|tomorrow|parso|aaj|today|kab|when|kitne\\s+baje|aa?y?ega|aa?y?egi|aa?oge|aa?ogi|coming|free\\s+(ho|hai|hoge|hoga)|milte|milenge|chalega|plan|busy|free|कल|परसों|आज|कब|आएगा|आएगी|आओगे|आओगी|फ्री|मिलेंगे|प्लान)(?![\\p{L}])")
    private val SCHEDULE_STRONG = Regex(
        "(?i)(?<![\\p{L}])(kab|when|kitne\\s+baje|aa?y?ega|aa?y?egi|aa?oge|aa?ogi|coming|free\\s+(ho|hai|hoge|hoga|hu|hoon)|milte|milenge|chalega|plan\\s+hai|busy\\s+(ho|hai|hoge)|कब|कितने\\s+बजे|आएगा|आएगी|आओगे|आओगी|फ्री\\s+(हो|है)|मिलेंगे)(?![\\p{L}])"
    )
    private val NAME_QUESTION = Regex("(?i)(?<![\\p{L}])(mera\\s+naam|my\\s+name|मेरा\\s+नाम|naam\\s+kya|name\\s+kya)(?![\\p{L}])")
    private val COLLEGE_QUESTION = Regex("(?i)(?<![\\p{L}])(kaun\\s*se\\s*college|which\\s+college|konsa\\s+college|kaha+n?\\s+(padhta|padhti|padhte|study)|where\\s+do\\s+i\\s+study|college\\s+kaun|mera\\s+college|मेरा\\s+कॉलेज|कौन\\s*से\\s*कॉलेज)(?![\\p{L}])")
    private val PROFESSION_QUESTION = Regex("(?i)(?<![\\p{L}])(kya\\s+karta|kya\\s+karti|kya\\s+karte|what\\s+do\\s+i\\s+do|mera\\s+kaam|my\\s+profession|my\\s+job|क्या\\s+करता|क्या\\s+करती|मेरा\\s+काम)(?![\\p{L}])")
    private val INTERESTS_QUESTION = Regex("(?i)(?<![\\p{L}])(mere\\s+interest|my\\s+interests|mujhe\\s+kya\\s+pasand|what\\s+do\\s+i\\s+like|meri\\s+pasand|मेरी\\s+पसंद|मुझे\\s+क्या\\s+पसंद)(?![\\p{L}])")

    fun isPersonalQuestion(text: String): Boolean =
        LOCATION_QUESTION.containsMatchIn(text) || LOCATION_SHORT.matches(text.trim()) ||
            isScheduleQuestion(text) || NAME_QUESTION.containsMatchIn(text) ||
            COLLEGE_QUESTION.containsMatchIn(text) || PROFESSION_QUESTION.containsMatchIn(text) ||
            INTERESTS_QUESTION.containsMatchIn(text)

    private fun isScheduleQuestion(text: String): Boolean =
        SCHEDULE_QUESTION.containsMatchIn(text) && (text.contains("?") || SCHEDULE_STRONG.containsMatchIn(text))

    /**
     * @param language preferred reply language ("hi", "en", "hinglish").
     */
    fun respond(
        incomingText: String,
        language: String,
        contactId: String,
        facts: List<PersonalFact>,
        nowMs: Long,
    ): GroundedResult {
        val text = incomingText.trim()
        if (text.isEmpty()) return GroundedResult.NotApplicable
        val active = facts.filter { !it.isExpired(nowMs) && it.isVisibleTo(contactId) && it.value.isNotBlank() }

        // ---- where are you? --------------------------------------------------
        if (LOCATION_QUESTION.containsMatchIn(text) || LOCATION_SHORT.matches(text)) {
            val statusFact = active
                .filter { it.category == FactCategory.STATUS || it.category == FactCategory.AVAILABILITY }
                .sortedByDescending { it.updatedAtMs }
                .firstOrNull()
            if (statusFact == null) {
                return GroundedResult.NeedsUserInput(
                    GroundedTopic.LOCATION,
                    "AHuman doesn't know where you are right now, so it won't guess. Set your current status or write the reply yourself.",
                )
            }
            return GroundedResult.Suggestion(
                text = locationReply(statusFact.value.trim(), language),
                source = SuggestionSource.PERSONAL_KNOWLEDGE,
                factIds = listOf(statusFact.id),
            )
        }

        // ---- personal detail questions ---------------------------------------
        if (NAME_QUESTION.containsMatchIn(text)) {
            val fact = active.firstOrNull { it.category == FactCategory.NAME || it.label.contains("name", ignoreCase = true) && it.category == FactCategory.CUSTOM }
                ?: return GroundedResult.NeedsUserInput(GroundedTopic.PERSONAL_INFO, "AHuman has no saved name fact for you.")
            return GroundedResult.Suggestion(nameReply(fact.value.trim(), language), SuggestionSource.PERSONAL_KNOWLEDGE, listOf(fact.id))
        }
        if (COLLEGE_QUESTION.containsMatchIn(text)) {
            val fact = active.firstOrNull { it.category == FactCategory.COLLEGE }
                ?: return GroundedResult.NeedsUserInput(GroundedTopic.PERSONAL_INFO, "AHuman has no saved college fact for you.")
            return GroundedResult.Suggestion(collegeReply(fact.value.trim(), language), SuggestionSource.PERSONAL_KNOWLEDGE, listOf(fact.id))
        }
        if (PROFESSION_QUESTION.containsMatchIn(text)) {
            val fact = active.firstOrNull { it.category == FactCategory.PROFESSION }
                ?: return GroundedResult.NeedsUserInput(GroundedTopic.PERSONAL_INFO, "AHuman has no saved profession fact for you.")
            return GroundedResult.Suggestion(professionReply(fact.value.trim(), language), SuggestionSource.PERSONAL_KNOWLEDGE, listOf(fact.id))
        }
        if (INTERESTS_QUESTION.containsMatchIn(text)) {
            val fact = active.firstOrNull { it.category == FactCategory.INTERESTS }
                ?: return GroundedResult.NeedsUserInput(GroundedTopic.PERSONAL_INFO, "AHuman has no saved interests fact for you.")
            return GroundedResult.Suggestion(interestsReply(fact.value.trim(), language), SuggestionSource.PERSONAL_KNOWLEDGE, listOf(fact.id))
        }

        // ---- schedule / plans ------------------------------------------------
        if (isScheduleQuestion(text)) {
            val keywords = keywordsOf(text)
            val matching = active.filter { fact ->
                fact.category == FactCategory.ROUTINE || fact.category == FactCategory.AVAILABILITY ||
                    fact.category == FactCategory.STATUS
            }.filter { fact ->
                val haystack = (fact.label + " " + fact.value).lowercase(Locale.ROOT)
                keywords.any { haystack.contains(it) }
            }.sortedByDescending { it.updatedAtMs }

            val direct = matching.firstOrNull { fact ->
                fact.category == FactCategory.STATUS && looksLikeFirstPersonReply(fact.value)
            }
            if (direct != null) {
                return GroundedResult.Suggestion(direct.value.trim(), SuggestionSource.PERSONAL_KNOWLEDGE, listOf(direct.id))
            }
            val related = matching.firstOrNull()
            return GroundedResult.NeedsUserInput(
                topic = GroundedTopic.SCHEDULE,
                reason = "AHuman won't invent a commitment. Write the reply yourself" +
                    if (related != null) " — your saved info: \"${related.label}: ${related.value}\"." else ".",
                relatedFact = related?.let { "${it.label}: ${it.value}" },
            )
        }

        return GroundedResult.NotApplicable
    }

    /** Facts visible to [contactId] and not expired, formatted for the model prompt. */
    fun buildKnowledgeContext(facts: List<PersonalFact>, contactId: String, nowMs: Long, maxChars: Int = 600): String {
        val lines = facts
            .filter { !it.isExpired(nowMs) && it.isVisibleTo(contactId) && it.value.isNotBlank() }
            .sortedBy { it.category.ordinal }
            .map { "${it.label.trim().ifEmpty { it.category.title }}: ${it.value.trim()}" }
        if (lines.isEmpty()) return ""
        val sb = StringBuilder()
        for (line in lines) {
            if (sb.length + line.length + 1 > maxChars) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        return sb.toString()
    }

    private fun keywordsOf(text: String): List<String> {
        val stop = setOf(
            "kya", "hai", "hain", "ho", "tum", "aap", "tu", "kal", "aaj", "tomorrow", "today",
            "aaega", "aayega", "aaogi", "aaoge", "aayegi", "coming", "will", "you", "are", "the",
            "and", "for", "with", "college", "ka", "ki", "ke", "me", "mein", "par", "se", "ko",
            "free", "busy", "plan", "plans", "program", "programme", "milte", "milenge", "chalega",
            "kab", "when", "kitne", "baje", "aana", "aao", "aa", "jao", "ho", "hoga", "hogi",
        )
        return Regex("[\\p{L}]{3,}").findAll(text.lowercase(Locale.ROOT))
            .map { it.value }
            .filter { it !in stop }
            .distinct()
            .take(6)
            .toList()
    }

    private fun looksLikeFirstPersonReply(value: String): Boolean {
        val v = value.lowercase(Locale.ROOT)
        val markers = listOf(
            " hu", " hoon", " hoon.", " jaunga", " aaunga", " karunga", " rahunga", " rahungi",
            "i'm", "i am", "i will", "i'll", "i can", "i have", "i'm free", "free hu", "free hoon",
            "busy hu", "busy hoon", "hu ", "hoon ", "हूँ", "हूं", "जाऊंगा", "आऊंगा", "रहूंगा",
        )
        val trimmed = v.trim()
        return markers.any { trimmed.contains(it) || trimmed == it.trim() } ||
            trimmed.startsWith("haan") || trimmed.startsWith("yes") || trimmed.startsWith("nahi") || trimmed.startsWith("no")
    }

    private fun locationReply(value: String, language: String): String {
        val v = value.trim().trimEnd('.', '।')
        val lower = v.lowercase(Locale.ROOT)
        return when (language) {
            LanguageDetector.EN -> when {
                lower.startsWith("i'm") || lower.startsWith("i am") || lower.startsWith("at ") || lower.startsWith("in ") -> {
                    if (lower.startsWith("i'm") || lower.startsWith("i am")) v else "I'm $v"
                }
                else -> "I'm at $v"
            }
            LanguageDetector.HI -> when {
                v.contains("पर") || v.contains("में") -> "$v हूँ"
                else -> "$v पर हूँ"
            }
            else -> when {
                lower.contains(" pe ") || lower.startsWith("pe ") || lower.endsWith(" pe") ||
                    lower.contains(" mein ") || lower.contains(" me ") || lower.startsWith("me ") -> "$v hu"
                lower.startsWith("at ") || lower.startsWith("in ") -> "${v.substringAfter(' ')} pe hu"
                lower.startsWith("i'm ") || lower.startsWith("i am ") -> "${v.substringAfter(' ')} pe hu"
                else -> "$v pe hu"
            }
        }
    }

    private fun nameReply(value: String, language: String): String = when (language) {
        LanguageDetector.EN -> "My name is $value"
        LanguageDetector.HI -> "मेरा नाम $value है"
        else -> "Mera naam $value hai"
    }

    private fun collegeReply(value: String, language: String): String = when (language) {
        LanguageDetector.EN -> "I study at $value"
        LanguageDetector.HI -> "मैं $value में पढ़ता हूँ"
        else -> "Main $value me padhta hu"
    }

    private fun professionReply(value: String, language: String): String = when (language) {
        LanguageDetector.EN -> "I work as $value"
        LanguageDetector.HI -> "मैं $value हूँ"
        else -> "Main $value hu"
    }

    private fun interestsReply(value: String, language: String): String = when (language) {
        LanguageDetector.EN -> "I'm into $value"
        LanguageDetector.HI -> "मुझे $value पसंद है"
        else -> "Mujhe $value pasand hai"
    }
}
