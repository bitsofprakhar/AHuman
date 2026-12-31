package com.ahuman.assistant.learning

import java.util.Locale

/** Lightweight on-device language classification: hi (Devanagari), hinglish (romanised Hindi), en. */
object LanguageDetector {
    const val HI = "hi"
    const val EN = "en"
    const val HINGLISH = "hinglish"

    private val DEVANAGARI = Regex("[\\u0900-\\u097F]")
    private val LATIN_LETTER = Regex("[A-Za-z]")
    private val WORD = Regex("[A-Za-z]+")

    /**
     * Distinctive romanised Hindi / Hinglish tokens. Ambiguous English words
     * ("to", "me", "do", "par", "main", "hi", "no") are deliberately excluded
     * so normal English chat is not misclassified.
     */
    val HINGLISH_LEXICON: Set<String> = setOf(
        "hai", "hain", "hu", "hoon", "ho", "kya", "kyu", "kyun", "kaise", "kaisa", "kaisi",
        "kaha", "kahan", "kidhar", "kab", "kaun", "kitna", "kitne", "kitni",
        "nahi", "nahin", "nhi", "mat", "haan", "han", "ha", "ji", "yaar", "bhai", "bhaiya",
        "achha", "accha", "achcha", "theek", "thik", "sahi", "galat", "bohot", "bahut", "thoda",
        "zyada", "bhi", "abhi", "aaj", "kal", "parso", "subah", "shaam", "raat", "din",
        "kar", "karo", "karna", "karke", "karunga", "karungi", "karenge", "karta", "karti", "karte",
        "raha", "rahi", "rahe", "gaya", "gayi", "gaye", "aaya", "aayi", "aaye", "jaa", "jao", "jaunga",
        "aana", "aao", "aaunga", "milte", "milenge", "milna", "chalo", "chal", "chalega",
        "bhej", "bhejo", "bheja", "bheji", "dena", "de", "do", "lena", "le", "lo",
        "dekh", "dekho", "dekha", "sun", "suno", "sunna", "bol", "bolo", "bata", "batao", "bataya",
        "samajh", "samjha", "samjho", "pata", "kuch", "koi", "sab", "log", "ghar", "kaam",
        "college", "khana", "pani", "paani", "chai", "baat", "baad", "pehle",
        "phir", "fir", "bas", "sirf", "matlab", "lekin", "agar", "toh", "wala", "wali", "wale",
        "mera", "meri", "mere", "tera", "teri", "tere", "tumhara", "tumhari", "aapka", "aapki",
        "aap", "tum", "mujhe", "mujhko", "tumhe", "tujhe", "aapko", "hum", "humne", "maine",
        "hoga", "hogi", "honge", "tha", "thi", "chahiye", "sakta", "sakti", "sakte",
        "ruk", "ruko", "aaja", "aajao", "chhod", "chodo", "puch", "pooch", "poocha", "mila", "mili",
        "dhanyavaad", "shukriya", "maaf", "kripya", "namaste", "namaskar", "salaam",
        "arre", "oye", "abe", "arey", "haanji", "accha", "hmm", "hn", "hnn", "thoda", "zara",
        "kaisa", "kaisi", "kaisa", "waise", "waisa", "aisa", "aise", "jaldi", "dhire", "seedha",
    )

    fun detect(text: String): String {
        if (text.isBlank()) return EN
        val devanagariChars = DEVANAGARI.findAll(text).count()
        val latinChars = LATIN_LETTER.findAll(text).count()
        val totalLetters = devanagariChars + latinChars
        if (totalLetters == 0) return EN
        val devanagariRatio = devanagariChars.toFloat() / totalLetters
        if (devanagariRatio >= 0.25f) {
            // Devanagari plus a meaningful amount of Latin text is mixed (Hinglish).
            return if (latinChars >= 3 && latinChars.toFloat() / totalLetters >= 0.2f) HINGLISH else HI
        }
        val words = WORD.findAll(text).map { it.value.lowercase(Locale.ROOT) }.toList()
        if (words.isEmpty()) return EN
        val hits = words.count { it in HINGLISH_LEXICON }
        if (hits == 0) return EN
        val ratio = hits.toFloat() / words.size
        return if (hits >= 2 || ratio >= 0.25f) HINGLISH else EN
    }

    fun isDevanagari(text: String): Boolean = DEVANAGARI.containsMatchIn(text)

    fun label(code: String): String = when (code) {
        HI -> "Hindi"
        HINGLISH -> "Hinglish"
        EN -> "English"
        else -> "Unknown"
    }
}

