package com.ahuman.assistant.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ahuman.assistant.AHumanApplication
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Non-exported receiver for the secondary notification actions:
 * Ignore, Pause learning for this contact, Dismiss (swipe-away deleteIntent),
 * Send suggestion, Regenerate suggestion and Undo last reply.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val app = context.applicationContext as? AHumanApplication ?: return
        val sessionId = intent.getStringExtra(NotificationReplyBuilder.EXTRA_SESSION_ID) ?: return
        val coordinator = app.container.notificationCoordinator
        when (intent.action) {
            NotificationReplyBuilder.ACTION_IGNORE -> {
                // In-memory only: invalidates the session, records the rejection and cancels our notification.
                coordinator.onIgnore(sessionId)
            }
            NotificationReplyBuilder.ACTION_DISMISS -> {
                // Swipe-away / deleteIntent: invalidate without touching other state.
                coordinator.onDismiss(sessionId)
            }
            NotificationReplyBuilder.ACTION_PAUSE_CONTACT -> runAsync {
                coordinator.onPauseContact(sessionId)
            }
            NotificationReplyBuilder.ACTION_SEND_SUGGESTION -> {
                val generationId = intent.getLongExtra(NotificationReplyBuilder.EXTRA_GENERATION_ID, 0L)
                // Claim the session synchronously so a duplicate tap can never dispatch twice.
                val claimed = app.container.sessionStore.consume(sessionId)
                if (claimed is com.ahuman.assistant.session.ConsumeResult.Ready) {
                    runAsync {
                        coordinator.onSendSuggestionTapped(claimed.session, generationId)
                    }
                } else {
                    coordinator.reportStaleOrDuplicate(sessionId)
                }
            }
            NotificationReplyBuilder.ACTION_REGENERATE -> {
                app.container.contextStore.get(sessionId)?.let { exchange ->
                    runAsync { coordinator.onRegenerateRequested(exchange.sessionId) }
                }
            }
            NotificationReplyBuilder.ACTION_UNDO_LAST_REPLY -> runAsync {
                coordinator.onUndoLastReply(sessionId)
            }
        }
    }

    private fun runAsync(block: suspend () -> Unit) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                block()
            } catch (_: Throwable) {
                // ignore; never crash the receiver
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
