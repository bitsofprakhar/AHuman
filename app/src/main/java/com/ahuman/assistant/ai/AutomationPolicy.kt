package com.ahuman.assistant.ai

import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConversationIntent
import com.ahuman.assistant.learning.LearningProfile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class AutomationDecision { ALLOW, BLOCK }

data class AutomationAssessment(
    val decision: AutomationDecision,
    val reasonCode: String,
    val userExplanation: String,
)

/**
 * Safety policy for Limited Automation Mode. Automation is opt-in per contact,
 * off by default, and only allows short, low-risk, routine acknowledgements
 * when every gate passes. Anything uncertain or consequential is blocked and
 * must be handled manually.
 */
object AutomationPolicy {

    /** High-risk incoming categories (matched on incoming text). */
    private val FINANCIAL = Regex(
        "(?i)(?<![\\p{L}])(paisa|paise|money|rupee|rupees|rs|inr|rupay|transfer|payment|paytm|gpay|phonepe|upi|account|bank|emi|loan|refund|salary|bill|fees|invoice|balance|debit|credit|otp|upi\\s+pin|पैसा|पैसे|रुपये|ट्रांसफर|पेमेंट|भेज|बैंक|खाता)(?![\\p{L}])"
    )
    private val CREDENTIALS = Regex("(?i)(?<![\\p{L}])(otp|password|pin|cvv|cvv\\s+number|card\\s+number|aadhaar|aadhar|pan|kyc|username|login|verification\\s+code|security\\s+code|पासवर्ड|पिन|ओटीपी|आधार)(?![\\p{L}])")
    private val LOCATION_REQUEST = Regex("(?i)(?<![\\p{L}])(kaha+n?|kidhar|where\\s+(are|r)\\s+(you|u)|location|ghar\\s+kaha|address|pata\\s+kya|कहाँ|कहां|पता|लोकेशन)(?![\\p{L}])")
    private val MEDICAL = Regex("(?i)(?<![\\p{L}])(medicine|dawa|dawai|doctor|hospital|pain|dard|fever|bukhar|sick|bimar|tablet|dose|report|blood|test|surgery|operation|clinic|दवा|डॉक्टर|अस्पताल|बीमार|दर्द|बुखार)(?![\\p{L}])")
    private val EMERGENCY = Regex("(?i)(?<![\\p{L}])(emergency|urgent|accident|help\\s+me|police|ambulance|fire|danger|bachao|बचाओ|इमरजेंसी|आपातकाल|दुर्घटना|मदद)(?![\\p{L}])")
    private val LEGAL = Regex("(?i)(?<![\\p{L}])(legal|lawyer|court|police\\s+complaint|fir|contract|agreement|case|sue|notice|sign\\s+the|power\\s+of\\s+attorney|कानून|कोर्ट|अदालत)(?!\\w)")
    private val RELATIONSHIP = Regex("(?i)(?<![\\p{L}])(breakup|break\\s+up|divorce|dating|girlfriend|boyfriend|shaadi|marriage|rishta|gussa|angry|naraaz|naraz|sorry\\s+bol|maafi|fight|ladai|bhool\\s+gaya|hate\\s+you|love\\s+you|i\\s+miss\\s+you|miss\\s+you|रिश्ता|शादी|गुस्सा|नाराज़|माफ़ी|झगड़ा)(?![\\p{L}])")
    private val SENSITIVE_PERSONAL = Regex("(?i)(?<![\\p{L}])(salary|income|weight|age|birthday|dob|address|phone\\s+number|personal|private|secret|password|वज़न|उम्र|पता|फोन\\s+नंबर|निजी|गोपनीय)(?![\\p{L}])")
    private val FACTUAL_CLAIM = Regex("(?i)\\b(did\\s+you|did\\s+u|have\\s+you|kya\\s+tune|tune\\s+kya|kya\\s+aapne|when\\s+did|kab\\s+kya|where\\s+did|kaha\\s+tha|kaha\\s+thi|news|price|rate|cost|kitne\\s+ka|kitne\\s+ki|kaun\\s+jeeta|winner|match\\s+result|score|result\\s+kya|election|weather|mausam)\\b")
    private val PROMISE = Regex("(?i)(?<![\\p{L}])(will\\s+you|can\\s+you|could\\s+you|would\\s+you|kya\\s+tum|kya\\s+aap|karoge|karogi|karunga|karungi|aaoge|aaogi|aayega|aayegi|promise|vada|vaada|pakka|confirm|book|ticket|buy|la\\s+do|le\\s+do|de\\s+do|kar\\s+do|manage|arrange|हाँ\\s*करोगे|करोगे|करोगी|आओगे|आओगी|वादा|पक्का)(?![\\p{L}])")
    private val UNAMBIGUOUS_ROUTINE = Regex(
        "(?i)^(hi+|hii+|hello+|helo+|hey+|gm|good\\s+morning|good\\s+night|gn|namaste|namaskar|shubh\\s+ratri|thank(s|\\s+you|\\s+u)?|thx|ty|dhanyavaad|shukriya|dhanyawad|ok+|okay+|okk+|thik\\s+hai|theek\\s+hai|thik|theek|done|cool|sure|fine|got\\s+it|great|nice|good|awesome|haan+|han+|hmm+|hn+|achh?a|accha|achcha|👍+|👌+|🙏+|✅+|😊+|🙂+|😂+|🤣+|❤️+|🥰+|😁+|😄+|😀+|😃+|😍+)[\\s!.,]*$|^(हाय|हैलो|नमस्ते|नमस्कार|शुभ\\s+प्रभात|शुभ\\s+रात्रि|धन्यवाद|शुक्रिया|ठीक\\s+है|ठीक|अच्छा|जी|हाँ|हां)[\\s!,।]*$"
    )
    private val GROUP_LIKE = Regex("(?i)(?<![\\p{L}])(everyone|all\\s+of\\s+you|guys|dosto|doston|sab\\s+log|group\\s+me|sabko|सभी|सबको|दोस्तों)(?![\\p{L}])")

