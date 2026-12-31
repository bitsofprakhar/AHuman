package com.ahuman.assistant.notification

import android.content.Intent
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.ConversationTitlePolicy

/** Metadata about one currently active notification, used for ambiguity checks. */
data class ActiveConversationHint(
    val notificationKey: String,
    val shortcutId: String?,
    val normalizedTitle: String?,
)

/**
 * Pure conversation identity resolution.
 *
 * - WhatsApp's conversation shortcut id is the stable, preferred identity.
 * - The conversation title is only accepted when:
 *     * it is not a generic/system title (see [ConversationTitlePolicy]), and
 *     * no other active conversation shares that title.
 *   Anything ambiguous is rejected so replies cannot cross conversations.
 */
object ConversationIdentityResolver {

    data class Resolution(
        val identity: ConversationIdentity?,
        val ambiguous: Boolean,
        /** True when no stable id existed and the title was a generic/system title. */
        val genericTitle: Boolean = false,
    )

    fun resolve(
        notificationKey: String,
        shortcutId: String?,
        normalizedTitle: String?,
        activeConversations: List<ActiveConversationHint>,
    ): Resolution {
        val shortcut = shortcutId?.trim()?.takeIf { it.isNotEmpty() }
        if (shortcut != null) {
            // Stable identity: title (even a generic-looking one) is irrelevant.
            return Resolution(ConversationIdentity.create(shortcut, null), ambiguous = false)
        }
        if (normalizedTitle.isNullOrEmpty()) return Resolution(null, ambiguous = false)

        // Generic system titles must never become a conversation identity.
        if (ConversationTitlePolicy.isGenericNormalized(normalizedTitle)) {
            return Resolution(null, ambiguous = false, genericTitle = true)
        }

        val competitors = activeConversations.filter { other ->
            other.notificationKey != notificationKey && other.normalizedTitle == normalizedTitle
        }
        // Another active conversation with the same display name (with or
        // without a shortcut id) makes title-based identity ambiguous.
        if (competitors.isNotEmpty()) {
            return Resolution(null, ambiguous = true)
        }
        return Resolution(
            identity = ConversationIdentity.create(null, normalizedTitle),
            ambiguous = false,
        )
    }
}

/** Extract text reply results from our non-exported receiver's intent. */
object ReplyInputExtractor {
    fun extract(intent: Intent, expectedKeys: List<String>): String? {
        val results = android.app.RemoteInput.getResultsFromIntent(intent) ?: return null
        for (key in expectedKeys) {
            val value = results.getCharSequence(key)?.toString()
            if (!value.isNullOrBlank()) return value
        }
        return null
    }
}
