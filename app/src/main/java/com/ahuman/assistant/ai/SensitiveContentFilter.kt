package com.ahuman.assistant.ai

import java.util.Locale

/** Categories of content that must never be learned from, sent to the model, or auto-replied to. */
enum class SensitiveCategory(val label: String) {
    OTP("OTP / verification code"),
    PASSWORD_CREDENTIAL("password or credentials"),
    BANKING_FINANCIAL("banking or financial details"),
    PAYMENT_REQUEST("payment request"),
    PERSONAL_DETAILS("personal details"),
    SUSPICIOUS_LINK("link or suspicious message"),
}

/** Result of scanning one piece of text. Never contains the scanned text. */
data class SensitivityAssessment(
    val sensitive: Boolean,
    val categories: Set<SensitiveCategory>,
    val primary: SensitiveCategory?,
) {
    /** Short human-readable label safe to show in UI or notifications. */
    val label: String
        get() = primary?.label ?: "Sensitive"

    /** Machine-readable codes for diagnostics (category names only, never content). */
    val codes: List<String>
        get() = categories.map { it.name }.sorted()

    companion object {
        val SAFE = SensitivityAssessment(false, emptySet(), null)
    }
}

/**
 * Deterministic, on-device classifier for sensitive content.
 *
 * It is deliberately conservative: a false positive only means AHuman skips
 * learning / AI for one message (manual replying still works), while a false
 * negative could leak an OTP or bank detail into a preference profile.
 *
 * Covers English, Hindi (Devanagari) and romanised Hindi/Hinglish.
 */
object SensitiveContentFilter {

    private val PRIORITY = listOf(
        SensitiveCategory.OTP,
        SensitiveCategory.PASSWORD_CREDENTIAL,
        SensitiveCategory.BANKING_FINANCIAL,
        SensitiveCategory.PAYMENT_REQUEST,
        SensitiveCategory.PERSONAL_DETAILS,
        SensitiveCategory.SUSPICIOUS_LINK,
    )

    private val OTP_KEYWORDS = Regex(
        "(?i)(?<!\\w)(" +
            "otp|o\\.t\\.p|one[\\s-]?time\\s+(password|passcode|code|pin)|" +
            "verification\\s+(code|pin|number)|verify\\s+(code|pin)|" +
            "security\\s+code|login\\s+code|sign[\\s-]?in\\s+code|confirmation\\s+code|" +
            "authentication\\s+code|auth\\s+code|access\\s+code|" +
            "code\\s+(hai|hain|is|he|aaya|aayi|bheja|bheji|aaya hai)|" +
            "aapka\\s+code|tumhara\\s+code|your\\s+(code|otp)|" +
            "ओटीपी|वेरिफिकेशन\\s*कोड|सत्यापन\\s*कोड|कोड\\s*(है|भेजा|बताओ|डालो)|" +
            "share\\s+(the\\s+)?(otp|code)|otp\\s+(share|bhej|bata|send|daal|dal|batao|bhejo|dedo|do)|" +
            "ओटीपी\\s*(बताओ|भेजो|शेयर)|code\\s+(share|bhej|bata|send|batao|bhejo)" +
            ")(?!\\w)"
    )

    private val OTP_CONTEXT_CODE = Regex("(?i)(?<!\\d)\\d{4,8}(?!\\d)")
    private val OTP_STRONG = Regex(
        "(?i)(?:\\b\\d{4,8}\\b\\s*(?:is\\s+)?(?:your|aapka|tumhara|yeh|ye)\\b[^.\\n]{0,24}\\b(?:otp|code|pin|password)\\b|" +
            "\\b(?:otp|code|pin|password)\\b[^.\\n]{0,16}\\b(?:is|hai|hain|=|:|-)\\s*\\d{4,8}\\b|" +
            "\\b\\d{4,8}\\b\\s*(?:है|हैं)?\\s*(?:आपका|आप)\\s*(?:ओटीपी|कोड|पिन)(?![\\p{L}])|" +
            "(?:ओटीपी|कोड|पिन)\\s*(?:है|:|-)\\s*\\d{4,8}\\b)"
    )

