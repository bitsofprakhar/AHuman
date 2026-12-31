package com.ahuman.assistant.notification

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.ahuman.assistant.session.ReplySession
import com.ahuman.assistant.session.ReplySessionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies the dispatch mechanics: results are attached with the ORIGINAL
 * RemoteInput and delivered through the ORIGINAL PendingIntent, and an
 * immutable PendingIntent is refused before any send attempt.
 *
 * The creator-package check is injected here because Robolectric cannot
 * fabricate a PendingIntent created by another package (WhatsApp).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReplyDispatcherTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun session(
        mutability: Int,
        resultKey: String = "original_key",
    ): ReplySession {
        val intent = Intent(ACTION_TEST_REPLY).setPackage(context.packageName)
        val pi = PendingIntent.getBroadcast(
            context,
            42,
            intent,
            mutability or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val store = ReplySessionStore()
        return store.create(
            notificationKey = "n1",
            ourNotificationId = 7,
            contactId = "ct_a",
            identityKey = "shortcut:s1",
            replyPendingIntent = pi,
            remoteInputs = listOf(RemoteInput.Builder(resultKey).setLabel("Reply").build()),
            textResultKeys = listOf(resultKey),
        )
    }

    private fun dispatcherAcceptingWhatsApp(): ReplyDispatcher =
        ReplyDispatcher(context, creatorPackageOf = { WhatsAppNotificationExtractor.WHATSAPP_PACKAGE })

    @Test
    fun mutablePendingIntentReceivesRemoteInputResults() {
        val s = session(PendingIntent.FLAG_MUTABLE)
        val application = ApplicationProvider.getApplicationContext<android.app.Application>()
        val outcome = dispatcherAcceptingWhatsApp().dispatch(s, "  hello there  ")

        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, outcome)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        val delivered = org.robolectric.Shadows.shadowOf(application)
            .broadcastIntents.lastOrNull { it.action == ACTION_TEST_REPLY }
        assertNotNull("pending intent should have been sent", delivered)
        val results = RemoteInput.getResultsFromIntent(delivered!!)
        assertNotNull(results)
        assertEquals("hello there", results!!.getCharSequence("original_key")?.toString())
    }

    @Test
    fun immutablePendingIntentIsRefusedWithoutSending() {
        val s = session(PendingIntent.FLAG_IMMUTABLE)
        val outcome = dispatcherAcceptingWhatsApp().dispatch(s, "hello")
        assertEquals(DispatchOutcome.FAILED, outcome)
    }

    @Test
    fun emptyReplyIsRejected() {
        val s = session(PendingIntent.FLAG_MUTABLE)
        assertEquals(DispatchOutcome.EMPTY, dispatcherAcceptingWhatsApp().dispatch(s, "   "))
    }

    @Test
    fun expiredSessionIsRejected() {
        var now = 5_000L
        val store = ReplySessionStore(clock = { now }, ttlMs = 1_000L)
        val pi = PendingIntent.getBroadcast(
            context, 43, Intent(ACTION_TEST_REPLY).setPackage(context.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val s = store.create(
            notificationKey = "n1", ourNotificationId = 7, contactId = "ct_a", identityKey = "k",
            replyPendingIntent = pi, remoteInputs = listOf(RemoteInput.Builder("k").build()), textResultKeys = listOf("k"),
        )
        now += 1_001L
        val dispatcher = ReplyDispatcher(context, clock = { now }, creatorPackageOf = { WhatsAppNotificationExtractor.WHATSAPP_PACKAGE })
        assertEquals(DispatchOutcome.SESSION_EXPIRED, dispatcher.dispatch(s, "hello"))
    }

    @Test
    fun nonWhatsAppCreatorPackageIsRefusedByDefault() {
        val s = session(PendingIntent.FLAG_MUTABLE)
        // Robolectric reports the test app as creator, not com.whatsapp.
        val outcome = ReplyDispatcher(context).dispatch(s, "hello")
        assertEquals(DispatchOutcome.FAILED, outcome)
    }

    companion object {
        const val ACTION_TEST_REPLY = "com.ahuman.test.REPLY"
    }
}
