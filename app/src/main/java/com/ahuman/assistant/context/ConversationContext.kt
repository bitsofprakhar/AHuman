package com.ahuman.assistant.context

import com.ahuman.assistant.ai.SensitivityAssessment
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConversationIntent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** State of the AI suggestion for one pending exchange. */
sealed interface SuggestionState {
    /** No suggestion requested (e.g. manual learning mode). */
    data object None : SuggestionState

    /** Generation is in progress. */
    data object Generating : SuggestionState

    /** A suggestion is ready. [text] lives in memory only. */
    data class Ready(
        val text: String,
        val source: SuggestionSource,
        val generationId: Long,
        val latencyMs: Long,
    ) : SuggestionState

    /** No suggestion is available; manual reply is still possible. */
    data class Unavailable(val reason: SuggestionUnavailableReason) : SuggestionState
}

/**
 * Temporary, in-memory context for one incoming message / reply exchange.
 *
 * Holds raw incoming text and any private draft or suggestion strictly in
 * memory, bounded by TTL and entry count. Nothing here is ever persisted,
 * logged or included in diagnostics. Entries are discarded when the reply is
 * handled, when the session expires, or when learning is paused/revoked/reset.
 */
data class PendingExchange(
    val sessionId: String,
    val contactId: String,
    /** Conversation identity key (e.g. "shortcut:<id>"), memory only. */
    val identityKey: String,
    /** Non-reversible fingerprint of the incoming message (never the text). */
    val messageFingerprint: String,
    /** Raw incoming message — memory only. */
    val incomingText: String,
    val incomingTimestampMs: Long,
    val receivedAtMs: Long,
    val expiresAtMs: Long,
    val assessment: SensitivityAssessment,
    val intent: ConversationIntent,
    /** Language the user prefers for replies ("hi", "en", "hinglish"). */
    val language: String,
    /** True when this exchange must not be learned from (sensitive content). */
    val learningExcluded: Boolean,
    val mode: ContactMode,
    val suggestion: SuggestionState = SuggestionState.None,
    /** Private draft generated in manual mode (never shown to the user). */
    val privateDraft: String? = null,
    /** Monotonic id of the latest generation request for this exchange. */
    val generationId: Long = 0L,
    val needsUserInputReason: String? = null,
    val groundedFactIds: List<String> = emptyList(),
    /** Number of times the user asked to regenerate the suggestion. */
    val regenerationCount: Int = 0,
    /** True when the suggestion was already rejected / regenerated (counts once per exchange). */
    val rejectionRecorded: Boolean = false,
    /** True when the suggestion was shown to the user and counted as shown. */
    val suggestionCountedAsShown: Boolean = false,
) {
    val hasPrivateDraft: Boolean get() = !privateDraft.isNullOrBlank()

    val readySuggestion: SuggestionState.Ready?
        get() = suggestion as? SuggestionState.Ready

    /** Incoming message without the per-exchange context fields, for fingerprinting. */
    fun incomingMessage(): com.ahuman.assistant.notification.IncomingMessage =
        com.ahuman.assistant.notification.IncomingMessage("", incomingText, incomingTimestampMs)

    /** Non-reversible fingerprint matching the one used by MessageDeduper for this message. */
    fun fingerprint(): String =
        com.ahuman.assistant.notification.MessageDeduper.fingerprint(identityKey, incomingMessage())
}

class ConversationContextStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = MAX_ENTRIES,
) {
    private data class HistoryEntry(val text: String, val atMs: Long)

    private val map = ConcurrentHashMap<String, PendingExchange>()
    private val history = ConcurrentHashMap<String, ArrayDeque<HistoryEntry>>()
    private val _exchanges = MutableStateFlow<Map<String, PendingExchange>>(emptyMap())

    /** Read-only snapshot of live exchanges for the in-app review screen. */
    val exchanges: StateFlow<Map<String, PendingExchange>> = _exchanges.asStateFlow()

    /** Appends a short context line ("Them: …" / "You: …") in memory only, bounded per contact. */
    fun appendHistory(contactId: String, line: String) {
        val trimmed = line.trim().take(300)
        if (trimmed.isEmpty()) return
        synchronized(history) {
            val deque = history.getOrPut(contactId) { ArrayDeque() }
            deque.addLast(HistoryEntry(trimmed, clock()))
            while (deque.size > MAX_HISTORY_LINES) deque.removeFirst()
        }
    }

    fun historyFor(contactId: String): List<String> {
        val now = clock()
        synchronized(history) {
            val deque = history[contactId] ?: return emptyList()
            while (deque.isNotEmpty() && now - deque.first().atMs >= ttlMs) deque.removeFirst()
            if (deque.isEmpty()) {
                history.remove(contactId)
                return emptyList()
            }
            return deque.map { it.text }
        }
    }

    fun clearHistory(contactId: String? = null) {
        synchronized(history) {
            if (contactId == null) history.clear() else history.remove(contactId)
        }
    }

    fun put(exchange: PendingExchange): PendingExchange {
        pruneExpired()
        if (!map.containsKey(exchange.sessionId) && map.size >= maxEntries) {
            // Evict the oldest exchange to stay bounded during notification bursts.
            map.values.minByOrNull { it.receivedAtMs }?.let { map.remove(it.sessionId) }
        }
        map[exchange.sessionId] = exchange
        publish()
        return exchange
    }

    fun get(sessionId: String): PendingExchange? {
        val e = map[sessionId] ?: return null
        if (clock() >= e.expiresAtMs) {
            map.remove(sessionId, e)
            publish()
            return null
        }
        return e
    }

    fun update(sessionId: String, transform: (PendingExchange) -> PendingExchange): PendingExchange? {
        val current = get(sessionId) ?: return null
        val updated = transform(current)
        if (map.replace(sessionId, current, updated)) {
            publish()
            return updated
        }
        return map[sessionId]
    }

    fun remove(sessionId: String): PendingExchange? {
        val removed = map.remove(sessionId)
        if (removed != null) publish()
        return removed
    }

    fun removeByContact(contactId: String): List<PendingExchange> {
        val removed = map.values.filter { it.contactId == contactId }
        for (e in removed) map.remove(e.sessionId, e)
        if (removed.isNotEmpty()) publish()
        return removed
    }

    fun clear() {
        map.clear()
        clearHistory()
        publish()
    }

    /** Drops expired exchanges. Returns how many were removed. */
    fun pruneExpired(): Int {
        val now = clock()
        var count = 0
        for (e in map.values) {
            if (now >= e.expiresAtMs && map.remove(e.sessionId, e)) count++
        }
        if (count > 0) publish()
        return count
    }

    fun activeCount(): Int {
        pruneExpired()
        return map.size
    }

    fun activeForContact(contactId: String): PendingExchange? {
        pruneExpired()
        return map.values.filter { it.contactId == contactId }.maxByOrNull { it.receivedAtMs }
    }

    fun snapshot(): Map<String, PendingExchange> {
        pruneExpired()
        return map.toMap()
    }

    private fun publish() {
        _exchanges.value = map.toMap()
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 10 * 60 * 1000L
        const val MAX_ENTRIES = 32
        const val MAX_HISTORY_LINES = 4
    }
}