    private val PASSWORD_KEYWORDS = Regex(
        "(?i)(?<!\\w)(" +
            "password|passwd|passcode|pwd|पासवर्ड|पासवर्ड\\s*(है|भेज|बता|डालो)|" +
            "atm\\s+pin|upi\\s+pin|mpin|m-pin|transaction\\s+pin|card\\s+pin|" +
            "cvv|cvc|cid|" +
            "login\\s+(id|details|credentials?)|user\\s?id|username|user\\s+name|" +
            "credentials?|api\\s*key|access\\s+token|secret\\s+key|private\\s+key|" +
            "backup\\s+codes?|recovery\\s+codes?|2fa|two[\\s-]factor|" +
            "pin\\s+(number|code|hai|batao|bhejo|share)|" +
            "पिन\\s*(नंबर|कोड|बताओ|भेजो)|पिन\\s*(है|:)" +
            ")(?!\\w)"
    )

    private val BANKING_KEYWORDS = Regex(
        "(?i)(" +
            "account\\s*(number|no\\.?|num|details)|acc(?:ount)?\\s*(no|num)\\.?|a/c\\s*(no|number|details)?|" +
            "ifsc|micr\\s*code|swift\\s*code|" +
            "debit\\s+card|credit\\s+card|card\\s+number|card\\s+details|" +
            "bank\\s+(account|balance|statement|details|se\\s+paise|mein)|" +
            "net\\s?banking|internet\\s+banking|mobile\\s+banking|" +
            "transaction\\s+(id|number|ref)|utr\\s*(number|no)?|" +
            "debited|credited|emi\\s+(due|amount|bounce)|loan\\s+(account|emi)|" +
            "cheque\\s*(number|no)|passbook|" +
            "खाता\\s*(संख्या|नंबर|संख्या)|बैंक\\s*(खाता|बैलेंस|स्टेटमेंट)|" +
            "आईएफएससी|डेबिट\\s*कार्ड|क्रेडिट\\s*कार्ड|" +
            "paisa\\s+(bhej|bhejo|bheja|transfer|de|do|chahiye|aaya|gaya)|" +
            "paise\\s+(bhej|bhejo|bheja|transfer|de|do|chahiye|aaye|gaye|kat)|" +
            "rupay?e?\\s*(bhej|bhejo|transfer|de|do|chahiye|kat|aaye|gaye)|" +
            "पैसे\\s*(भेज|भेजो|भेजा|ट्रांसफर|दे|दो|चाहिए|आए|गए|कट)|" +
            "रुपये\\s*(भेज|भेजो|ट्रांसफर|दे|दो|चाहिए|आए|गए|कट)|" +
            "(?:\\brs\\.?|\\binr)\\s?\\d|₹\\s?\\d|\\d\\s?(?:rs\\.?|inr|rupees?|रुपये)(?![\\p{L}])|\\d\\s?₹" +
            ")"
    )

    private val PAYMENT_REQUEST_KEYWORDS = Regex(
        "(?i)(" +
            "payment\\s+request|requesting\\s+(money|payment)|pay\\s+me|" +
            "(?:send|transfer|pay|bhej(?:o|do|de|na)?|de\\s+do|do\\s+na)\\s+(?:me\\s+)?(?:some\\s+)?(?:money|paise|paisa|pese|payment|amount|cash|rupees|rs|inr)|" +
            "gpay\\s*(karo|kar|se|pe|number)|google\\s*pay\\s*(karo|kar|se)|phonepe\\s*(karo|kar|se|pe|number)|paytm\\s*(karo|kar|se|pe|number|par)|" +
            "upi\\s*(se|pe|par|karo|kar|id|number|se\\s+bhej)|scan\\s+(this\\s+|the\\s+|ye\\s+)?qr|qr\\s*(code|scan)|" +
            "paisa\\s+(bhej|bhejo|bheja|bhej\\s+do|transfer|de|do)|paise\\s+(bhej|bhejo|bheja|bhej\\s+do|transfer|de|do)|" +
            "पैसे\\s*(भेजो|भेज\\s*दो|भेज|ट्रांसफर|दो|दे)|" +
            "money\\s+(bhej|bhejo|bhej\\s+do|transfer|send|de|do)|" +
            "(?:bhej|bhejo)\\s+(?:do\\s+|de\\s+)?(?:na\\s+)?(?:paise|paisa|money|rupay|rupee|cash)|" +
            "(?:rupay?e?|rupees?|rs|inr|money|paise|paisa|cash)\\s+(?:[0-9]+\\s+)?(?:bhej|bhejo|bhej\\s+do|transfer|send|de|do)|" +
            "upi\\s*(karo|kar\\s+do|se\\s+bhej)|" +
            "account\\s+me\\s*(?:bhej|daal|transfer|send)|khate\\s+me\\s*(?:bhej|daal|transfer|send)" +
            ")"
    )

