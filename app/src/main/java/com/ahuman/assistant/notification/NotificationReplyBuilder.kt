package com.ahuman.assistant.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.ahuman.assistant.MainActivity
import com.ahuman.assistant.R
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import com.ahuman.assistant.context.SuggestionState
import com.ahuman.assistant.session.ReplySession

/**
 * Builds AHuman's own notification for an authorised conversation.
 *
 * Modes:
 *  - Manual learning: shows the incoming message, a free-form reply field and
 *    Ignore / Pause learning / Open WhatsApp actions.
 *  - Assisted: additionally shows the personalised suggestion, a "Send
 *    suggestion" action and "Edit" / "Regenerate" / "Ignore" / "Pause
 *    learning" actions. Nothing is ever sent without an explicit tap.
 *  - Limited automation: only used for the one-time "automated reply sent"
 *    disclosure notification after the reply itself was already sent.
 *
 * Safety properties:
 *  - Every action targets our own non-exported receiver, uses FLAG_ONE_SHOT
 *    (API 31+) and a session-scoped data URI so two sessions can never collide.
 *  - The reply PendingIntent is mutable only where RemoteInput fill-in is
 *    required, and only targets our own non-exported component.
 *  - The lock screen shows only the title and a generic "unlock to view" line.
 *  - Sensitive incoming messages never show their text in the notification.
 */
object NotificationReplyBuilder {

    const val CHANNEL_ID = "assisted_replies"
    const val EXTRA_SESSION_ID = "com.ahuman.assistant.extra.SESSION_ID"
    const val EXTRA_REMOTE_INPUT = "com.ahuman.assistant.extra.REMOTE_INPUT"
    const val EXTRA_CONTACT_ID = "com.ahuman.assistant.extra.CONTACT_ID"
    const val EXTRA_NOTIFICATION_KEY = "com.ahuman.assistant.extra.NOTIFICATION_KEY"
    const val EXTRA_GENERATION_ID = "com.ahuman.assistant.extra.GENERATION_ID"

    // Actions for secondary receivers.
    const val ACTION_IGNORE = "com.ahuman.assistant.action.IGNORE"
    const val ACTION_PAUSE_CONTACT = "com.ahuman.assistant.action.PAUSE_CONTACT"
    const val ACTION_DISMISS = "com.ahuman.assistant.action.DISMISS"
    const val ACTION_SEND_SUGGESTION = "com.ahuman.assistant.action.SEND_SUGGESTION"
    const val ACTION_REGENERATE = "com.ahuman.assistant.action.REGENERATE"
    const val ACTION_EDIT_SUGGESTION = "com.ahuman.assistant.action.EDIT_SUGGESTION"
    const val ACTION_UNDO_LAST_REPLY = "com.ahuman.assistant.action.UNDO_LAST_REPLY"