/** Emoji extraction using Unicode code-point ranges (no external data files). */
object EmojiUtil {
    private val EMOJI_RANGES = listOf(
        0x1F300..0x1FAFF,
        0x1F000..0x1F2FF,
        0x2600..0x27BF,
        0x2B00..0x2BFF,
        0x2190..0x21FF,
        0x2300..0x23FF,
    )

    private fun isEmojiBase(cp: Int): Boolean = EMOJI_RANGES.any { cp in it } &&
        // Exclude plain arrows/math symbols that are rarely used as emoji in chat.
        !(cp in 0x2190..0x21FF && cp !in setOf(0x2194, 0x2195, 0x21A9, 0x21AA))

    private fun isModifier(cp: Int): Boolean =
        cp == 0xFE0F || cp == 0xFE0E || cp == 0x20E3 || cp in 0x1F3FB..0x1F3FF

    /** Extracts emoji sequences (including ZWJ sequences, skin tones and variation selectors). */
    fun extract(text: String): List<String> {
        val result = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (isEmojiBase(cp)) {
                val sb = StringBuilder()
                sb.appendCodePoint(cp)
                i += charCount
                while (i < text.length) {
                    val next = text.codePointAt(i)
                    if (next == 0x200D) {
                        // Zero-width joiner: include it and the following code point.
                        val nextCount = Character.charCount(next)
                        i += nextCount
                        if (i < text.length) {
                            val joined = text.codePointAt(i)
                            sb.appendCodePoint(joined)
                            i += Character.charCount(joined)
                        }
                    } else if (isModifier(next)) {
                        sb.appendCodePoint(next)
                        i += Character.charCount(next)
                    } else {
                        break
                    }
                }
                result += sb.toString()
            } else {
                i += charCount
            }
        }
        return result
    }

    fun count(text: String): Int = extract(text).size

    fun hasEmoji(text: String): Boolean = extract(text).isNotEmpty()
}

/** Coarse intent of an incoming message, used for context-dependent reply preferences. */
enum class ConversationIntent(val label: String) {
    GREETING("Greetings"),
    THANKS("Thanks"),
    APOLOGY("Apologies"),
    QUESTION_WHERE("Where-are-you questions"),
    QUESTION_WHEN("When questions"),
    QUESTION_PLAN("Plans / coming?"),
    QUESTION_WHAT("General questions"),
    REQUEST("Requests"),
    INVITE("Invitations"),
    ACKNOWLEDGEMENT("Acknowledgements"),
    STATEMENT("Statements / small talk"),
}

/** Coarse intent of the user's own reply, used by shadow evaluation. */
enum class ReplyIntent {
    ACKNOWLEDGEMENT,
    GREETING,
    THANKS,
    APOLOGY,
    REFUSAL,
    QUESTION,
    PLAN_OR_INVITE,
    STATEMENT,
}

object IntentClassifier {

