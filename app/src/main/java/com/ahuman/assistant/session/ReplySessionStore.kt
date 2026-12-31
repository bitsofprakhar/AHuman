package com.ahuman.assistant.session

import android.util.Base64
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory, single-use, time-limited store of reply sessions.
 *
 * Thread-safety and duplicate prevention:
 *  - [consume] atomically removes the session from the active map. Only one
 *    caller can ever receive [ConsumeResult.Ready] for a session id.
 *  - Consumed/expired/invalidated ids are remembered in a small bounded map
 *    (without their PendingIntent references) purely for accurate diagnostics
 *    and to let the UI retire the matching notification.
 */
class ReplySessionStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    private data class Termination(val reason: SessionTermination, val ourNotificationId: Int)

    private val active = ConcurrentHashMap<String, ReplySession>()
    private val terminated = object : LinkedHashMap<String, Termination>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Termination>?): Boolean =
            size > MAX_TERMINATED_MEMORY
    }

    /** Creates and stores a new session with a fresh unpredictable id. */
    fun create(
        notificationKey: String,
        ourNotificationId: Int,
        contactId: String,
        identityKey: String,
        replyPendingIntent: android.app.PendingIntent,
        remoteInputs: List<android.app.RemoteInput>,
        textResultKeys: List<String>,
        deletePendingIntent: android.app.PendingIntent? = null,
        automated: Boolean = false,
    ): ReplySession {
        val now = clock()
        val session = ReplySession(
            sessionId = newSessionId(),
            notificationKey = notificationKey,
            ourNotificationId = ourNotificationId,
            contactId = contactId,
            identityKey = identityKey,
            replyPendingIntent = replyPendingIntent,
            remoteInputs = remoteInputs.toList(),
            textResultKeys = textResultKeys.toList(),
            createdAtMs = now,
            expiresAtMs = now + ttlMs,
            deletePendingIntent = deletePendingIntent,
            automated = automated,
        )
        active[session.sessionId] = session
        return session
    }

    /**
     * Atomically consumes a session. Returns [ConsumeResult.Ready] at most once
     * per session id.
     */
    fun consume(sessionId: String): ConsumeResult {
        val session = active.remove(sessionId) ?: return terminatedResult(sessionId)
        return if (clock() >= session.expiresAtMs) {
            recordTermination(sessionId, SessionTermination.EXPIRED, session.ourNotificationId)
            ConsumeResult.Expired(sessionId, session.ourNotificationId)
        } else {
            recordTermination(sessionId, SessionTermination.CONSUMED, session.ourNotificationId)
            ConsumeResult.Ready(session)
        }
    }

    /** Invalidates a session without consuming it (ignore / swipe / cancel). */
    fun invalidate(sessionId: String, reason: SessionTermination): ReplySession? {
        val removed = active.remove(sessionId) ?: return null
        recordTermination(sessionId, reason, removed.ourNotificationId)
        return removed
    }

    /** Invalidates every session tied to a notification key. */
    fun invalidateByNotificationKey(notificationKey: String, reason: SessionTermination): List<ReplySession> =
        removeMatching(reason) { it.notificationKey == notificationKey }

    /** Invalidates every live session belonging to a contact. */
    fun invalidateByContact(contactId: String, reason: SessionTermination): List<ReplySession> =
        removeMatching(reason) { it.contactId == contactId }

    /** Invalidates all sessions (global pause / reset). */
    fun invalidateAll(reason: SessionTermination): List<ReplySession> =
        removeMatching(reason) { true }

    /** Drops sessions whose TTL has passed. Returns how many were removed. */
    fun pruneExpired(): Int {
        val now = clock()
        var count = 0
        for (s in active.values) {
            if (now >= s.expiresAtMs && active.remove(s.sessionId, s)) {
                recordTermination(s.sessionId, SessionTermination.EXPIRED, s.ourNotificationId)
                count++
            }
        }
        return count
    }

    fun activeCount(): Int = active.size

    fun activeSessionForContact(contactId: String): ReplySession? =
        active.values.firstOrNull { it.contactId == contactId }

    fun activeSessionForNotificationKey(notificationKey: String): ReplySession? =
        active.values.firstOrNull { it.notificationKey == notificationKey }

    /** Returns the active session with this id, if it has not been consumed or invalidated. */
    fun findActive(sessionId: String): ReplySession? = active[sessionId]

    /** True when a session with this id is still live. */
    fun hasActive(sessionId: String): Boolean = active.containsKey(sessionId)

    private fun removeMatching(reason: SessionTermination, predicate: (ReplySession) -> Boolean): List<ReplySession> {
        val matching = active.values.filter(predicate)
        val removed = ArrayList<ReplySession>(matching.size)
        for (s in matching) {
            if (active.remove(s.sessionId, s)) {
                recordTermination(s.sessionId, reason, s.ourNotificationId)
                removed += s
            }
        }
        return removed
    }

    private fun recordTermination(sessionId: String, reason: SessionTermination, ourNotificationId: Int) {
        synchronized(terminated) {
            terminated[sessionId] = Termination(reason, ourNotificationId)
        }
    }

    private fun terminatedResult(sessionId: String): ConsumeResult {
        val entry = synchronized(terminated) { terminated[sessionId] }
        return when (entry?.reason) {
            null -> ConsumeResult.NotFound(sessionId)
            SessionTermination.EXPIRED -> ConsumeResult.Expired(sessionId, entry.ourNotificationId)
            else -> ConsumeResult.AlreadyUsed(sessionId, entry.reason)
        }
    }

    private fun newSessionId(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 10 * 60 * 1000L
        private const val MAX_TERMINATED_MEMORY = 256
    }
}

/** Stable notification id for our interactive notification for a contact. */
fun ourNotificationIdFor(contactId: String): Int {
    val h = (contactId.hashCode() * 31 + 0x414800) and 0x7FFFFFFF
    return if (h == 0) 1 else h
}