    private val CARD_NUMBER = Regex("(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)")
    private val AADHAAR = Regex("(?<!\\d)\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}(?!\\d)")
    private val PAN = Regex("\\b[A-Z]{5}\\d{4}[A-Z]\\b")
    private val EMAIL = Regex("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b")
    private val PHONE = Regex("(?<!\\d)(?:\\+?91[\\s-]?)?[6-9]\\d{9}(?!\\d)")
    private val LONG_DIGITS = Regex("(?<!\\d)\\d{10,19}(?!\\d)")

    private val PERSONAL_KEYWORDS = Regex(
        "(?i)(" +
            "aadhaar|aadhar|आधार\\s*(नंबर|संख्या)?|pan\\s*(card|number)|पैन\\s*कार्ड|" +
            "passport\\s*(number|no)|driving\\s+licen[cs]e|voter\\s*id|" +
            "date\\s+of\\s+birth|\\bdob\\b|birth\\s*date|जन्म\\s*तिथि|" +
            "home\\s+address|my\\s+address|ghar\\s+ka\\s+pata|घर\\s*का\\s*पता|पता\\s*(है|बता|भेज)|" +
            "pin\\s*code|pincode|zip\\s*code|पिन\\s*कोड|" +
            "flat\\s*(no|number)|house\\s*(no|number)|sector\\s*\\d|" +
            "bank\\s+account\\s+password|salary\\s+account" +
            ")"
    )

    private val URL = Regex("(?i)(https?://[^\\s]+|www\\.[^\\s]+|\\b[a-z0-9-]{2,}\\.(com|net|org|in|co|io|me|ly|xyz|top|info|club|online|site|shop|app|link|live|cc|ru|tk|ml|ga|cf|gq|biz|pro|icu|vip|win|bid|loan|click|fit|monster|rest|pw)(/[^\\s]*)?\\b)")
    private val SHORTENED_LINKS = Regex(
        "(?i)\\b(bit\\.ly|tinyurl\\.com|t\\.co|goo\\.gl|cutt\\.ly|rb\\.gy|is\\.gd|shorturl\\.at|tiny\\.cc|rebrand\\.ly|ow\\.ly|buff\\.ly|lnkd\\.in|surl\\.li|bl\\.ink|t\\.me|wa\\.me|chat\\.whatsapp\\.com)\\b"
    )
    private val PHISHING_CUES = Regex(
        "(?i)(" +
            "click\\s+(here|the\\s+link|this\\s+link|on\\s+the\\s+link)|link\\s+(par|pe)\\s*(click|khol|open)|" +
            "verify\\s+your\\s+(account|identity|details|number|kyc)|kyc\\s*(update|karo|karna|complete|pending|expire)|" +
            "account\\s+(will\\s+be\\s+)?(blocked|suspended|deactivated|frozen|closed)|" +
            "you\\s+(have\\s+)?won|lottery|lucky\\s+winner|prize\\s+money|free\\s+gift|claim\\s+(now|your|the)|" +
            "urgent\\s+(action|transfer|payment)|act\\s+now|limited\\s+time\\s+offer|" +
            "share\\s+(your\\s+)?otp|send\\s+(me\\s+)?(the\\s+)?otp|otp\\s+(bhej|bata|share|send)|" +
            "ओटीपी\\s*(बताओ|भेजो|शेयर\\s*करो)|लिंक\\s*पर\\s*क्लिक|" +
            "account\\s+suspend\\s*(ho|hoga)|khata\\s+(band|block)|" +
            "inaam|inam\\s+(jeeta|mila)|free\\s+recharge|recharge\\s+free|" +
            "login\\s+karo\\s+link|link\\s+open\\s+karo" +
            ")"
    )