    private val GREETING = Regex("(?i)^(hi+|hello+|helo+|hey+|heya|namaste|namaskar|gm|gud morning|good morning|good afternoon|good evening|good night|gn|salaam|salam|ram ram|हाय|हैलो|नमस्ते|नमस्कार|शुभ प्रभात|शुभ रात्रि)(\\s+(ji|bhai|yaar|dost|sir|madam|all))?[\\s!.,]*$")
    private val GREETING_START = Regex("(?i)^(hi+|hello+|helo+|hey+|namaste|namaskar|gm|good morning|good afternoon|good evening|salaam|salam|हाय|हैलो|नमस्ते|नमस्कार)(?![\\p{L}])")
    private val THANKS = Regex("(?i)(?<![\\p{L}])(thanks?|thank\\s*(you|u)|thx|thnx|ty|tysm|dhanyavaad|dhanyawad|shukriya|शुक्रिया|धन्यवाद)(?![\\p{L}])")
    private val APOLOGY = Regex("(?i)(?<![\\p{L}])(sorry|sry|soory|maaf|maafi|माफ|माफ़ी)(?![\\p{L}])")
    private val WHERE = Regex("(?i)(?<![\\p{L}])(kaha+n?|kidhar|kahan|where|कहाँ|कहां|किधर)(?![\\p{L}])")
    private val WHEN = Regex("(?i)(?<![\\p{L}])(kab|when|kitne\\s+baje|कब|कितने\\s+बजे)(?![\\p{L}])")
    private val PLAN_WORDS = Regex("(?i)(?<![\\p{L}])(kal|tomorrow|parso|aaj|today|aa?y?ega|aa?y?egi|aa?oge|aa?ogi|aa?ona|aana|coming|plan|programme|program|free\\s+(ho|hai)|milte|milenge|chalega|कल|परसों|आज|आएगा|आएगी|आओगे|आओगी|प्लान|मिलेंगे)(?![\\p{L}])")
    private val QUESTION_WORDS = Regex("(?i)(?<![\\p{L}])(kya|what|kaise|kaisi|kaisa|how|kyu+n?|why|kaun|who|which|konsa|क्या|कैसे|क्यों|कौन)(?![\\p{L}])|\\?|\\u0964")
    private val REQUEST = Regex("(?i)(?<![\\p{L}])(please|plz|pls|plzz|kripya|कृपया|bhej\\s*do|bhejo|bhej\\s*de|send\\s+(me|kar|karo)|kar\\s*do|kar\\s*de|karo\\s*na|help|madad|मदद|batao|bata\\s*do|bata\\s*de|batana|बताओ|दो\\s*ना|कर\\s*दो|भेजो|भेज\\s*दो|khol\\s*do|de\\s*do|dedo)(?![\\p{L}])")
    private val INVITE = Regex("(?i)(?<![\\p{L}])(chalo|chal\\s+chalte|chalein|come|aaja|aa\\s*jao|aa\\s*jana|aao|lets\\s+go|let's\\s+go|let's|milte\\s+hai+n?|milenge|plan\\s+hai|चलो|आओ|आ\\s*जाओ|मिलते\\s+हैं|चलते\\s+हैं)(?![\\p{L}])")
    private val ACK = Regex("(?i)^(ok+|okay+|okk+|k|haan+|han+|hn+|hmm+|hmmm+|thik\\s+hai|theek\\s+hai|thik|theek|achh?a|accha|achcha|done|cool|sure|got\\s+it|right|fine|ji|yes|yeah|yep|yup|no|nahi+n?|nhi|nahin|हाँ|हां|ठीक\\s+है|ठीक|अच्छा|जी|हम्म|ओके|नहीं)(\\s+(ji|yaar|bhai|bro|sir))?[\\s!.,]*$")

    fun classifyIncoming(text: String): ConversationIntent {
        val t = text.trim()
        if (t.isEmpty()) return ConversationIntent.STATEMENT
        val words = t.split(Regex("\\s+"))
        if (THANKS.containsMatchIn(t) && words.size <= 6) return ConversationIntent.THANKS
        if (APOLOGY.containsMatchIn(t) && words.size <= 6) return ConversationIntent.APOLOGY
        if (GREETING.matches(t) || (GREETING_START.containsMatchIn(t) && words.size <= 4)) {
            return ConversationIntent.GREETING
        }
        if (ACK.matches(t) || isEmojiOnly(t)) return ConversationIntent.ACKNOWLEDGEMENT
        if (WHERE.containsMatchIn(t)) return ConversationIntent.QUESTION_WHERE
        if (WHEN.containsMatchIn(t)) return ConversationIntent.QUESTION_WHEN
        if (INVITE.containsMatchIn(t) && !t.contains("?")) return ConversationIntent.INVITE
        if (REQUEST.containsMatchIn(t)) return ConversationIntent.REQUEST
        if (INVITE.containsMatchIn(t)) return ConversationIntent.INVITE
        if (PLAN_WORDS.containsMatchIn(t) && (t.contains("?") || Regex("(?i)(?<![\\p{L}])(aa?y?ega|aa?oge|coming|milte|milenge|chalega|free|plan|आएगा|आओगे|मिलेंगे)").containsMatchIn(t))) {
            return ConversationIntent.QUESTION_PLAN
        }
        if (QUESTION_WORDS.containsMatchIn(t)) return ConversationIntent.QUESTION_WHAT
        return ConversationIntent.STATEMENT
    }

