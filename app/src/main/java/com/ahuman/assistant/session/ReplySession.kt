package com.ahuman.assistant.session

import android.app.PendingIntent
import android.app.RemoteInput

/**
 * A short-lived, in-memory reply session linking one of our notifications to
 * the original WhatsApp notification's reply action.
 *
 * Deliberately holds NO message text: the incoming message only lives inside
 * the system notification we post, and raw chat content is never retained by
 * our session store.
 *
 * Sessions are never persisted. If the process dies, the session map is empty
 * and any late reply intent is rejected as unknown.
 */
data class ReplySession(
    /** Unpredictable, unique session identifier (128-bit random). */
    val sessionId: String,
    /** Notification key of the original WhatsApp notification. */
    val notificationKey: String,
    /** Our own notification id, used to cancel/update the notification. */
    val ourNotificationId: Int,
    /** Verified internal contact identity. */
    val contactId: String,
    val identityKey: String,
    /** Original reply action's PendingIntent (owned by WhatsApp). */
    val replyPendingIntent: PendingIntent,
    /** Original RemoteInput definitions, used with RemoteInput.addResultsToIntent. */
    val remoteInputs: List<RemoteInput>,
    /** Result keys of the free-form text inputs on the original action. */
    val textResultKeys: List<String>,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    /**
     * Optional WhatsApp-owned "Delete message" PendingIntent captured from the
     * same notification. Used only for the explicit one-step undo of a reply
     * the user just sent through AHuman. Never persisted.
     */
    val deletePendingIntent: PendingIntent? = null,
    /** True when this session was created for an automatically sent routine reply. */
    val automated: Boolean = false,
)

/** Why a session was removed from the active map. */
enum class SessionTermination {
    CONSUMED,
    EXPIRED,
    INVALIDATED_NOTIFICATION_REMOVED,
    INVALIDATED_REPLACED,
    INVALIDATED_PAUSED,
    INVALIDATED_CONTACT_REMOVED,
    INVALIDATED_RESET,
}

sealed interface ConsumeResult {
    /** Session existed, was still valid, and has now been atomically removed. */
    data class Ready(val session: ReplySession) : ConsumeResult
    data class Expired(val sessionId: String, val ourNotificationId: Int? = null) : ConsumeResult
    data class AlreadyUsed(val sessionId: String, val termination: SessionTermination) : ConsumeResult
    data class NotFound(val sessionId: String) : ConsumeResult
}