    /** Contacts with ambiguous/low-confidence identity must never be automated. */
    fun assess(
        incomingText: String,
        intent: ConversationIntent,
        profile: LearningProfile,
        confidencePercent: Int,
        readyForAssisted: Boolean,
        automationMasterEnabled: Boolean,
        globalPaused: Boolean,
        mode: ContactMode,
        identityHighConfidence: Boolean,
        nowMs: Long,
    ): AutomationAssessment {
        fun block(code: String, msg: String) = AutomationAssessment(AutomationDecision.BLOCK, code, msg)
        if (globalPaused) return block("global_paused", "Global pause is on.")
        if (mode != ContactMode.LIMITED_AUTOMATION) return block("mode_not_automation", "Limited automation is not enabled for this contact.")
        if (!automationMasterEnabled) return block("master_switch_off", "The automation master switch is off.")
        if (!identityHighConfidence) return block("identity_not_stable", "This contact's identity is not a stable conversation ID.")
        if (!readyForAssisted) return block("insufficient_evidence", "Not enough evidence yet: more evaluated examples are needed.")
        if (confidencePercent < AUTOMATION_MIN_CONFIDENCE) {
            return block("confidence_too_low", "Confidence must be at least $AUTOMATION_MIN_CONFIDENCE% (currently $confidencePercent%).")
        }
        if (profile.totalExamples < AUTOMATION_MIN_EXAMPLES) {
            return block("few_examples", "At least $AUTOMATION_MIN_EXAMPLES learned examples are required.")
        }
        if (profile.shadow.evaluated < AUTOMATION_MIN_SHADOW_EVALS) {
            return block("few_shadow_evaluations", "More private draft evaluations are required.")
        }
        val recent = profile.corrections.recentOutcomes.takeLast(RECENT_WINDOW)
        if (recent.isNotEmpty() && recent.count { it }.toFloat() / recent.size < RECENT_ACCEPTANCE_MIN) {
            return block("recent_acceptance_low", "Recent suggestion acceptance is too low.")
        }
        val t = incomingText.trim()
        if (t.isEmpty()) return block("empty_message", "Empty message.")
        if (t.contains('\n') || t.length > 120) return block("message_too_long", "Message is too long or complex for routine automation.")
        if (SensitiveContentFilter.isSensitive(t)) return block("sensitive_content", "Message contains sensitive content (OTP, financial, credentials, links or personal details).")
        if (FINANCIAL.containsMatchIn(t)) return block("financial", "Financial or payment content.")
        if (CREDENTIALS.containsMatchIn(t)) return block("credentials", "OTP or credential content.")
        if (LOCATION_REQUEST.containsMatchIn(t)) return block("location", "Location question requires your own knowledge.")
        if (MEDICAL.containsMatchIn(t)) return block("medical", "Medical content.")
        if (EMERGENCY.containsMatchIn(t)) return block("emergency", "Possible emergency.")
        if (LEGAL.containsMatchIn(t)) return block("legal", "Legal content.")
        if (RELATIONSHIP.containsMatchIn(t)) return block("relationship", "Relationship-sensitive content.")
        if (SENSITIVE_PERSONAL.containsMatchIn(t)) return block("personal_info", "Sensitive personal information.")
        if (FACTUAL_CLAIM.containsMatchIn(t)) return block("unverified_fact", "Unverified factual question.")
        if (PROMISE.containsMatchIn(t)) return block("promise", "May require a promise or commitment.")
        if (t.contains("?") || t.contains("？")) return block("question", "Questions are never auto-answered.")
        if (GROUP_LIKE.containsMatchIn(t)) return block("group_like", "Looks like a group conversation.")
        // Only routine acknowledgements / greetings / thanks are eligible.
        val allowedIntent = intent == ConversationIntent.GREETING || intent == ConversationIntent.THANKS ||
            intent == ConversationIntent.ACKNOWLEDGEMENT ||
            (intent == ConversationIntent.STATEMENT && t.split(Regex("\\s+")).size <= 4 && !t.contains("?"))
        if (!allowedIntent) return block("intent_not_routine", "Only greetings, thanks, acknowledgements and very short statements are automated.")
        if (!UNAMBIGUOUS_ROUTINE.matches(t) && intent != ConversationIntent.STATEMENT) {
            return block("not_unambiguous_routine", "Message is not a clearly routine one.")
        }
        // Cooldown and daily limits.
        val cooldownMs = COOLDOWN_MS
        if (profile.automation.lastSentAtMs > 0L && nowMs - profile.automation.lastSentAtMs < cooldownMs) {
            return block("cooldown", "Cooldown active after the last automated reply.")
        }
        val day = nowMs / 86_400_000L
        val sentToday = if (profile.automation.sentDay == day) profile.automation.sentToday else 0
        if (sentToday >= MAX_PER_DAY) return block("daily_limit", "Daily automated reply limit reached ($MAX_PER_DAY).")
        return AutomationAssessment(AutomationDecision.ALLOW, "allowed", "Routine low-risk message; all automation gates passed.")
    }