    fun classifyReply(text: String): ReplyIntent {
        val t = text.trim()
        if (t.isEmpty()) return ReplyIntent.STATEMENT
        if (Regex("(?i)^(no+|nahi+n?|nhi|nahin|nope|never|mat|can'?t|cannot|won'?t|नहीं|मत)(\\s+\\p{L}+){0,2}[\\s!.,।]*$").matches(t)) {
            return ReplyIntent.REFUSAL
        }
        if (isEmojiOnly(t) || ACK.matches(t)) return ReplyIntent.ACKNOWLEDGEMENT
        if (GREETING.matches(t) || (GREETING_START.containsMatchIn(t) && t.split(Regex("\\s+")).size <= 3)) {
            return ReplyIntent.GREETING
        }
        if (THANKS.containsMatchIn(t) && t.split(Regex("\\s+")).size <= 6) return ReplyIntent.THANKS
        if (APOLOGY.containsMatchIn(t) && t.split(Regex("\\s+")).size <= 6) return ReplyIntent.APOLOGY
        if (t.contains("?") || QUESTION_WORDS.containsMatchIn(t)) return ReplyIntent.QUESTION
        if (INVITE.containsMatchIn(t) || PLAN_WORDS.containsMatchIn(t)) return ReplyIntent.PLAN_OR_INVITE
        return ReplyIntent.STATEMENT
    }

    fun isEmojiOnly(text: String): Boolean {
        val stripped = text.trim()
        if (stripped.isEmpty()) return false
        val emojis = EmojiUtil.extract(stripped)
        if (emojis.isEmpty()) return false
        val without = emojis.fold(stripped) { acc, e -> acc.replace(e, "") }
        return without.trim().isEmpty()
    }
}

/** Features extracted from one user-authored reply (never persisted raw). */
data class ExtractedFeatures(
    val language: String,
    val charCount: Int,
    val wordCount: Int,
    val sentenceCount: Int,
    val formality: Float,
    val friendliness: Float,
    val humour: Float,
    val directness: Float,
    val emojiCount: Int,
    val emojis: List<String>,
    val hasEmoji: Boolean,
    val lowercaseRatio: Float,
    val exclamationCount: Int,
    val questionCount: Int,
    val hasEllipsis: Boolean,
    val endsWithPeriod: Boolean,
    val punctuationCount: Int,
    val greeting: String?,
    val acknowledgement: String?,
    val closer: String?,
    val laughter: String?,
    val opener: String?,
    val words: List<String>,
    val phrases: List<String>,
    val replyIntent: ReplyIntent,
)

object FeatureExtractor {

    private val FORMAL_MARKERS = Regex("(?i)(?<![\\p{L}])(aap|aapko|aapka|aapki|kripya|dhanyavaad|dhanyawad|shukriya|sir|madam|regards|sincerely|kindly|please|thank\\s*you|would|could|shall|appreciate|ji|आप|आपको|आपका|कृपया|धन्यवाद|जी)(?![\\p{L}])")
    private val CASUAL_MARKERS = Regex("(?i)(?<![\\p{L}])(yaar|bhai|bro|dude|lol|haha+|hehe+|chal|hn+|hmm+|ok+|okay|cool|sup|wassup|arre|oye|abe|bc|mc|wtf|idk|gonna|wanna|tbh|bruh|oye|sun|dekho|यार|भाई|ओए|अरे)(?![\\p{L}])")
    private val SOFTENERS = Regex("(?i)(?<![\\p{L}])(please|plz|maybe|shayad|thoda|zara|can\\s+you|could\\s+you|just|bas|kripya|कृपया|शायद|थोड़ा)(?![\\p{L}])")
    private val LAUGHTER = Regex("(?i)\\b(haha+|hehe+|hihi|lol|lmao|rofl|hahaha|😂|🤣|😆|😅)\\b")
    private val THANKS_PLEASE = Regex("(?i)\\b(thanks?|thank\\s*you|please|plz|sorry|welcome|nice|great|awesome|love|good|❤️?|😊|🙏|🤗|🥰)\\b")
    private val HUMOUR_EMOJI = setOf("😂", "🤣", "😆", "😜", "😝", "😅", "😹", "🙃")

    private val GREETINGS = listOf(
        "hi", "hii", "hiii", "hello", "helo", "hey", "heya", "namaste", "namaskar", "gm",
        "good morning", "good afternoon", "good evening", "good night", "gn", "salaam", "salam",
        "ram ram", "हाय", "हैलो", "नमस्ते", "नमस्कार", "शुभ प्रभात", "शुभ रात्रि",
    )
    private val ACKNOWLEDGEMENTS = listOf(
        "ok", "okay", "okk", "okkk", "k", "haan", "han", "haan ji", "hmm", "hmmm", "hn", "thik hai",
        "theek hai", "thik", "theek", "achha", "accha", "achcha", "done", "cool", "sure", "got it",
        "right", "fine", "ji", "yes", "yeah", "yep", "yup", "no", "nahi", "nahin", "nhi",
        "हाँ", "हां", "ठीक है", "ठीक", "अच्छा", "जी", "हम्म", "ओके", "नहीं", "👍", "👌", "✅", "🙏",
    )
    private val CLOSERS = listOf(
        "bye", "byee", "good night", "goodnight", "gn", "see you", "see ya", "talk later", "ttyl",
        "baad me baat", "baad mein baat", "chalo bye", "chalo", "milte hai", "milte hain",
        "शुभ रात्रि", "अलविदा", "बाय", "फिर मिलते हैं",
    )
    private val LAUGHTER_TOKENS = listOf("haha", "hahaha", "hahahaha", "hehe", "hehehe", "lol", "lmao", "rofl", "hihi")

