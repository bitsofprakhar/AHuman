package com.ahuman.assistant.model

import java.security.MessageDigest
import java.util.Locale

/**
 * How a conversation's internal identity was derived.
 *
 * [SHORTCUT_ID] is a stable, platform-provided conversation identifier
 * (Notification.getShortcutId()) and is preferred.
 *
 * [CONVERSATION_TITLE] is derived from the notification's conversation title
 * and is only used when no stable identifier exists and the title is
 * unambiguous among currently active conversations.
 */
enum class IdentitySource {
    SHORTCUT_ID,
    CONVERSATION_TITLE,
}

/** Confidence associated with how a contact's conversation identity was matched. */
enum class IdentityConfidence {
    /** Stable platform-provided conversation identifier. */
    HIGH,

    /** Conservative title-based fallback (no stable identifier available). */
    LOW,
}

/**
 * Internal, stable conversation identity. Never derived from a raw sender name
 * alone when a stable identifier is available, and never shown to the user as
 * a contact name.
 */
data class ConversationIdentity(
    /** Internal key, e.g. "shortcut:<id>" or "title:<normalized title>". */
    val key: String,
    val source: IdentitySource,
    /** Internal contact identifier derived from [key]. */
    val contactId: String,
) {
    companion object {
        fun create(shortcutId: String?, normalizedTitle: String?): ConversationIdentity? {
            val shortcut = shortcutId?.trim()?.takeIf { it.isNotEmpty() }
            return when {
                shortcut != null -> fromKey("shortcut:$shortcut", IdentitySource.SHORTCUT_ID)
                !normalizedTitle.isNullOrEmpty() -> fromKey("title:$normalizedTitle", IdentitySource.CONVERSATION_TITLE)
                else -> null
            }
        }

        fun fromKey(key: String, source: IdentitySource): ConversationIdentity =
            ConversationIdentity(key = key, source = source, contactId = ContactIds.fromIdentityKey(key))
    }
}

/** Deterministic, non-reversible internal contact identifiers. */
object ContactIds {
    fun fromIdentityKey(identityKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identityKey.toByteArray(Charsets.UTF_8))
        val hex = buildString(16) {
            for (i in 0 until 8) {
                append(HEX[(digest[i].toInt() shr 4) and 0x0F])
                append(HEX[digest[i].toInt() and 0x0F])
            }
        }
        return "ct_$hex"
    }

    private val HEX = "0123456789abcdef".toCharArray()
}

fun normalizeConversationTitle(title: String): String =
    title.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

/**
 * Titles that belong to WhatsApp's own system/aggregate notifications rather
 * than a conversation. Such a title must never be used as a conversation
 * identity on its own (it would merge unrelated chats).
 *
 * Deliberately conservative: legitimate saved contact names — including
 * names like "Unknown", "Me", "Home" or "Work" — are NOT in this list.
 */
object ConversationTitlePolicy {
    private val GENERIC_TITLES = setOf(
        "whatsapp",
        "whatsapp web",
        "whatsapp business",
        "new message",
        "new messages",
        "message",
        "messages",
        "checking for new messages",
        "connecting",
        "syncing",
        "backing up",
        "backup complete",
        "group summary",
        "muted chat updates",
        "tap to connect",
    )

    fun isGenericNormalized(normalizedTitle: String?): Boolean =
        normalizedTitle != null && normalizedTitle in GENERIC_TITLES
}

/**
 * Per-contact communication preferences for future personalised AI phases
 * (Phase 4+). Phase 2 defines and persists the structure but does not learn
 * or populate values automatically.
 */
data class ContactPreferences(
    /** Preferred tone label, e.g. "casual", "warm", "direct". */
    val preferredTone: String? = null,
    /** 0 = casual … 1 = formal. */
    val formality: Float? = null,
    /** Language codes/tags, e.g. "en", "hi", "hinglish". */
    val languages: Set<String> = emptySet(),
    /** 0 = never … 1 = frequent emoji use. */
    val emojiUsage: Float? = null,
    /** "short", "medium" or "long". */
    val replyLength: String? = null,
    /** Rolling personalisation score (Phase 6); 0..1, not a calibrated probability. */
    val personalisationConfidence: Float? = null,
    /** Number of evaluated interactions contributing to the profile. */
    val evaluatedInteractions: Int = 0,
) {
    val isEmpty: Boolean
        get() = preferredTone == null && formality == null && languages.isEmpty() &&
            emojiUsage == null && replyLength == null && personalisationConfidence == null &&
            evaluatedInteractions == 0
}

/**
 * A persisted, independent profile for one authorised conversation.
 * Permissions default to disabled until explicitly enabled by the user.
 */
data class ContactProfile(
    /** Internal deterministic id derived from the conversation identity key. */
    val id: String,
    /** Identity key, e.g. "shortcut:<id>" or "title:<normalized title>". Stored encrypted. */
    val identityKey: String,
    val identitySource: IdentitySource,
    /** User-approved display label. Stored encrypted. */
    val displayLabel: String,
    /** True once the user has explicitly authorised this conversation. */
    val authorised: Boolean = true,
    /** Learning permission: gates our interactive notification and reply capture. */
    val learningEnabled: Boolean = false,
    /** Per-contact pause: when true, processing is skipped regardless of learning. */
    val paused: Boolean = false,
    /** Latest display name observed from WhatsApp notifications (for rename detection). */
    val lastObservedLabel: String? = null,
    /** True when WhatsApp's observed name differs from [displayLabel] and awaits user confirmation. */
    val nameChangePending: Boolean = false,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val authorisedAtMs: Long? = null,
    val lastSeenAtMs: Long? = null,
    /** Reserved for future personalised AI phases. */
    val preferences: ContactPreferences = ContactPreferences(),
) {
    val identityConfidence: IdentityConfidence
        get() = if (identitySource == IdentitySource.SHORTCUT_ID) IdentityConfidence.HIGH else IdentityConfidence.LOW

    /** True when per-contact permissions allow processing (global pause is checked separately). */
    val allowsProcessing: Boolean
        get() = authorised && learningEnabled && !paused

    /** Short, human-readable internal reference shown in the management UI. */
    val shortRef: String
        get() = id.removePrefix("ct_").take(6)
}
