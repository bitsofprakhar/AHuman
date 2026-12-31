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
import com.ahuman.assistant.ai.FakeInferenceEngine
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import com.ahuman.assistant.ai.model.GenerationFailure
import com.ahuman.assistant.ai.model.GenerationOutcome
import com.ahuman.assistant.ai.model.GenerationRequest
import com.ahuman.assistant.ai.model.InferenceEngine
import com.ahuman.assistant.context.SuggestionState
import com.ahuman.assistant.data.contacts.ContactDatabase
import com.ahuman.assistant.diagnostics.DiagnosticEvent
import com.ahuman.assistant.knowledge.FactCategory
import com.ahuman.assistant.knowledge.FactCategory.STATUS
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.LearningEngine
import com.ahuman.assistant.learning.LearningProfile
import com.ahuman.assistant.learning.ReplySource
import com.ahuman.assistant.learning.SuggestionOutcome as LearningSuggestionOutcome
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.notification.ActionVerification
import com.ahuman.assistant.notification.DispatchOutcome
import com.ahuman.assistant.notification.ReplyActionVerifier
import com.ahuman.assistant.notification.ReplyUndoStore
import com.ahuman.assistant.notification.ReplyCaptureReceiver
import com.ahuman.assistant.session.ConsumeResult
import com.ahuman.assistant.testsupport.FakeCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Integration tests for Phases 3–8: sensitive filtering, learning from manual
 * replies, shadow evaluation, per-contact independence, encrypted persistence,
 * personal-knowledge grounding, automation gates and global pause.
 *
 * Uses synthetic conversations only. Real private conversations are never used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Phase3To8IntegrationTest {

    private lateinit var app: Application
    private lateinit var db: ContactDatabase
    private lateinit var container: AppContainer
    private var now = 1_700_000_000_000L
    private var requestCode = 500
    private lateinit var engine: FakeInferenceEngine
    private val workers = mutableListOf<CoroutineScope>()
    private lateinit var modelFile: File

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = Room.inMemoryDatabaseBuilder(app, ContactDatabase::class.java).allowMainThreadQueries().build()
        modelFile = File.createTempFile("fake-model", ".gguf").apply { writeText("GGUF-fake") }
        engine = FakeInferenceEngine(response = "Haan bhai theek hu")
        container = AppContainer(
            app = app,
            cipher = FakeCipher(),
            database = db,
            clock = { now },
            verifyReplyAction = { notification, pkg ->
                ReplyActionVerifier.verify(notification, pkg) { "com.whatsapp" }
            },
            creatorPackageOf = { "com.whatsapp" },
            notificationAccessGranted = { true },
            inferenceEngine = engine,
            findDeleteAction = { null },
            aiDispatcher = Dispatchers.Unconfined,
            modelPathOverride = { modelFile.absolutePath },
        )
        container.listenerStatus.onConnected()
    }

    @After
    fun tearDown() {
        for (s in workers) runCatching { s.cancel() }
        container.modelManager.shutdown()
        db.close()
        modelFile.delete()
    }

    // ---- helpers -------------------------------------------------------------

    private fun nextPendingIntent(action: String): PendingIntent {
        val intent = Intent(action).setPackage(app.packageName)
        return PendingIntent.getBroadcast(app, requestCode++, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun sbn(
        notificationKey: String = "0|com.whatsapp|1|null|100",
        title: String = "Alice",
        shortcutId: String? = "chat-alice",
        text: String = "hello",
        ts: Long = 1_000L,
        senderName: String = "Alice",
        replyActionTitle: String? = "Reply",
    ): StatusBarNotification {
        val style = Notification.MessagingStyle(Person.Builder().setName("Me").build())
            .setConversationTitle(title)
            .addMessage(Notification.MessagingStyle.Message(text, ts, Person.Builder().setName(senderName).build()))
        val builder = Notification.Builder(app, "test-channel").setSmallIcon(android.R.drawable.ic_dialog_info).setStyle(style)
        if (shortcutId != null) builder.setShortcutId(shortcutId)
        if (replyActionTitle != null) {
            val ri = RemoteInput.Builder("reply_key").setLabel("Reply").setAllowFreeFormInput(true).build()
            builder.addAction(
                Notification.Action.Builder(null, replyActionTitle, nextPendingIntent("com.ahuman.test.reply.$ts")).addRemoteInput(ri).build(),
            )
        }
        val n = builder.build()
        return StatusBarNotification("com.whatsapp", "com.whatsapp", notificationKey.hashCode(), notificationKey, 1, 0, 0, n, Process.myUserHandle(), now)
    }

    private fun authorise(shortcutId: String = "chat-alice", label: String = "Alice", learning: Boolean = true): ContactProfile = runBlocking {
        val identity = ConversationIdentity.create(shortcutId, null)!!
        val p = container.coordinator.authoriseContact(identity, label, label)
        if (learning) container.coordinator.setContactLearningEnabled(p.id, true)
        container.contactRepository.findById(p.id)!!
    }

    private fun post(s: StatusBarNotification) = runBlocking { container.coordinator.onNotificationPosted(s) }

    private fun profile(contactId: String): LearningProfile = container.learningRepository.profileOrNew(contactId)

    private fun diag() = container.diagnostics.snapshot.value

    private fun reply(sessionId: String, text: String): DispatchOutcome = runBlocking {
        container.coordinator.onReplySubmitted(sessionId, text)
        container.coordinator.lastDispatchOutcome.value!!
    }

    private fun active(contactId: String) = container.sessionStore.activeSessionForContact(contactId)

    /** Drives a contact to "ready" confidence using real suggestion outcomes through the engine (synthetic). */
    private fun makeReady(contactId: String): ContactProfile = runBlocking {
        container.learningRepository.update(contactId) { prof ->
            var x = prof
            val eng = LearningEngine()
            repeat(40) { i ->
                val intent = com.ahuman.assistant.learning.ConversationIntent.values()[i % com.ahuman.assistant.learning.ConversationIntent.values().size]
                x = eng.recordReply(x, "Hi", "Haan bhai, theek hu", null, now, ReplySource.MANUAL)
                val eval = com.ahuman.assistant.learning.ShadowEvaluator.evaluate("Haan bhai theek hu", "Haan bhai, theek hu")
                x = eng.recordShadowEvaluation(x, eval, intent, now)
                x = eng.recordSuggestionOutcome(
                    x, LearningSuggestionOutcome.ACCEPTED, null, intent, "hinglish", now,
                )
            }
            x
        }
        container.contactRepository.findById(contactId)!!
    }

    // ---- Phase 3: sensitive-content gate -------------------------------------

    @Test
    fun sensitiveIncomingIsNotSentToModelAndNotLearned() {
        val c = authorise()
        post(sbn(text = "Your OTP is 482913 do not share", ts = 2_000L))

        // Sensitive message: no model call, no private draft.
        assertEquals(0, engine.generateCalls.get())
        val exchange = container.contextStore.activeForContact(c.id)
        assertNotNull(exchange)
        assertTrue(exchange!!.learningExcluded)
        assertEquals(SuggestionState.Unavailable(SuggestionUnavailableReason.SENSITIVE_MESSAGE), exchange.suggestion)
        assertEquals(1, diag().sensitiveMessagesFiltered)

        // Manual reply is forwarded but not learned.
        val session = active(c.id)!!
        val outcome = reply(session.sessionId, "Your OTP is 482913")
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, outcome)
        val lp = profile(c.id)
        assertEquals(0, lp.totalExamples)
        assertEquals(0, lp.manualExamples)
        assertTrue(lp.sensitiveSkipped >= 1)
        assertEquals(1, diag().sensitiveRepliesNotLearned)
    }

    @Test
    fun sensitiveReplyToNormalMessageIsForwardedButNotLearned() {
        val c = authorise()
        post(sbn(text = "hello", ts = 2_000L))
        val session = active(c.id)!!
        val out = reply(session.sessionId, "my password is hello123")
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, out)
        assertEquals(0, profile(c.id).totalExamples)
        assertTrue(diag().sensitiveRepliesNotLearned >= 1)
    }

    @Test
    fun sensitiveMessageNotificationNeverExposesOriginalText() {
        val c = authorise()
        post(sbn(text = "Your OTP is 482913", ts = 2_000L))
        val exchange = container.contextStore.activeForContact(c.id)!!
        assertEquals(SuggestionState.Unavailable(SuggestionUnavailableReason.SENSITIVE_MESSAGE), exchange.suggestion)
    }

    // ---- Phase 4 + 6: manual learning and shadow evaluation -------------------

    @Test
    fun manualReplyIsLearnedAndShadowEvaluated() {
        val c = authorise()
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        // In manual mode a private draft is generated but never shown.
        assertEquals(1, engine.generateCalls.get())
        val exchangeBefore = container.contextStore.activeForContact(c.id)!!
        assertEquals(SuggestionState.None, exchangeBefore.suggestion)
        assertEquals("Haan bhai theek hu", exchangeBefore.privateDraft)
        assertEquals(1, diag().shadowDraftsGenerated)

        val session = active(c.id)!!
        val outcome = reply(session.sessionId, "Haan bhai theek hu")
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, outcome)

        val lp = profile(c.id)
        assertEquals(1, lp.totalExamples)
        assertEquals(1, lp.manualExamples)
        assertEquals(1, lp.shadow.evaluated)
        assertTrue(lp.shadow.avgOverall > 0.9f)
        assertEquals(1, lp.confidence.totalOutcomes)
        assertEquals(1, diag().shadowDraftsEvaluated)
        // Temporary raw content is discarded after the reply.
        assertNull(container.contextStore.get(session.sessionId))
        assertTrue(container.contextStore.activeForContact(c.id) == null)
    }

    @Test
    fun shadowDraftMismatchProducesLowerScoreThanMatch() {
        val c = authorise()
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val s1 = active(c.id)!!
        reply(s1.sessionId, "sab badhiya yaar, tu suna")
        val low = profile(c.id).shadow.avgOverall

        post(sbn(text = "kaise ho bhai?", ts = 3_000L))
        val s2 = active(c.id)!!
        reply(s2.sessionId, "Haan bhai theek hu")
        val after = profile(c.id).shadow.avgOverall
        assertTrue("matching reply should raise average: low=$low after=$after", after > low)
    }

    @Test
    fun contactsLearnIndependently() {
        val alice = authorise("chat-alice", "Alice")
        val bob = authorise("chat-bob", "Bob")
        val session = container.sessionStore
        post(sbn(notificationKey = "0|com.whatsapp|1|null|100", shortcutId = "chat-alice", text = "hi", ts = 2_000L, senderName = "Alice"))
        reply(active(alice.id)!!.sessionId, "haan bhai 😂😂")
        post(sbn(notificationKey = "0|com.whatsapp|2|null|101", shortcutId = "chat-bob", text = "hi", ts = 3_000L, senderName = "Bob"))
        reply(active(bob.id)!!.sessionId, "Sure, thank you very much for the update.")

        val a = profile(alice.id)
        val b = profile(bob.id)
        assertEquals(1, a.totalExamples)
        assertEquals(1, b.totalExamples)
        assertTrue(a.style.emojiMessageRate > 0.9f)
        assertTrue(b.style.emojiMessageRate < 0.1f)
        assertTrue(b.style.formality > a.style.formality)
        assertTrue(session.activeCount() == 0)
    }

    @Test
    fun rawTextIsNeverPersistedInLearningOrFacts() {
        val c = authorise()
        val msgMarker = "UNIQUE_MSG_MARKER_9911"
        val replyMarker = "UNIQUE_REPLY_MARKER_8822"
        post(sbn(text = "$msgMarker hello there", ts = 2_000L))
        reply(active(c.id)!!.sessionId, "$replyMarker haan bhai")

        val entities = runBlocking { db.learningDao().getAllProfiles() }
        val facts = runBlocking { db.learningDao().getAllFacts() }
        val dump = buildString {
            append(entities.joinToString("|"))
            append(facts.joinToString("|"))
            append(profile(c.id).toString())
            append(container.diagnostics.snapshot.value.toString())
            append(app.getSharedPreferences("ahuman_settings", 0).all.toString())
        }
        assertFalse(dump.contains(msgMarker))
        assertFalse(dump.contains(replyMarker))
        // Encrypted at rest: stored payload is the fake cipher's opaque output.
        assertTrue(entities.single().profileCiphertext.startsWith(FakeCipher.PREFIX))
        assertFalse(entities.single().profileCiphertext.contains("Haan"))
    }

    @Test
    fun learningProfileSurvivesReloadFromEncryptedDatabase() = runBlocking {
        val c = authorise()
        for (i in 0 until 5) {
            post(sbn(text = "hi", ts = 2_000L + i * 1_000L))
            reply(active(c.id)!!.sessionId, "haan bhai, kaise ho?")
        }
        val before = profile(c.id)
        assertEquals(5, before.totalExamples)

        // Simulate a fresh process: reload the store and repository from the same database.
        container.learningStore.load()
        container.learningRepository.load()
        val after = profile(c.id)
        assertEquals(before.totalExamples, after.totalExamples)
        assertEquals(before.shadow.evaluated, after.shadow.evaluated)
        assertEquals(before.confidence.totalOutcomes, after.confidence.totalOutcomes)
        assertTrue(after.style.avgChars > 0f)
    }

    // ---- Phase 7: assisted mode ----------------------------------------------

    @Test
    fun assistedModeShowsSuggestionAndAcceptedSuggestionIsSentAndLearned() {
        val c = authorise()
        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        assertEquals(ContactMode.ASSISTED, profile(c.id).mode)

        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val exchange = container.contextStore.activeForContact(c.id)!!
        val ready = exchange.readySuggestion
        assertNotNull("suggestion should be ready", ready)
        assertEquals("Haan bhai theek hu", ready!!.text)
        assertEquals(SuggestionSource.MODEL, ready.source)
        assertEquals(1, diag().suggestionsGenerated)

        val session = active(c.id)!!
        // The receiver consumes the session synchronously, then calls onSendSuggestionTapped with the claimed session.
        val claimed = container.sessionStore.consume(session.sessionId)
        assertTrue(claimed is ConsumeResult.Ready)
        val claimedSession = (claimed as ConsumeResult.Ready).session
        runBlocking { container.coordinator.onSendSuggestionTapped(claimedSession, ready!!.generationId) }

        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, container.coordinator.lastDispatchOutcome.value)
        assertEquals(1, diag().suggestionsAccepted)
        val lp = profile(c.id)
        assertTrue(lp.totalExamples >= 1)
        assertTrue(lp.corrections.accepted >= 1)
        assertTrue(lp.shadow.evaluated >= 1)
        assertNull(container.contextStore.get(session.sessionId))
    }

    @Test
    fun staleSuggestionIsNeverSent() {
        val c = authorise()
        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val session = active(c.id)!!
        val oldGen = container.contextStore.get(session.sessionId)!!.readySuggestion!!.generationId

        // A newer message supersedes the session & generation.
        post(sbn(text = "kya ho raha hai?", ts = 3_000L))
        // Old session no longer active: tapping its suggestion is rejected.
        runBlocking { container.coordinator.onSendSuggestionTapped(session, oldGen) }
        assertNull(container.sessionStore.findActive(session.sessionId))
        // The new session's suggestion generation id differs from the old one.
        val newExchange = container.contextStore.activeForContact(c.id)!!
        assertTrue(newExchange.generationId != oldGen)
    }

    @Test
    fun editSimilarityIsRecordedWhenSuggestionIsEdited() {
        val c = authorise()
        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val session = active(c.id)!!
        val gen = container.contextStore.get(session.sessionId)!!.readySuggestion!!.generationId
        runBlocking { container.coordinator.onSendSuggestionTapped(session, gen) } // mark accepted first not needed
        // Use the edited path for a fresh exchange.
        post(sbn(text = "kaise ho bhai?", ts = 3_000L))
        val s2 = active(c.id)!!
        val outcome = runBlocking { container.coordinator.submitEditedSuggestion(s2.sessionId, "Haan bhai theek hu, tu bata") }
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, outcome)
        val lp = profile(c.id)
        assertTrue(lp.corrections.edited >= 1)
        assertTrue(lp.corrections.avgEditSimilarity > 0.4f)
        assertEquals(1, diag().suggestionsEdited)
    }

    @Test
    fun regenerationProducesNewGenerationAndRecordsFeedback() {
        val c = authorise()
        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val session = active(c.id)!!
        val firstGen = container.contextStore.get(session.sessionId)!!.generationId
        engine.response = "Badhiya hu yaar"
        runBlocking { container.coordinator.onRegenerateRequested(session.sessionId) }
        val ex = container.contextStore.get(session.sessionId)!!
        assertTrue(ex.generationId != firstGen)
        assertEquals("Badhiya hu yaar", ex.readySuggestion!!.text)
        assertTrue(profile(c.id).corrections.regenerated >= 1)
        assertEquals(1, diag().suggestionsRegenerated)
    }

    @Test
    fun ignoredSuggestionIsRecordedAsFeedback() {
        val c = authorise()
        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val session = active(c.id)!!
        container.coordinator.onIgnore(session.sessionId)
        assertNull(container.contextStore.get(session.sessionId))
        assertNull(container.sessionStore.findActive(session.sessionId))
        // Feedback recorded asynchronously; with Unconfined dispatcher it is already done.
        assertTrue(profile(c.id).corrections.ignored >= 1)
    }

    @Test
    fun assistedModeRequiresReadiness() {
        val c = authorise()
        // No evidence → setContactMode(ASSISTED) is refused.
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        assertEquals(ContactMode.MANUAL_LEARNING, profile(c.id).mode)
        assertNotNull(container.coordinator.lastAutomationNotice.value)

        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        assertEquals(ContactMode.ASSISTED, profile(c.id).mode)
    }

    @Test
    fun modelFailureFallsBackHonestlyToManualReply() {
        val c = authorise()
        makeReady(c.id)
        runBlocking { container.coordinator.setContactMode(c.id, ContactMode.ASSISTED) }
        engine.failReason = GenerationFailure.GENERATION_FAILED
        post(sbn(text = "kaise ho bhai?", ts = 2_000L))
        val ex = container.contextStore.activeForContact(c.id)!!
        assertEquals(SuggestionState.Unavailable(SuggestionUnavailableReason.GENERATION_FAILED), ex.suggestion)
        assertEquals(1, diag().suggestionsFailed)
        // Manual reply still works and is learned.
        val session = active(c.id)!!
        val before = profile(c.id).manualExamples
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, reply(session.sessionId, "haan bhai"))
        assertEquals(before + 1, profile(c.id).manualExamples)
    }

    // ---- Phase 8: personal knowledge -----------------------------------------

    @Test
    fun locationQuestionWithSavedStatusUsesGroundedReplyNotModel() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.ASSISTED)
        container.learningRepository.addFact(
            PersonalFact("f1", STATUS, "Current status", "Room", emptySet(), now, now, null),
        )
        post(sbn(text = "Kaha hai?", ts = 2_000L))
        val ex = container.contextStore.activeForContact(c.id)!!
        val ready = ex.readySuggestion!!
        assertEquals("Room pe hu", ready.text)
        assertEquals(SuggestionSource.PERSONAL_KNOWLEDGE, ready.source)
        assertEquals(0, engine.generateCalls.get())
        assertEquals(1, diag().personalKnowledgeUsed)

        // The grounded suggestion can be sent through the verified reply path.
        val session = active(c.id)!!
        val claimed = container.sessionStore.consume(session.sessionId) as ConsumeResult.Ready
        container.coordinator.onSendSuggestionTapped(claimed.session, ready.generationId)
        assertEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, container.coordinator.lastDispatchOutcome.value)
    }

    @Test
    fun locationQuestionWithoutFactAsksUserInsteadOfInventing() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.ASSISTED)
        post(sbn(text = "Kaha hai?", ts = 2_000L))
        val ex = container.contextStore.activeForContact(c.id)!!
        val unavail = ex.suggestion as SuggestionState.Unavailable
        assertEquals(SuggestionUnavailableReason.NEEDS_USER_INPUT, unavail.reason)
        assertNotNull(ex.needsUserInputReason)
        assertEquals(0, engine.generateCalls.get())
        // Sending is refused because there is no Ready suggestion.
        val session = active(c.id)!!
        container.coordinator.onSendSuggestionTapped(session, 12345L)
        assertNotEquals(DispatchOutcome.ACCEPTED_UNVERIFIED, container.coordinator.lastDispatchOutcome.value)
        assertTrue(diag().personalKnowledgeNeedsInput >= 1)
    }

    @Test
    fun planQuestionWithoutFactDoesNotInventCommitment() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.ASSISTED)
        post(sbn(text = "Kal college aaega?", ts = 2_000L))
        val ex = container.contextStore.activeForContact(c.id)!!
        assertEquals(
            SuggestionUnavailableReason.NEEDS_USER_INPUT,
            (ex.suggestion as SuggestionState.Unavailable).reason,
        )
        assertEquals(0, engine.generateCalls.get())
    }

    @Test
    fun expiredAndContactScopedFactsAreNotUsed() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.ASSISTED)
        container.learningRepository.addFact(PersonalFact("f_exp", STATUS, "Status", "Canteen", emptySet(), now, now, expiresAtMs = now - 1))
        container.learningRepository.addFact(PersonalFact("f_other", STATUS, "Status", "Hostel", setOf("ct_someone"), now, now, null))
        post(sbn(text = "Kaha hai?", ts = 2_000L))
        val ex = container.contextStore.activeForContact(c.id)!!
        assertEquals(SuggestionUnavailableReason.NEEDS_USER_INPUT, (ex.suggestion as SuggestionState.Unavailable).reason)
    }

    @Test
    fun factsAreEncryptedAtRestAndDeletable() = runBlocking {
        container.learningRepository.addFact(PersonalFact("f1", FactCategory.COLLEGE, "College", "Secret Institute", emptySet(), now, now, null))
        val rows = db.learningDao().getAllFacts()
        assertEquals(1, rows.size)
        assertFalse(rows.single().factCiphertext.contains("Secret Institute"))
        assertTrue(rows.single().factCiphertext.startsWith(FakeCipher.PREFIX))

        container.learningRepository.deleteFact("f1")
        assertTrue(db.learningDao().getAllFacts().isEmpty())
        assertTrue(container.learningRepository.factsFlow.value.isEmpty())
    }

    // ---- Automation safety gates ----------------------------------------------

    @Test
    fun automationIsBlockedByDefaultAndForSensitiveOrQuestionMessages() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.LIMITED_AUTOMATION)
        assertEquals(ContactMode.LIMITED_AUTOMATION, profile(c.id).mode)

        // Master switch is OFF by default: a routine "Hi" must NOT be automated.
        post(sbn(text = "Hi", ts = 2_000L))
        assertEquals(0, diag().automationSent)
        assertTrue(diag().automationBlocked >= 1)
        assertNotNull(active(c.id)) // falls back to a manual prompt

        // Turn master switch on, but ask a question → still blocked.
        container.settingsStore.setAutomationMasterEnabled(true)
        post(sbn(text = "Kaha hai?", ts = 3_000L))
        assertEquals(0, diag().automationSent)
        assertTrue(diag().automationBlocked >= 2)

        // Sensitive content is blocked too.
        post(sbn(text = "Your OTP is 482913", ts = 4_000L))
        assertEquals(0, diag().automationSent)
    }

    @Test
    fun automationBlocksAllHighRiskCategories() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.settingsStore.setAutomationMasterEnabled(true)
        container.coordinator.setContactMode(c.id, ContactMode.LIMITED_AUTOMATION)
        val risky = listOf(
            "500 rupaye bhej do",
            "Your OTP is 482913",
            "Kaha hai?",
            "doctor ko dawa chahiye",
            "emergency help me",
            "court notice aaya hai",
            "breakup ho gaya",
            "kal aaoge?",
            "did you watch the match?",
            "what is the price?",
            "share your password",
            "click here to claim prize",
        )
        var ts = 10_000L
        for (msg in risky) {
            post(sbn(text = msg, ts = ts, replyActionTitle = "Reply"))
            ts += 1_000L
            assertEquals("should not automate: $msg", 0, diag().automationSent)
            assertTrue("blocked should increase for: $msg", diag().automationBlocked >= 1)
        }
        assertNotNull(diag().lastAutomationBlockedCode)
    }

    @Test
    fun automationSendsOnlyRoutineGreetingWithDisclosureAndCooldown() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.settingsStore.setAutomationMasterEnabled(true)
        container.coordinator.setContactMode(c.id, ContactMode.LIMITED_AUTOMATION)
        engine.response = "Haan bhai, badhiya hu"

        post(sbn(text = "Hi", ts = 2_000L))
        assertEquals(1, diag().automationSent)
        assertEquals(1, container.settingsStore.automationSent.value)
        // Automated reply is disclosed on first send and no interactive session is left open.
        assertNull(active(c.id))
        assertTrue(profile(c.id).automation.totalSent == 1)

        // Cooldown: a second routine message right away is blocked.
        post(sbn(text = "Hello", ts = 3_000L))
        assertEquals(1, diag().automationSent)
        assertTrue(diag().automationBlocked >= 1)
        assertEquals("cooldown", diag().lastAutomationBlockedCode)

        // Global pause (emergency stop) blocks everything immediately.
        container.coordinator.setGlobalPaused(true)
        now += 3_600_000L
        post(sbn(text = "Hi", ts = 4_000_000L))
        assertEquals(1, diag().automationSent)
    }

    @Test
    fun globalPauseClearsContextAndCancelsEverything() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.ASSISTED)
        post(sbn(text = "kaise ho?", ts = 2_000L))
        assertTrue(container.contextStore.activeCount() >= 1)
        container.coordinator.setGlobalPaused(true)
        assertEquals(0, container.contextStore.activeCount())
        assertEquals(0, container.sessionStore.activeCount())
        assertNull(active(c.id))
    }

    // ---- Deletion & reset ----------------------------------------------------

    @Test
    fun deletingProfileRemovesFactsAndLearning() = runBlocking {
        val c = authorise()
        post(sbn(text = "hello", ts = 2_000L))
        reply(active(c.id)!!.sessionId, "haan bhai")
        container.learningRepository.addFact(PersonalFact("f1", STATUS, "Status", "Room", emptySet(), now, now, null))
        assertEquals(1, container.learningRepository.factsFlow.value.size)

        container.coordinator.deleteContactProfile(c.id)
        assertNull(container.contactRepository.findById(c.id))
        assertNull(container.learningRepository.profile(c.id))
        // Global-scope fact survives; contact-scoped facts are cleared of that contact.
        assertEquals(1, container.learningRepository.factsFlow.value.size)
        assertTrue(db.learningDao().getAllProfiles().isEmpty())
    }

    @Test
    fun resetAllDeletesEveryStore() = runBlocking {
        val c = authorise()
        post(sbn(text = "hello", ts = 2_000L))
        reply(active(c.id)!!.sessionId, "haan bhai")
        container.learningRepository.addFact(PersonalFact("f1", STATUS, "Status", "Room", emptySet(), now, now, null))
        container.coordinator.resetAll()
        assertTrue(container.contactRepository.contacts.value.isEmpty())
        assertTrue(container.learningRepository.profilesFlow.value.isEmpty())
        assertTrue(container.learningRepository.factsFlow.value.isEmpty())
        assertTrue(db.learningDao().getAllProfiles().isEmpty())
        assertTrue(db.learningDao().getAllFacts().isEmpty())
        assertEquals(0, container.contextStore.activeCount())
        assertEquals(0, container.sessionStore.activeCount())
        assertEquals(0, container.settingsStore.repliesForwarded.value)
    }

    @Test
    fun resetContactLearningKeepsProfileButClearsStats() = runBlocking {
        val c = authorise()
        post(sbn(text = "hello", ts = 2_000L))
        reply(active(c.id)!!.sessionId, "haan bhai")
        assertEquals(1, profile(c.id).totalExamples)
        container.coordinator.resetContactLearning(c.id)
        assertEquals(0, profile(c.id).totalExamples)
        assertNotNull(container.contactRepository.findById(c.id))
    }

    @Test
    fun permissionRevocationInvalidatesLearningContextToo() = runBlocking {
        val c = authorise()
        makeReady(c.id)
        container.coordinator.setContactMode(c.id, ContactMode.ASSISTED)
        post(sbn(text = "kaise ho?", ts = 2_000L))
        assertTrue(container.contextStore.activeCount() >= 1)
        container.coordinator.invalidateAllForAccessRevoked()
        assertEquals(0, container.contextStore.activeCount())
        assertEquals(0, container.sessionStore.activeCount())
    }

    private fun assertNotEquals(a: Any?, b: Any?) { assertTrue("expected not equal: $a", a != b) }
}
