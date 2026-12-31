package com.ahuman.assistant

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ahuman.assistant.data.contacts.ContactDatabase
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentityConfidence
import com.ahuman.assistant.model.IdentitySource
import com.ahuman.assistant.notification.ActionVerification
import com.ahuman.assistant.notification.DispatchOutcome
import com.ahuman.assistant.notification.ReplyActionVerifier
import com.ahuman.assistant.session.ConsumeResult
import com.ahuman.assistant.testsupport.FakeCipher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper

/**
 * End-to-end tests of the notification coordinator: counting, dedupe,
 * sessions, dispatch, permissions, revocation and persistence privacy.
 *
 * Uses a plain Robolectric Application, an in-memory Room database and a fake
 * cipher. WhatsApp-owned PendingIntent behaviour is injected because
 * Robolectric cannot fabricate a PendingIntent created by another package.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NotificationCoordinatorTest {

    private lateinit var app: Application
    private lateinit var db: ContactDatabase
    private lateinit var container: AppContainer
    private var now = 1_000_000L
    private var listenerAccess = true
    private var requestCode = 100

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = Room.inMemoryDatabaseBuilder(app, ContactDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        container = AppContainer(
            app = app,
            cipher = FakeCipher(),
            database = db,
            clock = { now },
            verifyReplyAction = { notification, pkg ->
                ReplyActionVerifier.verify(notification, pkg) { "com.whatsapp" }
            },
            creatorPackageOf = { "com.whatsapp" },
            notificationAccessGranted = { listenerAccess },
        )
        container.listenerStatus.onConnected()
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ---- helpers ------------------------------------------------------------

    private fun nextPendingIntent(action: String): PendingIntent {
        val intent = Intent(action).setPackage(app.packageName)
        return PendingIntent.getBroadcast(
            app,
            requestCode++,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun whatsAppSbn(
        notificationKey: String = "0|com.whatsapp|1|null|100",
        title: String = "Alice",
        shortcutId: String? = "chat-alice",
        messages: List<Pair<String, Long>> = listOf("hello" to 1_000L),
        senderName: String = "Alice",
        replyActionTitle: String? = "Reply",
        replyResultKey: String = "reply_key",
        replyBroadcastAction: String = "com.ahuman.test.reply.default",
        groupSummary: Boolean = false,
    ): StatusBarNotification {
        val style = Notification.MessagingStyle(Person.Builder().setName("Me").build())
            .setConversationTitle(title)
        messages.forEach { (text, ts) ->
            style.addMessage(
                Notification.MessagingStyle.Message(text, ts, Person.Builder().setName(senderName).build()),
            )
        }
        val builder = Notification.Builder(app, "test-channel")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setStyle(style)
        if (shortcutId != null) builder.setShortcutId(shortcutId)
        if (replyActionTitle != null) {
            val remoteInput = RemoteInput.Builder(replyResultKey)
                .setLabel("Reply")
                .setAllowFreeFormInput(true)
                .build()
            val action = Notification.Action.Builder(null, replyActionTitle, nextPendingIntent(replyBroadcastAction))
                .addRemoteInput(remoteInput)
                .build()
            builder.addAction(action)
        }
        val notification = builder.build()
        if (groupSummary) notification.flags = notification.flags or Notification.FLAG_GROUP_SUMMARY
        return StatusBarNotification(
            "com.whatsapp",
            "com.whatsapp",
            notificationKey.hashCode(),
            notificationKey,
            1,
            0,
            0,
            notification,
            Process.myUserHandle(),
            now,
        )
    }

    private fun authorise(
        shortcutId: String = "chat-alice",
        label: String = "Alice",
        learning: Boolean = true,
    ): ContactProfile = runBlocking {
        val identity = ConversationIdentity.create(shortcutId, null)!!
        val profile = container.coordinator.authoriseContact(identity, label, label)
        if (learning) container.coordinator.setContactLearningEnabled(profile.id, true)
        container.contactRepository.findById(profile.id)!!
    }

    private fun profile(id: String): ContactProfile? = runBlocking { container.contactRepository.findById(id) }

    private fun post(sbn: StatusBarNotification) = runBlocking {
        container.coordinator.onNotificationPosted(sbn)
    }

    private fun reply(sessionId: String, text: String): DispatchOutcome = runBlocking {
        container.coordinator.onReplySubmitted(sessionId, text)
        container.coordinator.lastDispatchOutcome.value!!
    }

    private fun diag() = container.diagnostics.snapshot.value

    private fun broadcasts(action: String): List<Intent> {
        ShadowLooper.idleMainLooper()
        return Shadows.shadowOf(app).broadcastIntents.filter { it.action == action }
    }

    // ---- Phase 1 regression: counting and dedupe ----------------------------

    @Test
    fun groupSummaryIsRawEventOnlyNotUniqueMessageOrPrompt() {
        authorise()
        post(whatsAppSbn(groupSummary = true))
        assertEquals(1, diag().rawNotificationEvents)
        assertEquals(0, diag().uniqueIncomingMessages)
        assertEquals(1, diag().groupSummariesIgnored)
        assertEquals(0, diag().updateOrRepostSkipped)
        assertEquals(0, diag().interactiveNotificationsPosted)
        assertEquals(0, container.sessionStore.activeCount())
    }

    @Test
    fun repostOfSameMessageIsCountedOnceAndCreatesSingleSession() {
        val profile = authorise()
        val sbn = whatsAppSbn()
        post(sbn)
        val firstSessionId = container.sessionStore.activeSessionForContact(profile.id)?.sessionId
        assertNotNull(firstSessionId)

        post(whatsAppSbn()) // identical repost/update
        post(whatsAppSbn())

        assertEquals(3, diag().rawNotificationEvents)
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(2, diag().updateOrRepostSkipped)
        assertEquals(1, diag().interactiveNotificationsPosted)
        assertEquals(1, container.sessionStore.activeCount())
        assertEquals(firstSessionId, container.sessionStore.activeSessionForContact(profile.id)?.sessionId)
    }

    @Test
    fun identicalConsecutiveMessagesWithNewTimestampsAreBothCounted() {
        val profile = authorise()
        post(whatsAppSbn(messages = listOf("ok" to 1_000L)))
        val first = container.sessionStore.activeSessionForContact(profile.id)!!

        post(whatsAppSbn(messages = listOf("ok" to 1_000L, "ok" to 2_000L)))

        assertEquals(2, diag().rawNotificationEvents)
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(0, diag().updateOrRepostSkipped)
        assertEquals(2, diag().interactiveNotificationsPosted)
        assertEquals(1, diag().sessionsInvalidatedByReplacement)
        assertEquals(1, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(first.sessionId) is ConsumeResult.AlreadyUsed)
    }

    @Test
    fun newMessageReplacesPreviousSessionAndReplyUsesLatestAction() {
        val profile = authorise()
        post(whatsAppSbn(messages = listOf("first" to 1_000L), replyBroadcastAction = "com.ahuman.test.reply.old"))
        val oldSession = container.sessionStore.activeSessionForContact(profile.id)!!

        post(
            whatsAppSbn(
                messages = listOf("first" to 1_000L, "second" to 2_000L),
                replyBroadcastAction = "com.ahuman.test.reply.new",
            ),
        )
        val newSession = container.sessionStore.activeSessionForContact(profile.id)!!
        assertNotEquals(oldSession.sessionId, newSession.sessionId)
        assertTrue(container.sessionStore.consume(oldSession.sessionId) is ConsumeResult.AlreadyUsed)

        val outcome = reply(newSession.sessionId, "my reply")
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, outcome)
        assertEquals(1, diag().dispatchAcceptedUnverified)
        assertEquals(0, container.sessionStore.activeCount())

        val delivered = broadcasts("com.ahuman.test.reply.new").single()
        assertEquals("my reply", RemoteInput.getResultsFromIntent(delivered)!!.getCharSequence("reply_key")?.toString())
        assertTrue(broadcasts("com.ahuman.test.reply.old").isEmpty())
    }

    @Test
    fun unauthorisedConversationIsCountedOnceAndRepostsAreSkipped() {
        post(whatsAppSbn())
        post(whatsAppSbn())
        assertEquals(2, diag().rawNotificationEvents)
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(1, diag().unauthorisedConversationsSkipped)
        assertEquals(1, diag().updateOrRepostSkipped)
        assertEquals(0, container.sessionStore.activeCount())
        assertEquals(0, diag().interactiveNotificationsPosted)
        assertEquals(1, container.seenRegistry.seen.value.size)

        // Authorising after the fact must not re-process the already-seen message on repost.
        authorise(learning = false)
        post(whatsAppSbn())
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(0, diag().interactiveNotificationsPosted)
        assertEquals(0, container.sessionStore.activeCount())

        // A genuinely new message is processed and gated by the (still disabled) learning permission.
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "new one" to 2_000L)))
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(1, diag().learningDisabledSkipped)
        assertEquals(0, container.sessionStore.activeCount())
    }

    // ---- Phase 1 regression: listener status --------------------------------

    @Test
    fun postedCallbackPromotesListenerStatusToConnected() {
        container.listenerStatus.onDisconnected()
        assertFalse(container.listenerStatus.connected.value)
        post(whatsAppSbn())
        assertTrue(container.listenerStatus.connected.value)
        assertEquals(now, container.listenerStatus.status.value.lastCallbackAtMs)
    }

    // ---- Phase 2: permissions -----------------------------------------------

    @Test
    fun defaultPermissionsAreDisabledUntilExplicitlyEnabled() {
        val profile = authorise(learning = false)
        assertTrue(profile.authorised)
        assertFalse(profile.learningEnabled)
        assertFalse(profile.paused)

        post(whatsAppSbn())
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(1, diag().learningDisabledSkipped)
        assertEquals(0, diag().interactiveNotificationsPosted)
        assertEquals(0, container.sessionStore.activeCount())

        runBlocking { container.coordinator.setContactLearningEnabled(profile.id, true) }
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "again" to 2_000L)))
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(1, diag().interactiveNotificationsPosted)
        assertEquals(1, container.sessionStore.activeCount())
    }

    @Test
    fun duplicateNamesWithDistinctStableIdsRouteIndependently() {
        val contactA = authorise(shortcutId = "chat-a", label = "Unknown", learning = true)
        val contactB = authorise(shortcutId = "chat-b", label = "Unknown", learning = true)
        assertNotEquals(contactA.id, contactB.id)

        post(
            whatsAppSbn(
                notificationKey = "key-a", title = "Unknown", shortcutId = "chat-a",
                messages = listOf("hi from A" to 1_000L), replyBroadcastAction = "com.ahuman.test.reply.a",
            ),
        )
        post(
            whatsAppSbn(
                notificationKey = "key-b", title = "Unknown", shortcutId = "chat-b",
                messages = listOf("hi from B" to 1_000L), replyBroadcastAction = "com.ahuman.test.reply.b",
            ),
        )
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(2, container.sessionStore.activeCount())

        val sessionA = container.sessionStore.activeSessionForContact(contactA.id)!!
        val sessionB = container.sessionStore.activeSessionForContact(contactB.id)!!
        assertNotEquals(sessionA.sessionId, sessionB.sessionId)
        assertNotEquals(sessionA.replyPendingIntent, sessionB.replyPendingIntent)

        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, reply(sessionA.sessionId, "to-A-111"))
        val toA = broadcasts("com.ahuman.test.reply.a").single()
        assertEquals("to-A-111", RemoteInput.getResultsFromIntent(toA)!!.getCharSequence("reply_key")?.toString())
        assertTrue(broadcasts("com.ahuman.test.reply.b").isEmpty())
        assertEquals(1, container.sessionStore.activeCount())

        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, reply(sessionB.sessionId, "to-B-222"))
        val toB = broadcasts("com.ahuman.test.reply.b").single()
        assertEquals("to-B-222", RemoteInput.getResultsFromIntent(toB)!!.getCharSequence("reply_key")?.toString())
        assertEquals(0, container.sessionStore.activeCount())
        assertEquals(2, diag().dispatchAcceptedUnverified)
        // Each session is single-use.
        assertTrue(reply(sessionA.sessionId, "to-A-again") == DispatchOutcome.SESSION_EXPIRED)
        assertEquals(1, diag().duplicateOrStaleRepliesBlocked)
        assertEquals(2, diag().dispatchAcceptedUnverified)
    }

    @Test
    fun globalPauseOverridesContactsAndInvalidatesSessions() {
        val profile = authorise()
        post(whatsAppSbn())
        val session = container.sessionStore.activeSessionForContact(profile.id)!!

        runBlocking { container.coordinator.setGlobalPaused(true) }
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(session.sessionId) is ConsumeResult.AlreadyUsed)

        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "while paused" to 2_000L)))
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(1, diag().pausedSkipped)
        assertEquals(1, diag().interactiveNotificationsPosted)
        assertEquals(0, container.sessionStore.activeCount())

        runBlocking { container.coordinator.setGlobalPaused(false) }
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "while paused" to 2_000L, "resumed" to 3_000L)))
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(2, diag().interactiveNotificationsPosted)
        assertEquals(1, container.sessionStore.activeCount())
    }

    @Test
    fun contactPauseSkipsProcessingAndResumeAllowsItAgain() {
        val profile = authorise()
        post(whatsAppSbn())
        val first = container.sessionStore.activeSessionForContact(profile.id)!!

        runBlocking { container.coordinator.setContactPaused(profile.id, true) }
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(first.sessionId) is ConsumeResult.AlreadyUsed)

        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "second" to 2_000L)))
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(1, diag().contactPausedSkipped)
        assertEquals(1, diag().interactiveNotificationsPosted)
        assertEquals(0, container.sessionStore.activeCount())

        runBlocking { container.coordinator.setContactPaused(profile.id, false) }
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "second" to 2_000L, "third" to 3_000L)))
        assertEquals(3, diag().uniqueIncomingMessages)
        assertEquals(2, diag().interactiveNotificationsPosted)
        assertEquals(1, container.sessionStore.activeCount())
    }

    @Test
    fun revokeAuthorisationInvalidatesSessionsAndBlocksDispatch() {
        val profile = authorise()
        post(whatsAppSbn())
        val session = container.sessionStore.activeSessionForContact(profile.id)!!

        runBlocking { container.coordinator.revokeContactAuthorisation(profile.id) }
        val revoked = profile(profile.id)!!
        assertFalse(revoked.authorised)
        assertFalse(revoked.learningEnabled)
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(session.sessionId) is ConsumeResult.AlreadyUsed)

        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "after revoke" to 2_000L)))
        assertEquals(1, diag().unauthorisedConversationsSkipped)
        assertEquals(1, diag().interactiveNotificationsPosted)
        assertEquals(0, container.sessionStore.activeCount())

        // Re-authorising restores the profile but keeps learning disabled until enabled.
        runBlocking { container.coordinator.reauthoriseContact(profile.id) }
        val restored = profile(profile.id)!!
        assertTrue(restored.authorised)
        assertFalse(restored.learningEnabled)
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "after revoke" to 2_000L, "after restore" to 3_000L)))
        assertEquals(1, diag().learningDisabledSkipped)
        assertEquals(0, container.sessionStore.activeCount())

        runBlocking { container.coordinator.setContactLearningEnabled(profile.id, true) }
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "after revoke" to 2_000L, "after restore" to 3_000L, "active again" to 4_000L)))
        assertEquals(2, diag().interactiveNotificationsPosted)
        assertEquals(1, container.sessionStore.activeCount())
    }

    @Test
    fun deletingProfileCancelsSessionsAndRemovesStoredData() {
        val profile = authorise()
        post(whatsAppSbn())
        val session = container.sessionStore.activeSessionForContact(profile.id)!!

        runBlocking { container.coordinator.deleteContactProfile(profile.id) }
        assertNull(profile(profile.id))
        assertTrue(container.contactRepository.contacts.value.isEmpty())
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(session.sessionId) is ConsumeResult.AlreadyUsed)

        // The conversation can be detected again, but nothing is processed until re-authorised.
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "after delete" to 2_000L)))
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(1, diag().unauthorisedConversationsSkipped)
        assertEquals(1, diag().interactiveNotificationsPosted)
        assertEquals(1, container.seenRegistry.seen.value.size)
    }

    @Test
    fun notificationRemovalInvalidatesSession() {
        val profile = authorise()
        val sbn = whatsAppSbn()
        post(sbn)
        val session = container.sessionStore.activeSessionForContact(profile.id)!!

        container.coordinator.onNotificationRemoved(sbn)
        assertEquals(0, container.sessionStore.activeCount())
        assertEquals(1, diag().sessionsInvalidatedByRemoval)
        assertTrue(container.sessionStore.consume(session.sessionId) is ConsumeResult.AlreadyUsed)
    }

    @Test
    fun permissionRevocationInvalidatesAllSessionsAndStopsProcessing() {
        val profile = authorise()
        post(whatsAppSbn())
        val session = container.sessionStore.activeSessionForContact(profile.id)!!

        listenerAccess = false
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "while revoked" to 2_000L)))

        assertEquals(2, diag().rawNotificationEvents)
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(session.sessionId) is ConsumeResult.AlreadyUsed)
        assertTrue(diag().recentEvents.any { it.event.name == "ALL_SESSIONS_INVALIDATED_ACCESS_REVOKED" })
        assertEquals(1, diag().interactiveNotificationsPosted)

        listenerAccess = true
        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "while revoked" to 2_000L, "restored" to 3_000L)))
        assertEquals(2, diag().uniqueIncomingMessages)
        assertEquals(2, diag().interactiveNotificationsPosted)
        assertEquals(1, container.sessionStore.activeCount())
    }

    @Test
    fun expiredSessionIsNotDispatchedAndReportsExpiry() {
        val profile = authorise()
        post(whatsAppSbn(replyBroadcastAction = "com.ahuman.test.reply.expired"))
        val session = container.sessionStore.activeSessionForContact(profile.id)!!

        now += com.ahuman.assistant.session.ReplySessionStore.DEFAULT_TTL_MS + 1

        val outcome = reply(session.sessionId, "too late")
        assertEquals(DispatchOutcome.SESSION_EXPIRED, outcome)
        assertEquals(0, diag().dispatchAcceptedUnverified)
        assertEquals(1, diag().sessionsExpired)
        assertTrue(broadcasts("com.ahuman.test.reply.expired").isEmpty())

        // A second attempt is blocked too and never dispatches; it is accurately
        // reported as expired again rather than as a duplicate.
        assertEquals(DispatchOutcome.SESSION_EXPIRED, reply(session.sessionId, "too late again"))
        assertEquals(2, diag().sessionsExpired)
        assertEquals(0, diag().duplicateOrStaleRepliesBlocked)
        assertTrue(broadcasts("com.ahuman.test.reply.expired").isEmpty())
    }

    @Test
    fun ignoringOrDismissingPromptInvalidatesSession() {
        val profile = authorise()
        post(whatsAppSbn())
        val first = container.sessionStore.activeSessionForContact(profile.id)!!
        container.coordinator.onIgnore(first.sessionId)
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(first.sessionId) is ConsumeResult.AlreadyUsed)

        post(whatsAppSbn(messages = listOf("hello" to 1_000L, "second" to 2_000L)))
        val second = container.sessionStore.activeSessionForContact(profile.id)!!
        container.coordinator.onDismiss(second.sessionId)
        assertEquals(0, container.sessionStore.activeCount())
        assertTrue(container.sessionStore.consume(second.sessionId) is ConsumeResult.AlreadyUsed)
    }

    @Test
    fun metadataOnlyNotificationWithoutReplyActionCreatesNoSession() {
        authorise()
        post(whatsAppSbn(replyActionTitle = null))
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(1, diag().unsupportedReplyActions)
        assertEquals("no_actions", diag().lastActionUnsupportedReason)
        assertEquals(0, container.sessionStore.activeCount())
        assertEquals(0, diag().interactiveNotificationsPosted)
    }

    // ---- Phase 2: identity safety -------------------------------------------

    @Test
    fun titleOnlyNotificationNeverMergesIntoStableProfile() {
        authorise(shortcutId = "chat-alice", label = "Alice", learning = true)
        post(
            whatsAppSbn(
                notificationKey = "title-only-key",
                title = "Alice",
                shortcutId = null,
                messages = listOf("hello" to 1_000L),
                replyBroadcastAction = "com.ahuman.test.reply.titleonly",
            ),
        )
        assertEquals(1, diag().ambiguousIdentitySkipped)
        assertEquals(0, diag().uniqueIncomingMessages)
        assertEquals(0, container.sessionStore.activeCount())
        assertEquals(1, container.contactRepository.contacts.value.size)
        assertEquals(0, diag().interactiveNotificationsPosted)
    }

    @Test
    fun genericTitleIsNotUsedAsIdentityButUnknownIsALegitimateContactName() {
        // Generic system title without a stable id: ignored completely.
        post(
            whatsAppSbn(
                notificationKey = "generic-key",
                title = "WhatsApp",
                shortcutId = null,
                messages = listOf("checking" to 1_000L),
                replyBroadcastAction = "com.ahuman.test.reply.generic",
            ),
        )
        assertEquals(1, diag().genericTitleSkipped)
        assertEquals(0, diag().uniqueIncomingMessages)
        assertTrue(container.seenRegistry.seen.value.isEmpty())

        // "Unknown" is a real saved contact name: accepted as a title-based candidate.
        post(
            whatsAppSbn(
                notificationKey = "unknown-key",
                title = "Unknown",
                shortcutId = null,
                messages = listOf("hello" to 1_500L),
                replyBroadcastAction = "com.ahuman.test.reply.unknown",
            ),
        )
        assertEquals(1, diag().uniqueIncomingMessages)
        assertEquals(1, diag().unauthorisedConversationsSkipped)
        val candidate = container.seenRegistry.seen.value.single()
        assertEquals("Unknown", candidate.displayLabel)
        assertEquals(IdentitySource.CONVERSATION_TITLE, candidate.source)

        val profile = runBlocking {
            val identity = ConversationIdentity.fromKey(candidate.identityKey, candidate.source)
            container.coordinator.authoriseContact(identity, "Unknown", candidate.displayLabel)
        }
        assertEquals("Unknown", profile.displayLabel)
        assertEquals(IdentityConfidence.LOW, profile.identityConfidence)
        assertEquals(IdentitySource.CONVERSATION_TITLE, profile.identitySource)
    }

    @Test
    fun observedNameChangeIsFlaggedButLabelStaysUserApprovedUntilConfirmed() {
        val profile = authorise(shortcutId = "chat-alice", label = "Alice", learning = true)
        post(whatsAppSbn(title = "Alice Smith", messages = listOf("hi" to 5_000L)))

        val pending = profile(profile.id)!!
        assertEquals("Alice", pending.displayLabel)
        assertEquals("Alice Smith", pending.lastObservedLabel)
        assertTrue(pending.nameChangePending)

        // Reply prompt still uses the user-approved label.
        val nm = app.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).allNotifications.last()
        assertEquals("Reply to Alice", posted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

        runBlocking { container.coordinator.applyObservedNameChange(profile.id) }
        val updated = profile(profile.id)!!
        assertEquals("Alice Smith", updated.displayLabel)
        assertFalse(updated.nameChangePending)

        post(whatsAppSbn(title = "Alice Smith", messages = listOf("hi" to 5_000L, "next" to 6_000L)))
        val postedAfter = Shadows.shadowOf(nm).allNotifications.last()
        assertEquals("Reply to Alice Smith", postedAfter.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
    }

    // ---- Privacy: nothing raw persisted -------------------------------------

    @Test
    fun rawMessageAndReplyTextAreNeverPersisted() {
        val profile = authorise(shortcutId = "chat-secret", label = "Secret Label", learning = true)
        val msgMarker = "SECRET_MSG_MARKER_123"
        val replyMarker = "SECRET_REPLY_MARKER_456"

        post(
            whatsAppSbn(
                shortcutId = "chat-secret",
                messages = listOf(msgMarker to 7_000L),
                senderName = "Secret Sender",
                replyBroadcastAction = "com.ahuman.test.reply.secret",
            ),
        )
        val session = container.sessionStore.activeSessionForContact(profile.id)!!
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, reply(session.sessionId, replyMarker))

        // Inspect every persisted record (raw encrypted entities from Room).
        val entities = runBlocking { db.contactDao().getAll() }
        val persistedDump = buildString {
            append(entities.joinToString("|"))
            append(container.contactRepository.contacts.value.joinToString("|"))
            append(container.seenRegistry.seen.value.joinToString("|"))
            append(container.diagnostics.snapshot.value.toString())
            append(app.getSharedPreferences("ahuman_settings", 0).all.toString())
        }
        assertFalse(persistedDump.contains(msgMarker))
        assertFalse(persistedDump.contains(replyMarker))
        assertFalse(persistedDump.contains("Secret Sender"))
        // Only encrypted columns carry the user-approved label.
        assertFalse(entities.single().displayNameCiphertext.contains("Secret Label"))
        assertTrue(entities.single().displayNameCiphertext.startsWith(FakeCipher.PREFIX))
    }
}