    private val STOPWORDS = setOf(
        "the", "and", "for", "are", "was", "were", "with", "this", "that", "these", "those",
        "have", "has", "had", "but", "not", "from", "they", "them", "their", "there", "here",
        "what", "when", "where", "which", "who", "how", "why", "can", "will", "would", "could",
        "should", "you", "your", "yours", "i'm", "im", "it's", "its", "is", "am", "be", "been",
        "being", "a", "an", "of", "to", "in", "on", "at", "or", "as", "by", "if", "so", "we",
        "he", "she", "him", "her", "his", "my", "me", "our", "us", "do", "does", "did", "just",
        "very", "too", "also", "then", "than", "now", "about", "into", "over", "after",
        "hai", "hain", "ho", "hu", "hoon", "ka", "ki", "ke", "ko", "se", "me", "mein", "mai",
        "par", "aur", "to", "bhi", "hi", "na", "kya", "ye", "yeh", "wo", "woh", "is", "us", "ek",
        "tha", "thi", "the", "ho", "raha", "rahi", "rahe", "kar", "karo", "karna", "mera", "meri",
        "mere", "tera", "teri", "tere", "tum", "aap", "mujhe", "tumhe", "aapko", "hum", "main",
        "ok", "okay", "haan", "han", "nahi", "nahin", "nhi", "ji", "yaar", "bhai", "bro", "na",
        "और", "है", "हैं", "का", "की", "के", "को", "से", "में", "पर", "भी", "तो", "ही", "ना", "क्या",
        "ये", "यह", "वो", "वह", "एक", "था", "थी", "थे", "मैं", "तुम", "आप", "हम", "नहीं", "हाँ",
    )

