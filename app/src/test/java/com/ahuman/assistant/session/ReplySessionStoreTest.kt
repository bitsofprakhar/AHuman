package com.ahuman.assistant.session

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentitySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReplySessionStoreTest {

    private var now = 1_000_000L
    private val store = ReplySessionStore(clock = { now }, ttlMs = 60_000L)

    private fun pendingIntent(): PendingIntent {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return PendingIntent.getBroadcast(
            context,
            1,
            Intent("com.ahuman.test.ACTION"),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun remoteInput(): RemoteInput = RemoteInput.Builder("reply_key").build()

    private fun newSession(key: String = "n1", contactId: String = "ct_a"): ReplySession =
        store.create(
            notificationKey = key,
            ourNotificationId = 1,
            contactId = contactId,
            identityKey = "shortcut:s1",
            replyPendingIntent = pendingIntent(),
            remoteInputs = listOf(remoteInput()),
            textResultKeys = listOf("reply_key"),
        )

    @Test
    fun sessionIdsAreUniqueAndUnpredictable() {
        val ids = (1..500).map { newSession().sessionId }.toSet()
        assertEquals(500, ids.size)
        assertTrue(ids.all { it.length >= 20 })
    }

    @Test
    fun consumeReturnsReadyExactlyOnce() {
        val session = newSession()
        assertTrue(store.consume(session.sessionId) is ConsumeResult.Ready)
        assertTrue(store.consume(session.sessionId) is ConsumeResult.AlreadyUsed)
        assertEquals(0, store.activeCount())
    }

    @Test
    fun concurrentConsumeOnlyOneWins() {
        repeat(50) {
            val session = newSession()
            val winners = AtomicInteger(0)
            val threads = 8
            val start = CountDownLatch(1)
            val done = CountDownLatch(threads)
            val pool = Executors.newFixedThreadPool(threads)
            repeat(threads) {
                pool.execute {
                    start.await()
                    if (store.consume(session.sessionId) is ConsumeResult.Ready) winners.incrementAndGet()
                    done.countDown()
                }
            }
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            pool.shutdownNow()
            assertEquals(1, winners.get())
        }
    }

    @Test
    fun unknownSessionIsNotFound() {
        assertTrue(store.consume("does-not-exist") is ConsumeResult.NotFound)
    }

    @Test
    fun expiredSessionIsRejectedAndNotReady() {
        val session = newSession()
        now += 60_001L
        val result = store.consume(session.sessionId)
        assertTrue(result is ConsumeResult.Expired)
    }

    @Test
    fun pruneExpiredRemovesOnlyExpired() {
        val old = newSession("k1")
        now += 30_000L
        val fresh = newSession("k2")
        now += 31_000L
        assertEquals(1, store.pruneExpired())
        assertEquals(1, store.activeCount())
        assertTrue(store.consume(old.sessionId) is ConsumeResult.Expired)
        assertTrue(store.consume(fresh.sessionId) is ConsumeResult.Ready)
    }

    @Test
    fun removedNotificationInvalidatesSession() {
        val a = newSession("k1", "ct_a")
        val b = newSession("k2", "ct_b")
        val removed = store.invalidateByNotificationKey("k1", SessionTermination.INVALIDATED_NOTIFICATION_REMOVED)
        assertEquals(listOf(a.sessionId), removed.map { it.sessionId })
        assertNotNull(store.activeSessionForContact("ct_b"))
        assertNull(store.activeSessionForContact("ct_a"))
        assertTrue(store.consume(a.sessionId) is ConsumeResult.AlreadyUsed)
        assertTrue(store.consume(b.sessionId) is ConsumeResult.Ready)
    }

    @Test
    fun replacementInvalidatesPreviousSessionForSameNotificationKey() {
        val first = newSession("same-key")
        // Coordinator flow: invalidate any previous session for the key, then create the replacement.
        val invalidated = store.invalidateByNotificationKey("same-key", SessionTermination.INVALIDATED_REPLACED)
        assertEquals(listOf(first.sessionId), invalidated.map { it.sessionId })
        val second = newSession("same-key")
        assertTrue(store.consume(first.sessionId) is ConsumeResult.AlreadyUsed)
        assertTrue(store.consume(second.sessionId) is ConsumeResult.Ready)
    }

    @Test
    fun invalidateByNotificationKeyRemovesEverySessionSharingTheKey() {
        val a = newSession("same-key")
        val b = newSession("same-key")
        val removed = store.invalidateByNotificationKey("same-key", SessionTermination.INVALIDATED_REPLACED)
        assertEquals(setOf(a.sessionId, b.sessionId), removed.map { it.sessionId }.toSet())
        assertEquals(0, store.activeCount())
    }

    @Test
    fun contactInvalidationDoesNotTouchOtherContacts() {
        val a = newSession("k1", "ct_a")
        val b = newSession("k2", "ct_b")
        store.invalidateByContact("ct_a", SessionTermination.INVALIDATED_PAUSED)
        assertTrue(store.consume(a.sessionId) is ConsumeResult.AlreadyUsed)
        assertTrue(store.consume(b.sessionId) is ConsumeResult.Ready)
    }

    @Test
    fun invalidateAllClearsEverySession() {
        val a = newSession("k1", "ct_a")
        val b = newSession("k2", "ct_b")
        val removed = store.invalidateAll(SessionTermination.INVALIDATED_RESET)
        assertEquals(2, removed.size)
        assertEquals(0, store.activeCount())
        assertTrue(store.consume(a.sessionId) is ConsumeResult.AlreadyUsed)
        assertTrue(store.consume(b.sessionId) is ConsumeResult.AlreadyUsed)
    }

    @Test
    fun notificationIdsAreStablePerContactAndCollisionFreeEnough() {
        val a1 = ourNotificationIdFor("ct_a")
        val a2 = ourNotificationIdFor("ct_a")
        assertEquals(a1, a2)
        assertTrue(a1 > 0)
        val ids = (1..200).map { ourNotificationIdFor("ct_$it") }.toSet()
        assertTrue(ids.size > 190)
    }
}

class IdentityModelTest {
    @Test
    fun internalIdentityIsDeterministicPerKey() {
        val a = ConversationIdentity.create("SHORTCUT-123", null)
        val b = ConversationIdentity.create("SHORTCUT-123", "Different title")
        assertEquals(IdentitySource.SHORTCUT_ID, a?.source)
        assertEquals(a?.contactId, b?.contactId)
        assertEquals(a?.key, b?.key)
        assertTrue(a!!.contactId.startsWith("ct_"))
    }

    @Test
    fun titleIdentityOnlyUsedWithoutShortcut() {
        val withTitle = ConversationIdentity.create(null, "alice")
        assertEquals(IdentitySource.CONVERSATION_TITLE, withTitle?.source)
        assertNull(ConversationIdentity.create(null, null))
    }

    @Test
    fun differentConversationsGetDifferentContactIds() {
        val a = ConversationIdentity.create("A", null)
        val b = ConversationIdentity.create("B", null)
        assertTrue(a!!.contactId != b!!.contactId)
    }
}