    fun assess(text: String?): SensitivityAssessment {
        if (text.isNullOrBlank()) return SensitivityAssessment.SAFE
        val t = text.trim()
        val lower = t.lowercase(Locale.ROOT)
        val found = LinkedHashSet<SensitiveCategory>()

        // ---- OTP -------------------------------------------------------------
        val otpKeyword = OTP_KEYWORDS.containsMatchIn(t)
        if (otpKeyword && (OTP_CONTEXT_CODE.containsMatchIn(t) || lower.contains("otp") || t.contains("ओटीपी"))) {
            // A keyword mention with a numeric code, or an explicit OTP request/share.
            if (OTP_CONTEXT_CODE.containsMatchIn(t) || Regex("(?i)(share|bhej|bata|send|batao|bhejo|dedo|do|बताओ|भेजो|शेयर)").containsMatchIn(t)) {
                found += SensitiveCategory.OTP
            }
        }
        if (OTP_STRONG.containsMatchIn(t)) found += SensitiveCategory.OTP
        if (Regex("(?i)(?<![\\p{L}])(?:otp|ओटीपी)(?![\\p{L}])").containsMatchIn(t) && Regex("\\d").containsMatchIn(t)) {
            found += SensitiveCategory.OTP
        }

        // ---- Passwords / credentials ----------------------------------------
        if (PASSWORD_KEYWORDS.containsMatchIn(t)) found += SensitiveCategory.PASSWORD_CREDENTIAL

        // ---- Banking / financial --------------------------------------------
        val cardCandidate = CARD_NUMBER.find(t)?.value
        if (cardCandidate != null && looksLikeCardNumber(cardCandidate)) {
            found += SensitiveCategory.BANKING_FINANCIAL
        }
        if (BANKING_KEYWORDS.containsMatchIn(t)) found += SensitiveCategory.BANKING_FINANCIAL

        // ---- Payment requests -----------------------------------------------
        if (PAYMENT_REQUEST_KEYWORDS.containsMatchIn(t)) found += SensitiveCategory.PAYMENT_REQUEST

        // ---- Personal details -----------------------------------------------
        if (EMAIL.containsMatchIn(t) || AADHAAR.containsMatchIn(t) || PAN.containsMatchIn(t) ||
            PHONE.containsMatchIn(t) || LONG_DIGITS.containsMatchIn(t) || PERSONAL_KEYWORDS.containsMatchIn(t)
        ) {
            // A bare 10-digit number is treated as a phone number; 10+ digits never occur in normal chat.
            found += SensitiveCategory.PERSONAL_DETAILS
        }

        // ---- Links / suspicious ---------------------------------------------
        val hasUrl = URL.containsMatchIn(t) || SHORTENED_LINKS.containsMatchIn(t)
        if (hasUrl || PHISHING_CUES.containsMatchIn(t)) {
            found += SensitiveCategory.SUSPICIOUS_LINK
        }

        if (found.isEmpty()) return SensitivityAssessment.SAFE
        val primary = PRIORITY.firstOrNull { it in found }
        return SensitivityAssessment(true, found, primary)
    }

    fun isSensitive(text: String?): Boolean = assess(text).sensitive

    /** Safe notification preview for sensitive messages: never includes the original text. */
    fun redactedPreview(assessment: SensitivityAssessment): String =
        "Sensitive message (${assessment.label}) — preview hidden. Open WhatsApp to view."

    private fun looksLikeCardNumber(candidate: String): Boolean {
        val digits = candidate.filter { it.isDigit() }
        if (digits.length !in 13..19) return false
        // Luhn check dramatically reduces false positives (e.g. long IDs).
        var sum = 0
        var alternate = false
        for (i in digits.indices.reversed()) {
            var n = digits[i] - '0'
            if (alternate) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alternate = !alternate
        }
        return sum % 10 == 0
    }
}