    fun extract(text: String): ExtractedFeatures {
        val trimmed = text.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        val language = LanguageDetector.detect(trimmed)
        val emojis = EmojiUtil.extract(trimmed)
        val wordsAll = Regex("[\\p{L}\\p{N}']+").findAll(trimmed).map { it.value }.toList()
        val wordCount = wordsAll.size
        val charCount = trimmed.length
        val sentenceCount = trimmed.split(Regex("[.!?।]+")).count { it.isNotBlank() }.coerceAtLeast(1)

        // Capitalisation style is measured at sentence starts: casual chatters
        // often start every sentence lowercase; formal writers start with a capital.
        val sentenceStarts = trimmed.split(Regex("[.!?।\\n]+"))
            .map { it.trim().firstOrNull { ch -> ch.isLetter() } }
            .filterNotNull()
        val startLower = sentenceStarts.count { it.isLowerCase() }
        val lowercaseRatio = if (sentenceStarts.isEmpty()) 0.5f else startLower.toFloat() / sentenceStarts.size

        val exclamationCount = trimmed.count { it == '!' }
        val questionCount = trimmed.count { it == '?' }
        val hasEllipsis = trimmed.contains("...") || trimmed.contains("…")
        val endsWithPeriod = trimmed.endsWith(".")
        val punctuationCount = trimmed.count { it in ".,!?;:-।…" }

        // ---- tone heuristics ------------------------------------------------
        var formality = 0.5f
        val formalHits = FORMAL_MARKERS.findAll(trimmed).count()
        val casualHits = CASUAL_MARKERS.findAll(trimmed).count()
        if (formalHits > 0) formality += 0.16f * minOf(formalHits, 2)
        if (casualHits > 0) formality -= 0.18f * minOf(casualHits, 2)
        if (emojis.isNotEmpty()) formality -= 0.12f
        if (exclamationCount >= 2) formality -= 0.1f
        if (exclamationCount == 0 && emojis.isEmpty() && lowercaseRatio < 0.9f && charCount > 40 && endsWithPeriod) {
            formality += 0.12f
        }
        if (lowercaseRatio > 0.92f && charCount > 12) formality -= 0.1f
        formality = formality.coerceIn(0f, 1f)

        val hasLaughter = LAUGHTER.containsMatchIn(trimmed) || emojis.any { it in HUMOUR_EMOJI }
        var friendliness = 0.5f
        if (emojis.isNotEmpty()) friendliness += 0.18f
        if (hasLaughter) friendliness += 0.14f
        if (Regex("(?i)\\b(yaar|bhai|bro|friend|dost|dude)\\b").containsMatchIn(trimmed)) friendliness += 0.1f
        if (THANKS_PLEASE.containsMatchIn(trimmed)) friendliness += 0.1f
        if (exclamationCount > 0) friendliness += 0.06f
        friendliness = friendliness.coerceIn(0f, 1f)

        var humour = 0.2f
        if (hasLaughter) humour += 0.32f
        if (emojis.any { it in HUMOUR_EMOJI }) humour += 0.18f
        if (Regex("(?i)(?<![\\p{L}])(joke|meme|funny|mazak|mazaak|मज़ाक|मजाक)(?![\\p{L}])").containsMatchIn(trimmed)) humour += 0.15f
        if (exclamationCount >= 2) humour += 0.08f
        humour = humour.coerceIn(0f, 1f)

        var directness = when {
            wordCount <= 3 -> 0.85f
            wordCount <= 6 -> 0.65f
            wordCount <= 12 -> 0.45f
            else -> 0.25f
        }
        if (SOFTENERS.containsMatchIn(trimmed)) directness -= 0.12f
        if (hasEllipsis) directness -= 0.08f
        directness = directness.coerceIn(0f, 1f)

        // ---- normalised text for pattern matching ---------------------------
        val normalized = normalizeForPatterns(trimmed)
        val greeting = GREETINGS.firstOrNull { matchesPhrase(normalized, it) }
        val acknowledgement = ACKNOWLEDGEMENTS.firstOrNull { matchesPhrase(normalized, it) }
        val closer = CLOSERS.firstOrNull { matchesPhrase(normalized, it) }
        val laughter = LAUGHTER_TOKENS.firstOrNull { Regex("(?i)\\b${it}\\b").containsMatchIn(trimmed) }
            ?: emojis.firstOrNull { it in setOf("😂", "🤣", "😆", "😅") }

        val opener = wordsAll.firstOrNull()?.lowercase(Locale.ROOT)?.trim('.', ',', '!', '?', '…')?.takeIf { it.length in 1..16 }

        // ---- vocabulary candidates ------------------------------------------
        val contentWords = wordsAll
            .map { it.lowercase(Locale.ROOT).trim('\'', '"') }
            .filter { it.length >= 3 && it !in STOPWORDS && it.any(Char::isLetter) }
            .take(40)
        val phrases = ArrayList<String>()
        val simpleWords = wordsAll.map { it.lowercase(Locale.ROOT) }.filter { it.length >= 2 }
        // Only two-word phrases: short habitual collocations, never whole sentences.
        for (i in 0 until simpleWords.size - 1) {
            phrases += "${simpleWords[i]} ${simpleWords[i + 1]}"
        }

        return ExtractedFeatures(
            language = language,
            charCount = charCount,
            wordCount = wordCount,
            sentenceCount = sentenceCount,
            formality = formality,
            friendliness = friendliness,
            humour = humour,
            directness = directness,
            emojiCount = emojis.size,
            emojis = emojis,
            hasEmoji = emojis.isNotEmpty(),
            lowercaseRatio = lowercaseRatio,
            exclamationCount = exclamationCount,
            questionCount = questionCount,
            hasEllipsis = hasEllipsis,
            endsWithPeriod = endsWithPeriod,
            punctuationCount = punctuationCount,
            greeting = greeting,
            acknowledgement = acknowledgement,
            closer = closer,
            laughter = laughter,
            opener = opener,
            words = contentWords,
            phrases = phrases.take(24),
            replyIntent = IntentClassifier.classifyReply(trimmed),
        )
    }

    fun normalizeForPatterns(text: String): String {
        val withoutEmoji = EmojiUtil.extract(text).fold(text) { acc, e -> acc.replace(e, " ") }
        return withoutEmoji.lowercase(Locale.ROOT)
            .replace(Regex("[\\p{Punct}।…]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun matchesPhrase(normalized: String, phrase: String): Boolean =
        normalized == phrase || normalized.startsWith("$phrase ") || normalized.endsWith(" $phrase") ||
            normalized.contains(" $phrase ")
}
