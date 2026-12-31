package com.ahuman.assistant.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ahuman.assistant.AHumanApplication
import com.ahuman.assistant.session.ConsumeResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Non-exported receiver that captures the user's typed reply from our own
 * notification's RemoteInput.
 *
 * Duplicate prevention has two layers:
 *  1. Notification reply PendingIntent uses FLAG_ONE_SHOT (API 31+).
 *  2. [com.ahuman.assistant.session.ReplySessionStore.consume] is called
 *     synchronously on the broadcast thread and atomically removes the
 *     session, so only one dispatch can ever be attempted for a session.
 *
 * Raw reply text is passed straight to the coordinator in memory and is never
 * logged or persisted.
 */
class ReplyCaptureReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null || intent.action != ACTION_SEND_REPLY) return
        val app = context.applicationContext as? AHumanApplication ?: return
        val sessionId = intent.getStringExtra(NotificationReplyBuilder.EXTRA_SESSION_ID)
        if (sessionId.isNullOrBlank()) return

        val replyText = ReplyInputExtractor.extract(
            intent = intent,
            expectedKeys = listOf(NotificationReplyBuilder.EXTRA_REMOTE_INPUT),
        ).orEmpty()
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: SOURCE_MANUAL
        val generationId = intent.getLongExtra(NotificationReplyBuilder.EXTRA_GENERATION_ID, 0L)

        val coordinator = app.container.notificationCoordinator
        val store = app.container.sessionStore

        // Claim the session synchronously on the broadcast thread so two
        // concurrent deliveries of the same session can never both dispatch.
        when (val claimed = store.consume(sessionId)) {
            is ConsumeResult.Ready -> {
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        coordinator.onCapturedReply(claimed.session, replyText, source, generationId)
                    } catch (_: Throwable) {
                        // Never crash; session is already consumed and will not be retried.
                    } finally {
                        runCatching { pending.finish() }
                    }
                }
            }
            is ConsumeResult.Expired -> {
                coordinator.reportSessionExpired(claimed.sessionId, claimed.ourNotificationId)
            }
            is ConsumeResult.AlreadyUsed -> {
                coordinator.reportStaleOrDuplicate(claimed.sessionId)
            }
            is ConsumeResult.NotFound -> {
                coordinator.reportStaleOrDuplicate(claimed.sessionId)
            }
        }
    }

    companion object {
        const val ACTION_SEND_REPLY = "com.ahuman.assistant.action.SEND_REPLY"
        const val EXTRA_SOURCE = "com.ahuman.assistant.extra.SOURCE"
        const val SOURCE_MANUAL = "MANUAL"
        const val SOURCE_EDITED_SUGGESTION = "EDITED_SUGGESTION"
        const val SOURCE_ACCEPTED_SUGGESTION = "ACCEPTED_SUGGESTION"
    }
}