    /** Generation prompt for routine acknowledgement automation. */
    fun routinePrompt(language: String): String = when (language) {
        "hi" -> "Write a very short, natural Hindi (Devanagari) acknowledgement or greeting reply (2 to 6 words)."
        "hinglish" -> "Write a very short, natural Hinglish (Hindi in English letters) acknowledgement or greeting reply (1 to 5 words), like 'Haan bhai, kya haal hai?' or 'Hi, kaise ho?'."
        else -> "Write a very short, natural English acknowledgement or greeting reply (1 to 6 words)."
    }

    /**
     * Appends a one-time automation disclosure so the recipient knows an
     * assistant replied. Never repeated for every message.
     */
    fun discloseIfFirst(text: String, disclosureAlreadySent: Boolean, language: String): String {
        if (disclosureAlreadySent) return text
        return when (language) {
            "hi" -> "$text\n(स्वचालित सहायक उत्तर)"
            "hinglish" -> "$text\n(auto-reply by AHuman assistant)"
            else -> "$text\n(auto-reply by AHuman assistant)"
        }
    }

    /** Duplicate prevention: last automated text hash + time, in memory only. */
    private val recentAutomatedHashes = ConcurrentHashMap<String, Pair<String, Long>>()

    fun isDuplicate(contactId: String, text: String, nowMs: Long): Boolean {
        val normalized = text.trim().lowercase(Locale.ROOT)
        val hash = Integer.toHexString(normalized.hashCode())
        val last = recentAutomatedHashes[contactId] ?: return false
        return last.first == hash && nowMs - last.second < DUPLICATE_WINDOW_MS
    }

    fun remember(contactId: String, text: String, nowMs: Long) {
        val normalized = text.trim().lowercase(Locale.ROOT)
        recentAutomatedHashes[contactId] = Integer.toHexString(normalized.hashCode()) to nowMs
    }

    fun clearMemory() {
        recentAutomatedHashes.clear()
    }

    const val AUTOMATION_MIN_CONFIDENCE = 85
    const val AUTOMATION_MIN_EXAMPLES = 25
    const val AUTOMATION_MIN_SHADOW_EVALS = 10
    const val RECENT_WINDOW = 10
    const val RECENT_ACCEPTANCE_MIN = 0.7f
    const val COOLDOWN_MS = 10 * 60 * 1000L
    const val MAX_PER_DAY = 3
    const val DUPLICATE_WINDOW_MS = 30 * 60 * 1000L
}
