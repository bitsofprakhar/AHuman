package com.ahuman.assistant.notification

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.ahuman.assistant.session.ReplySession

/** Accurate, user-facing state of a reply dispatch. Never implies delivery. */
enum class DispatchOutcome(val userMessage: String) {
    /** Reply captured, Android accepted the send request. Delivery unverified. */
    ACCEPTED_UNVERIFIED("Reply accepted by Android. WhatsApp delivery is unverified — check WhatsApp."),

    /** Reply captured, but dispatch failed. Nothing was sent. */
    FAILED("Reply could not be forwarded. Nothing was sent."),

    /** Reply captured, but no text was present. Nothing was sent. */
    EMPTY("Empty reply — nothing was sent."),

    /** Session unknown, expired, already used, or conversation no longer authorised. */
    SESSION_EXPIRED("This reply session has expired or is no longer authorised. Nothing was sent."),
}

/**
 * Forwards a captured reply to WhatsApp using ONLY the original notification's
 * verified reply action: original RemoteInput result keys and original
 * PendingIntent. Never retries, never constructs an endpoint.
 *
 * Every outcome (accepted, failed, empty, expired) replaces our interactive
 * notification with a non-replyable outcome notification, so a session that
 * has been consumed can never be replied to twice.
 */
class ReplyDispatcher(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    private val creatorPackageOf: (PendingIntent) -> String? = { it.creatorPackage },
) {

    fun dispatch(session: ReplySession, replyText: String): DispatchOutcome {
        val outcome = attemptDispatch(session, replyText)
        replaceNotificationWithOutcome(session.ourNotificationId, outcome)
        return outcome
    }

    private fun attemptDispatch(session: ReplySession, replyText: String): DispatchOutcome {
        val text = replyText.trim()
        if (text.isEmpty()) return DispatchOutcome.EMPTY

        // Re-check session validity at dispatch time (belt and braces: the
        // session was already atomically consumed by the caller).
        if (clock() >= session.expiresAtMs) return DispatchOutcome.SESSION_EXPIRED

        if (session.remoteInputs.isEmpty() || session.textResultKeys.isEmpty()) {
            return DispatchOutcome.FAILED
        }

        // Verify the PendingIntent is still usable before constructing results.
        if (PendingIntentChecks.isKnownImmutable(session.replyPendingIntent)) {
            return DispatchOutcome.FAILED
        }
        if (creatorPackageOf(session.replyPendingIntent) != WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) {
            return DispatchOutcome.FAILED
        }

        return try {
            val fillInIntent = Intent()
            val results = Bundle().apply {
                for (key in session.textResultKeys) {
                    putCharSequence(key, text)
                }
            }
            RemoteInput.addResultsToIntent(
                session.remoteInputs.toTypedArray(),
                fillInIntent,
                results,
            )

            // send() returns without throwing when Android accepted the
            // request. It is NOT proof that WhatsApp delivered the message.
            session.replyPendingIntent.send(
                context,
                0,
                fillInIntent,
                null,
                null,
                null,
                null,
            )

            DispatchOutcome.ACCEPTED_UNVERIFIED
        } catch (e: PendingIntent.CanceledException) {
            // The original action was cancelled/expired by WhatsApp or the system.
            DispatchOutcome.SESSION_EXPIRED
        } catch (e: SecurityException) {
            DispatchOutcome.FAILED
        } catch (e: IllegalArgumentException) {
            DispatchOutcome.FAILED
        }
    }

    private fun replaceNotificationWithOutcome(ourNotificationId: Int, outcome: DispatchOutcome) {
        NotificationReplyBuilder.notifyOutcome(context, ourNotificationId, outcome)
    }

    /**
     * Forwards [text] using WhatsApp's verified reply action captured for the
     * current exchange (used when WhatsApp has already removed its own
     * notification from the shade). Same verification rules as [dispatch]:
     * never retries, never constructs an endpoint, creator package must be
     * WhatsApp, immutable PendingIntents are refused.
     */
    fun dispatchUsingTarget(
        replyPendingIntent: PendingIntent,
        remoteInputs: List<RemoteInput>,
        textResultKeys: List<String>,
        replyText: String,
    ): DispatchOutcome {
        val text = replyText.trim()
        if (text.isEmpty()) return DispatchOutcome.EMPTY
        if (remoteInputs.isEmpty() || textResultKeys.isEmpty()) return DispatchOutcome.FAILED
        if (PendingIntentChecks.isKnownImmutable(replyPendingIntent)) return DispatchOutcome.FAILED
        if (creatorPackageOf(replyPendingIntent) != WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) {
            return DispatchOutcome.FAILED
        }
        return try {
            val fillInIntent = Intent()
            val results = Bundle().apply {
                for (key in textResultKeys) putCharSequence(key, text)
            }
            RemoteInput.addResultsToIntent(remoteInputs.toTypedArray(), fillInIntent, results)
            replyPendingIntent.send(context, 0, fillInIntent, null, null, null, null)
            DispatchOutcome.ACCEPTED_UNVERIFIED
        } catch (_: PendingIntent.CanceledException) {
            DispatchOutcome.SESSION_EXPIRED
        } catch (_: SecurityException) {
            DispatchOutcome.FAILED
        } catch (_: IllegalArgumentException) {
            DispatchOutcome.FAILED
        }
    }

    /**
     * Fires WhatsApp's own "Delete message" action for a reply AHuman just
     * forwarded. Verified to belong to WhatsApp and not immutable; any failure
     * simply returns false (the user can still unsend manually in WhatsApp).
     */
    fun dispatchDelete(deletePendingIntent: PendingIntent, expiresAtMs: Long): Boolean {
        if (clock() >= expiresAtMs) return false
        if (PendingIntentChecks.isKnownImmutable(deletePendingIntent)) return false
        if (creatorPackageOf(deletePendingIntent) != WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) return false
        return try {
            deletePendingIntent.send(context, 0, Intent(), null, null, null, null)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
