package com.ahuman.assistant.storage

import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentitySource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Metadata about conversations recently observed via WhatsApp notifications.
 *
 * Holds ONLY identity metadata (internal id, identity key, display label,
 * timestamp). It never holds message text. In-memory only; bounded in size.
 */
data class SeenConversation(
    val contactId: String,
    val identityKey: String,
    val source: IdentitySource,
    val displayLabel: String,
    val lastSeenAtMs: Long,
)

class SeenConversationRegistry(private val maxEntries: Int = 50) {
    private val _seen = MutableStateFlow<List<SeenConversation>>(emptyList())
    val seen: StateFlow<List<SeenConversation>> = _seen.asStateFlow()

    @Synchronized
    fun record(identity: ConversationIdentity, displayLabel: String, nowMs: Long) {
        val label = displayLabel.trim()
        if (label.isEmpty()) return
        val entry = SeenConversation(
            contactId = identity.contactId,
            identityKey = identity.key,
            source = identity.source,
            displayLabel = label,
            lastSeenAtMs = nowMs,
        )
        val others = _seen.value.filterNot { it.identityKey == identity.key }
        _seen.value = (listOf(entry) + others).take(maxEntries)
    }

    @Synchronized
    fun remove(identityKey: String) {
        _seen.value = _seen.value.filterNot { it.identityKey == identityKey }
    }

    @Synchronized
    fun clear() {
        _seen.value = emptyList()
    }
}
