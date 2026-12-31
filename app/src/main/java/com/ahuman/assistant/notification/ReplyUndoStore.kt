package com.ahuman.assistant.notification

import android.app.PendingIntent
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.session.ReplySession
import java.util.concurrent.ConcurrentHashMap

/**
 * One-step undo of a forwarded reply, strictly in memory. Lets a user who
 * tapped "Send suggestion" by mistake delete that specific WhatsApp message
 * through WhatsApp's own notification "Delete message" action.
 *
 * Nothing here is ever persisted. Entries expire with the reply session TTL
 * and are discarded as soon as they are used, expire, or the app resets.
 */
data class UndoableReply(
    val sessionId: String,
    val contactId: String,
    /** WhatsApp's own delete PendingIntent (verified via [NotificationActionVerifier]). */
    val deletePendingIntent: PendingIntent,
    val createdAtMs: Long,
    val expiresAtMs: Long,
)

class ReplyUndoStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    private val entries = ConcurrentHashMap<String, UndoableReply>()

    fun put(session: ReplySession, deletePendingIntent: PendingIntent) {
        pruneExpired()
        val now = clock()
        entries[session.sessionId] = UndoableReply(
            sessionId = session.sessionId,
            contactId = session.contactId,
            deletePendingIntent = deletePendingIntent,
            createdAtMs = now,
            expiresAtMs = minOf(now + ttlMs, session.expiresAtMs),
        )
    }

    fun get(sessionId: String): UndoableReply? {
        val e = entries[sessionId] ?: return null
        if (clock() >= e.expiresAtMs) {
            entries.remove(sessionId, e)
            return null
        }
        return e
    }

    fun remove(sessionId: String): UndoableReply? = entries.remove(sessionId)

    fun removeByContact(contactId: String) {
        entries.values.removeIf { it.contactId == contactId }
    }

    fun clear() {
        entries.clear()
    }

    fun pruneExpired() {
        val now = clock()
        entries.values.removeIf { now >= it.expiresAtMs }
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 5 * 60 * 1000L
    }
}

/**
 * Keeps WhatsApp's most recent notification per conversation key (plus a
 * bounded map of recent messages) in memory so a newly generated suggestion
 * can be forwarded through the verified reply action even when WhatsApp has
 * already removed its notification from the shade.
 */
data class ReplyTarget(
    val notificationKey: String,
    val replyPendingIntent: PendingIntent,
    val remoteInputs: List<android.app.RemoteInput>,
    val textResultKeys: List<String>,
    val deletePendingIntent: PendingIntent?,
    val capturedAtMs: Long,
    val messageFingerprint: String,
)

class RecentReplyTargets(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = 48,
) {
    private val byConversation = ConcurrentHashMap<String, ReplyTarget>() // identityKey -> last target
    private val byFingerprint = ConcurrentHashMap<String, ReplyTarget>() // message fingerprint -> target

    fun remember(identityKey: String, fingerprint: String, target: ReplyTarget) {
        pruneExpired()
        byConversation[identityKey] = target
        byFingerprint[fingerprint] = target
        if (byFingerprint.size > maxEntries) {
            byFingerprint.entries.sortedBy { it.value.capturedAtMs }.take(byFingerprint.size - maxEntries)
                .forEach { byFingerprint.remove(it.key) }
        }
        if (byConversation.size > maxEntries) {
            byConversation.entries.sortedBy { it.value.capturedAtMs }.take(byConversation.size - maxEntries)
                .forEach { byConversation.remove(it.key) }
        }
    }

    fun forConversation(identityKey: String): ReplyTarget? {
        val t = byConversation[identityKey] ?: return null
        if (clock() - t.capturedAtMs >= ttlMs) {
            byConversation.remove(identityKey, t)
            return null
        }
        return t
    }

    fun forFingerprint(fingerprint: String): ReplyTarget? {
        val t = byFingerprint[fingerprint] ?: return null
        if (clock() - t.capturedAtMs >= ttlMs) {
            byFingerprint.remove(fingerprint, t)
            return null
        }
        return t
    }

    fun removeContact(identityKey: String) {
        byConversation.remove(identityKey)
    }

    fun pruneExpired() {
        val now = clock()
        byConversation.values.removeIf { now - it.capturedAtMs >= ttlMs }
        byFingerprint.values.removeIf { now - it.capturedAtMs >= ttlMs }
    }

    fun clear() {
        byConversation.clear()
        byFingerprint.clear()
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 30 * 60 * 1000L
    }
}

/**
 * Remembers the text of the most recent reply sent for each contact strictly
 * in memory, so an edit of the suggestion can be scored for learning even
 * though the original suggestion itself is never persisted.
 */
data class OriginalSuggestion(
    val text: String,
    val generationId: Long,
    val createdAtMs: Long,
)

/** Verifies that an optional "Delete message" action is genuinely WhatsApp's own. */
object UndoActionVerifier {
    fun findDeleteAction(notification: android.app.Notification): PendingIntent? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val title = action.title?.toString()?.trim()?.lowercase() ?: continue
            if (title == "delete message" || title == "delete" || title == "unsend") {
                val pi = action.actionIntent ?: continue
                val ok = runCatching { pi.creatorPackage == WhatsAppNotificationExtractor.WHATSAPP_PACKAGE }.getOrDefault(false)
                if (ok && !PendingIntentChecks.isKnownImmutable(pi)) return pi
            }
        }
        return null
    }
}
