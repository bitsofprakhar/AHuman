package com.ahuman.assistant.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.os.Build

/**
 * A verified text reply action found on a WhatsApp notification.
 */
data class VerifiedReplyAction(
    val actionTitle: String,
    val replyPendingIntent: PendingIntent,
    val remoteInputs: List<RemoteInput>,
    val textResultKeys: List<String>,
)

sealed interface ActionVerification {
    data class Supported(val action: VerifiedReplyAction) : ActionVerification
    data class Unsupported(val reason: String) : ActionVerification
}

/**
 * Validates that a notification carries a *single, unambiguous* free-form text
 * reply action belonging to WhatsApp whose PendingIntent can actually accept
 * RemoteInput fill-in results.
 *
 * We never guess result keys, never construct a sending endpoint, and never
 * trigger arbitrary notification actions.
 */
object ReplyActionVerifier {

    /** Titles used by WhatsApp / Android's standard reply action. */
    private val REPLY_TITLE_HINTS = setOf(
        "reply", "respond", "answer",
        "जवाब", "जवाब दें", "उत्तर", "उत्तर दें",
    )

    fun verify(notification: Notification, expectedPackage: String): ActionVerification =
        verify(notification, expectedPackage) { pi -> pi.creatorPackage }

    /**
     * Overload with an injectable creator-package resolver so unit tests can
     * exercise the full supported path (Robolectric cannot fabricate a
     * PendingIntent created by another package).
     */
    internal fun verify(
        notification: Notification,
        expectedPackage: String,
        creatorPackageOf: (PendingIntent) -> String?,
    ): ActionVerification {
        val actions = notification.actions
        if (actions.isNullOrEmpty()) {
            return ActionVerification.Unsupported("no_actions")
        }

        val candidates = ArrayList<VerifiedReplyAction>()
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            if (remoteInputs == null || remoteInputs.isEmpty()) continue

            val textInputs = remoteInputs.filter(::isFreeFormTextInput)
            val label = action.title?.toString()?.trim().orEmpty()
            val normalizedLabel = label.lowercase()
            val resultLabel = textInputs.joinToString(" ") { it.label?.toString()?.lowercase().orEmpty() }
            val looksLikeReply = normalizedLabel in REPLY_TITLE_HINTS ||
                REPLY_TITLE_HINTS.any { it in resultLabel }

            if (!looksLikeReply) {
                // An action with RemoteInputs that is not a reply (e.g. a
                // different form field) is ambiguous; treat it as unsafe.
                return ActionVerification.Unsupported("ambiguous_remote_input_action")
            }
            if (textInputs.isEmpty()) {
                return ActionVerification.Unsupported("no_free_form_text_input")
            }
            if (remoteInputs.size != 1) {
                return ActionVerification.Unsupported("multiple_remote_inputs")
            }
            val pendingIntent = action.actionIntent
                ?: return ActionVerification.Unsupported("no_action_intent")
            val reason = validatePendingIntent(pendingIntent, expectedPackage, creatorPackageOf)
            if (reason != null) return ActionVerification.Unsupported(reason)

            val resultKey = textInputs.single().resultKey
            if (resultKey.isNullOrBlank()) {
                return ActionVerification.Unsupported("blank_result_key")
            }
            candidates += VerifiedReplyAction(
                actionTitle = label,
                replyPendingIntent = pendingIntent,
                remoteInputs = listOf(textInputs.single()),
                textResultKeys = listOf(resultKey),
            )
        }

        return when (candidates.size) {
            0 -> ActionVerification.Unsupported("no_reply_action")
            1 -> ActionVerification.Supported(candidates.single())
            else -> ActionVerification.Unsupported("multiple_reply_actions")
        }
    }

    /**
     * Returns null if the PendingIntent is safe to use for RemoteInput
     * fill-in, otherwise a short reason code.
     */
    private fun validatePendingIntent(
        pi: PendingIntent,
        expectedPackage: String,
        creatorPackageOf: (PendingIntent) -> String?,
    ): String? {
        if (PendingIntentChecks.isKnownImmutable(pi)) {
            // The official documentation states that an immutable PendingIntent
            // ignores the fill-in intent supplied to send(), so RemoteInput
            // results could never reach WhatsApp.
            return "immutable_reply_pending_intent"
        }
        if (creatorPackageOf(pi) != expectedPackage) {
            return "unexpected_pending_intent_creator"
        }
        return null
    }

    /**
     * A free-form text input: allows free-form input and is not a data-only
     * (e.g. image) input.
     */
    private fun isFreeFormTextInput(input: RemoteInput): Boolean {
        if (!input.allowFreeFormInput) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && input.isDataOnly) return false
        return true
    }
}