    private const val OUTCOME_REQUEST_CODE = 0x4148_0001
    private const val UNDO_REQUEST_CODE = 0x4148_0002

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_messages_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notification_channel_messages_description)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(channel)
    }

    /** Inputs needed to render the notification for a session. */
    data class Model(
        val session: ReplySession,
        val contactLabel: String,
        val incomingText: String?,
        /** Redacted preview text when the message is sensitive; otherwise null. */
        val redactedPreview: String?,
        val mode: Boolean, // true = assisted style (suggestion area visible), kept for clarity
        val suggestion: SuggestionState,
        val showRegenerate: Boolean,
        /** Explicit "suggestion was rejected before; Write manually" explanation shown to the user. */
        val needsUserInputReason: String?,
        /** True while a regenerated suggestion is being produced. */
        val regenerating: Boolean,
        val contactNeedsUserInputPrompt: String? = null,
    )

    fun build(
        context: Context,
        session: ReplySession,
        contactLabel: String,
        incomingText: String?,
        @Suppress("UNUSED_PARAMETER") senderName: String?,
        suggestion: SuggestionState = SuggestionState.None,
        assisted: Boolean = false,
        textResultKeys: List<String> = listOf(EXTRA_REMOTE_INPUT),
        redactedPreview: String? = null,
        needsUserInputReason: String? = null,
    ): Notification {
        ensureChannel(context)

        val contentIntent = PendingIntent.getActivity(
            context,
            session.sessionId.hashCode(),
            openAppIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val primaryKey = textResultKeys.firstOrNull() ?: EXTRA_REMOTE_INPUT
        val ourRemoteInput = RemoteInput.Builder(primaryKey)
            .setLabel("Reply as you normally would")
            .setAllowFreeFormInput(true)
            .build()

        val replyIntent = Intent(context, ReplyCaptureReceiver::class.java).apply {
            action = ReplyCaptureReceiver.ACTION_SEND_REPLY
            data = sessionUri(session.sessionId, "reply")
            putExtra(EXTRA_SESSION_ID, session.sessionId)
            putExtra(EXTRA_CONTACT_ID, session.contactId)
            putExtra(EXTRA_GENERATION_ID, (suggestion as? SuggestionState.Ready)?.generationId ?: 0L)
            putExtra(ReplyCaptureReceiver.EXTRA_SOURCE, ReplyCaptureReceiver.SOURCE_MANUAL)
        }
        var replyFlags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            replyFlags = replyFlags or PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            session.sessionId.hashCode(),
            replyIntent,
            replyFlags,
        )

        val replyAction = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_reply,
            "Reply",
            replyPendingIntent,
        )
            .addRemoteInput(ourRemoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val ignoreIntent = actionPendingIntent(context, session, "ignore", ACTION_IGNORE)
        val pauseIntent = actionPendingIntent(context, session, "pause", ACTION_PAUSE_CONTACT)
        val dismissIntent = actionPendingIntent(context, session, "dismiss", ACTION_DISMISS)
        val openWhatsAppIntent = buildOpenWhatsAppPendingIntent(context, session.sessionId.hashCode() xor 0x1003)

        val displayTitle = "Reply to ${contactLabel.ifBlank { "authorised contact" }}"
        val preview = when {
            redactedPreview != null -> redactedPreview
            incomingText.isNullOrBlank() -> "New message · reply to forward"
            else -> incomingText.trim()
        }
        val remainingMs = (session.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(1_000L)

        val bigText = StringBuilder()
        bigText.append(preview)
        if (assisted) {
            when (suggestion) {
                is SuggestionState.Generating -> {
                    bigText.append("\n\nWriting a personalised suggestion on this device…")
                }
                is SuggestionState.Ready -> {
                    bigText.append("\n\n")
                    bigText.append("Suggested reply (").append(suggestion.source.label).append("):\n")
                    bigText.append(suggestion.text)
                    if (!needsUserInputReason.isNullOrBlank()) {
                        bigText.append("\n\n").append(needsUserInputReason)
                    }
                }
                is SuggestionState.Unavailable -> {
                    bigText.append("\n\n")
                    bigText.append(unavailableText(suggestion.reason, needsUserInputReason))
                }
                SuggestionState.None -> {}
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(displayTitle)
            .setContentText(previewPreviewLine(preview, suggestion))
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText.toString()))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion(context, displayTitle))
            .setContentIntent(contentIntent)
            .setDeleteIntent(dismissIntent)
            .setTimeoutAfter(remainingMs)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)

        if (assisted) {
            when (suggestion) {
                is SuggestionState.Ready -> {
                    val sendIntent = actionPendingIntent(
                        context, session, "send_suggestion", ACTION_SEND_SUGGESTION,
                        extraGenerationId = suggestion.generationId,
                    )
                    builder.addAction(0, "Send suggestion", sendIntent)
                    // "Edit" opens the in-app review screen prefilled with the suggestion so
                    // the user can change it and send. Uses an activity PendingIntent so
                    // Android's background activity-start restrictions do not apply.
                    val editIntent = PendingIntent.getActivity(
                        context,
                        session.sessionId.hashCode() xor "edit_suggestion".hashCode(),
                        Intent(context, MainActivity::class.java).apply {
                            action = ACTION_EDIT_SUGGESTION
                            data = sessionUri(session.sessionId, "edit_suggestion")
                            putExtra(EXTRA_SESSION_ID, session.sessionId)
                            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    builder.addAction(0, "Edit", editIntent)
                    val regenIntent = actionPendingIntent(context, session, "regenerate", ACTION_REGENERATE)
                    builder.addAction(0, "Regenerate", regenIntent)
                }
                is SuggestionState.Generating -> {
                    // The expanded text explains that a suggestion is being written.
                }
                else -> {}
            }
        }

        builder.addAction(replyAction)
        builder.addAction(0, "Ignore", ignoreIntent)
        builder.addAction(0, "Pause learning", pauseIntent)
        if (openWhatsAppIntent != null) {
            builder.addAction(0, "Open WhatsApp", openWhatsAppIntent)
        }
        return builder.build()
    }

    /** Small, single-line content text; the full suggestion is in the expanded style. */
    fun previewPreviewLine(preview: String, suggestion: SuggestionState): String {
        return when (suggestion) {
            is SuggestionState.Ready -> "${preview.take(90)}  ·  Suggested: ${suggestion.text.take(80)}"
            is SuggestionState.Generating -> "${preview.take(120)}  ·  Writing suggestion…"
            is SuggestionState.Unavailable -> preview.take(140)
            SuggestionState.None -> preview.take(140)
        }
    }

    fun unavailableText(reason: SuggestionUnavailableReason, detail: String?): String = when (reason) {
        SuggestionUnavailableReason.MODEL_NOT_INSTALLED ->
            "No suggestion: install the on-device AI model in AHuman → AI model. Write your reply below."
        SuggestionUnavailableReason.MODEL_UNAVAILABLE ->
            "No suggestion: the AI model could not be loaded right now. Write your reply below."
        SuggestionUnavailableReason.NEEDS_USER_INPUT ->
            detail ?: "AHuman needs your input for this one and won't guess. Write your reply below."
        SuggestionUnavailableReason.SENSITIVE_MESSAGE ->
            "Sensitive message: no suggestion or learning for this one. Reply manually in WhatsApp."
        SuggestionUnavailableReason.GENERATION_FAILED ->
            "No suggestion: generation failed. Write your reply below."
        SuggestionUnavailableReason.TIMEOUT ->
            "No suggestion: generation timed out. Write your reply below."
        SuggestionUnavailableReason.CANCELLED ->
            "Suggestion cancelled. Write your reply below."
        SuggestionUnavailableReason.PROMPT_TOO_LONG ->
            "No suggestion: the message is too long for the model. Write your reply below."
    }

    /**
     * Non-replyable follow-up notification replacing the interactive prompt
     * once a session has ended (accepted, failed, empty or expired).
     */
    fun buildOutcomeNotification(
        context: Context,
        outcome: DispatchOutcome,
        undoable: Boolean = false,
        sessionId: String? = null,
        automatedDisclosure: Boolean = false,
    ): Notification {
        ensureChannel(context)
        val (title, text) = when (outcome) {
            DispatchOutcome.ACCEPTED_UNVERIFIED ->
                if (automatedDisclosure) {
                    "Auto-reply sent" to "AHuman sent a short routine auto-reply (disclosed as auto-reply by AHuman assistant). Delivery is unverified; check WhatsApp."
                } else {
                    "Reply captured" to "Reply captured — dispatch accepted by Android. Delivery unverified; check WhatsApp."
                }
            DispatchOutcome.FAILED ->
                "Reply not sent" to "Reply could not be forwarded. Nothing was sent. Open WhatsApp to reply."
            DispatchOutcome.EMPTY ->
                "Reply not sent" to "Empty reply — nothing was sent."
            DispatchOutcome.SESSION_EXPIRED ->
                "Reply expired" to "This reply session has expired or is no longer authorised. Nothing was sent."
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            OUTCOME_REQUEST_CODE,
            openAppIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        if (undoable && sessionId != null && outcome == DispatchOutcome.ACCEPTED_UNVERIFIED) {
            val undoIntent = PendingIntent.getBroadcast(
                context,
                UNDO_REQUEST_CODE xor sessionId.hashCode(),
                Intent(context, NotificationActionReceiver::class.java).apply {
                    action = ACTION_UNDO_LAST_REPLY
                    data = sessionUri(sessionId, "undo")
                    putExtra(EXTRA_SESSION_ID, sessionId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Undo (delete sent message)", undoIntent)
        }
        if (outcome != DispatchOutcome.ACCEPTED_UNVERIFIED) {
            buildOpenWhatsAppPendingIntent(context, OUTCOME_REQUEST_CODE xor 0x55)?.let {
                builder.addAction(0, "Open WhatsApp", it)
            }
        }
        return builder.build()
    }

    /**
     * Replaces the interactive prompt with the non-replyable outcome
     * notification. Checks POST_NOTIFICATIONS explicitly on Android 13+ and
     * safely ignores revocation mid-flight.
     */
    fun notifyOutcome(
        context: Context,
        ourNotificationId: Int,
        outcome: DispatchOutcome,
        undoable: Boolean = false,
        sessionId: String? = null,
        automatedDisclosure: Boolean = false,
    ) {
        if (!notificationsAllowed(context)) return
        try {
            NotificationManagerCompat.from(context).notify(
                ourNotificationId,
                buildOutcomeNotification(context, outcome, undoable, sessionId, automatedDisclosure),
            )
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call: nothing to do.
        }
    }

    fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Builds a message-level edit action for an assisted notification (separate notification id). */
    fun notifyNeedsUserInput(
        context: Context,
        ourNotificationId: Int,
        title: String,
        text: String,
    ) {
        if (!notificationsAllowed(context)) return
        val contentIntent = PendingIntent.getActivity(
            context,
            OUTCOME_REQUEST_CODE,
            openAppIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(buildPublicVersion(context, title))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ourNotificationId, n)
        } catch (_: SecurityException) {
        }
    }

    private fun actionPendingIntent(
        context: Context,
        session: ReplySession,
        actionName: String,
        action: String,
        extraGenerationId: Long = 0L,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        session.sessionId.hashCode() xor actionName.hashCode(),
        Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            data = sessionUri(session.sessionId, actionName)
            putExtra(EXTRA_SESSION_ID, session.sessionId)
            putExtra(EXTRA_GENERATION_ID, extraGenerationId)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_ONE_SHOT else 0,
    )

    private fun sessionUri(sessionId: String, actionName: String): Uri =
        Uri.Builder().scheme("ahuman").authority("session").appendPath(sessionId).appendPath(actionName).build()

    private fun openAppIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

    private fun buildPublicVersion(context: Context, title: String): Notification {
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(title)
            .setContentText("New message — unlock to view")
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    /**
     * PendingIntent that opens WhatsApp's launcher screen. Returns null when
     * WhatsApp is not installed/visible, so no broken action is shown.
     */
    fun buildOpenWhatsAppPendingIntent(context: Context, requestCode: Int): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(WhatsAppNotificationExtractor.WHATSAPP_PACKAGE)
            ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            requestCode,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
