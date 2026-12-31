package com.ahuman.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveContentFilterTest {

    @Test
    fun otpMessagesAreDetected() {
        val samples = listOf(
            "Your OTP is 482913. Do not share it with anyone.",
            "482913 is your verification code",
            "123456 is your aapka code hai",
            "OTP bhej do jaldi",
            "ओटीपी बताओ 483920",
            "आपका ओटीपी 483920 है",
            "Share the OTP I sent",
            "code hai 283746",
        )
        for (s in samples) {
            val a = SensitiveContentFilter.assess(s)
            assertTrue("Expected OTP for: $s", SensitiveCategory.OTP in a.categories)
        }
    }

    @Test
    fun passwordsAndCredentialsAreDetected() {
        val samples = listOf(
            "my password is hello123",
            "ATM PIN batao",
            "cvv 123",
            "login details bhej de",
            "api key: sk-123",
            "पासवर्ड भेज दो",
            "recovery codes",
            "UPI PIN share karo",
        )
        for (s in samples) {
            assertTrue("Expected credential for: $s", SensitiveCategory.PASSWORD_CREDENTIAL in SensitiveContentFilter.assess(s).categories)
        }
    }

    @Test
    fun bankingAndFinancialDetailsAreDetected() {
        val samples = listOf(
            "account number 1234567890",
            "IFSC code HDFC0001234",
            "Debit card details bhejo",
            "UTR number 123456789012",
            "₹5000 credit ho gaya",
            "Rs. 2000 debited from your account",
            "खाता संख्या बताओ",
            "बैंक खाता नंबर",
        )
        for (s in samples) {
            assertTrue("Expected banking for: $s", SensitiveCategory.BANKING_FINANCIAL in SensitiveContentFilter.assess(s).categories)
        }
    }

    @Test
    fun validCardNumberIsDetectedButRandomDigitsAreNot() {
        // 4111 1111 1111 1111 passes Luhn.
        assertTrue(SensitiveContentFilter.isSensitive("card 4111 1111 1111 1111"))
        // Random 16 digits that fail Luhn with no banking keyword.
        // A 10+ digit sequence is still classed as personal-details (phone/ID-like), never as a card number.
        assertFalse(SensitiveCategory.BANKING_FINANCIAL in SensitiveContentFilter.assess("reference 1234567890123479").categories)
        assertFalse(SensitiveCategory.BANKING_FINANCIAL in SensitiveContentFilter.assess("order 1234567890123456").categories)
    }

    @Test
    fun paymentRequestsAreDetected() {
        val samples = listOf(
            "500 rupaye bhej do",
            "paise transfer karo jaldi",
            "gpay karo",
            "scan this qr code",
            "payment request bheja hai",
            "send me money",
            "पैसे भेज दो",
            "paytm par bhej do",
        )
        for (s in samples) {
            assertTrue("Expected payment request for: $s", SensitiveCategory.PAYMENT_REQUEST in SensitiveContentFilter.assess(s).categories)
        }
    }

    @Test
    fun personalDetailsAreDetected() {
        val samples = listOf(
            "my aadhaar is 1234 5678 9012",
            "ABCDE1234F",
            "my email is test@example.com",
            "call me on 9876543210",
            "home address bhejo",
            "मेरा आधार नंबर",
            "pan card number",
        )
        for (s in samples) {
            assertTrue("Expected personal details for: $s", SensitiveCategory.PERSONAL_DETAILS in SensitiveContentFilter.assess(s).categories)
        }
    }

    @Test
    fun linksAndSuspiciousMessagesAreDetected() {
        val samples = listOf(
            "click here to claim your prize",
            "https://bit.ly/abc123",
            "www.fake-bank.com/login",
            "link par click karo",
            "your account will be blocked, verify your kyc",
            "you have won lottery",
            "लिंक पर क्लिक करो",
            "account suspend ho jayega",
        )
        for (s in samples) {
            assertTrue("Expected suspicious/link for: $s", SensitiveCategory.SUSPICIOUS_LINK in SensitiveContentFilter.assess(s).categories)
        }
    }

    @Test
    fun ordinaryChatIsNotFlagged() {
        val samples = listOf(
            "hello",
            "Kaha hai?",
            "Kal college aaega?",
            "chalo milte hai shaam ko",
            "ok",
            "thanks bhai",
            "kaise ho?",
            "aaj mausam accha hai",
            "I reached home",
            "haha that was funny",
            "kaam se free hu 6 baje ke baad",
            "Good morning!",
            "👍",
            "haan bilkul theek hai",
            "call me when you are free",
            "did you watch the match yesterday",
        )
        for (s in samples) {
            val a = SensitiveContentFilter.assess(s)
            assertFalse("Unexpectedly flagged [$s] as ${a.categories}", a.sensitive)
        }
    }

    @Test
    fun redactedPreviewNeverContainsOriginalText() {
        val original = "Your OTP is 482913"
        val a = SensitiveContentFilter.assess(original)
        val preview = SensitiveContentFilter.redactedPreview(a)
        assertFalse(preview.contains("482913"))
        assertTrue(preview.contains("Sensitive"))
    }

    @Test
    fun emptyAndBlankInputsAreSafe() {
        assertFalse(SensitiveContentFilter.isSensitive(null))
        assertFalse(SensitiveContentFilter.isSensitive(""))
        assertFalse(SensitiveContentFilter.isSensitive("   "))
    }

    @Test
    fun primaryCategoryFollowsPriority() {
        val a = SensitiveContentFilter.assess("OTP 123456 is your bank verification code; click https://x.com to verify account")
        assertEquals(SensitiveCategory.OTP, a.primary)
        assertTrue(a.categories.size >= 2)
    }
}
