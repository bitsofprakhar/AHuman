package com.ahuman.assistant.data.contacts

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.ahuman.assistant.model.ContactPreferences
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentityConfidence
import com.ahuman.assistant.model.IdentitySource
import com.ahuman.assistant.testsupport.FakeCipher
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ContactRepositoryTest {

    private lateinit var db: ContactDatabase
    private lateinit var dao: ContactDao
    private lateinit var cipher: FakeCipher
    private lateinit var repo: RoomContactRepository
    private var now = 100_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, ContactDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.contactDao()
        cipher = FakeCipher()
        repo = RoomContactRepository(dao, cipher, clock = { now })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun identity(shortcut: String) = ConversationIdentity.create(shortcut, null)!!
    private fun titleIdentity(title: String) = ConversationIdentity.create(null, title)!!

    @Test
    fun newProfileDefaultsToAuthorisedButLearningDisabled() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        assertTrue(profile.authorised)
        assertFalse(profile.learningEnabled)
        assertFalse(profile.paused)
        assertTrue(profile.allowsProcessing.not()) // learning off => not processing
        assertEquals(IdentitySource.SHORTCUT_ID, profile.identitySource)
        assertEquals(IdentityConfidence.HIGH, profile.identityConfidence)
        assertEquals(now, profile.createdAtMs)
        assertEquals(now, profile.updatedAtMs)
        assertEquals(now, profile.lastSeenAtMs)
        assertEquals("Alice", profile.lastObservedLabel)
        assertEquals(listOf(profile), repo.contacts.value)
    }

    @Test
    fun titleFallbackProfileHasLowConfidence() = runBlocking {
        val profile = repo.authorise(titleIdentity("bob"), "Bob", "Bob", now)
        assertEquals(IdentitySource.CONVERSATION_TITLE, profile.identitySource)
        assertEquals(IdentityConfidence.LOW, profile.identityConfidence)
    }

    @Test
    fun profileAndPermissionsPersistAcrossRepositoryReload() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        repo.setLearningEnabled(profile.id, true, now + 10)
        repo.setPaused(profile.id, true, now + 20)

        // Simulate a fresh process: new repository over the same database.
        val reloaded = RoomContactRepository(dao, cipher, clock = { now + 30 })
        reloaded.load()
        val stored = reloaded.findById(profile.id)
        assertNotNull(stored)
        assertEquals("Alice", stored!!.displayLabel)
        assertTrue(stored.authorised)
        assertTrue(stored.learningEnabled)
        assertTrue(stored.paused)
        assertEquals(profile.id, stored.id)
        assertEquals("shortcut:chat-a", stored.identityKey)
    }

    @Test
    fun permissionsAreIsolatedPerContact() = runBlocking {
        val a = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        val b = repo.authorise(identity("chat-b"), "Bob", "Bob", now)

        repo.setLearningEnabled(a.id, true, now)
        repo.setPaused(b.id, true, now)

        val aAfter = repo.findById(a.id)!!
        val bAfter = repo.findById(b.id)!!
        assertTrue(aAfter.learningEnabled)
        assertFalse(aAfter.paused)
        assertFalse(bAfter.learningEnabled)
        assertTrue(bAfter.paused)
        assertTrue(aAfter.allowsProcessing)
        assertFalse(bAfter.allowsProcessing)
    }

    @Test
    fun duplicateDisplayNamesRemainIndependentProfiles() = runBlocking {
        // Two different conversations that both happen to be saved as "Unknown".
        val a = repo.authorise(identity("chat-a"), "Unknown", "Unknown", now)
        val b = repo.authorise(identity("chat-b"), "Unknown", "Unknown", now)
        assertEquals("Unknown", a.displayLabel)
        assertEquals("Unknown", b.displayLabel)
        assertTrue(a.id != b.id)
        assertEquals(2, repo.contacts.value.size)

        repo.setLearningEnabled(a.id, true, now)
        assertTrue(repo.findById(a.id)!!.learningEnabled)
        assertFalse(repo.findById(b.id)!!.learningEnabled)

        repo.delete(a.id)
        assertNull(repo.findById(a.id))
        assertNotNull(repo.findById(b.id))
    }

    @Test
    fun observedNameChangeRequiresConfirmationAndNeverAutoApplies() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)

        // WhatsApp now shows a different name for the same stable conversation.
        now += 1_000
        val afterSeen = repo.recordSeen(profile.id, "Alice Smith", now)!!
        assertEquals("Alice", afterSeen.displayLabel)
        assertEquals("Alice Smith", afterSeen.lastObservedLabel)
        assertTrue(afterSeen.nameChangePending)
        assertEquals(now, afterSeen.lastSeenAtMs)

        // Another message with the same new name keeps the suggestion pending.
        now += 1_000
        val again = repo.recordSeen(profile.id, "Alice Smith", now)!!
        assertTrue(again.nameChangePending)
        assertEquals("Alice", again.displayLabel)

        // Declining clears the prompt but keeps the user's label.
        repo.dismissObservedNameChange(profile.id, now + 10)
        val declined = repo.findById(profile.id)!!
        assertFalse(declined.nameChangePending)
        assertEquals("Alice", declined.displayLabel)

        // A later different name re-triggers the suggestion.
        val third = repo.recordSeen(profile.id, "Alice S.", now + 20)!!
        assertTrue(third.nameChangePending)
        assertEquals("Alice S.", third.lastObservedLabel)

        // Confirming adopts the observed name.
        repo.applyObservedNameChange(profile.id, now + 30)
        val applied = repo.findById(profile.id)!!
        assertEquals("Alice S.", applied.displayLabel)
        assertFalse(applied.nameChangePending)
    }

    @Test
    fun seeingTheOriginalNameClearsPendingNameChange() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        repo.recordSeen(profile.id, "Someone Else", now + 1)
        assertTrue(repo.findById(profile.id)!!.nameChangePending)
        repo.recordSeen(profile.id, "Alice", now + 2)
        val after = repo.findById(profile.id)!!
        assertFalse(after.nameChangePending)
        assertEquals("Alice", after.lastObservedLabel)
    }

    @Test
    fun titleBasedProfileNeverSuggestsNameChanges() = runBlocking {
        val profile = repo.authorise(titleIdentity("bob"), "Bob", "Bob", now)
        val after = repo.recordSeen(profile.id, "Robert", now + 1)!!
        assertFalse(after.nameChangePending)
        assertEquals("Bob", after.displayLabel)
    }

    @Test
    fun manualLabelUpdateClearsPendingNameChange() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        repo.recordSeen(profile.id, "Alice Smith", now + 1)
        assertTrue(repo.updateLabel(profile.id, "Best friend", now + 2))
        val after = repo.findById(profile.id)!!
        assertEquals("Best friend", after.displayLabel)
        assertFalse(after.nameChangePending)
        // Blank labels are rejected.
        assertFalse(repo.updateLabel(profile.id, "   ", now + 3))
    }

    @Test
    fun revokeDisablesLearningAndReauthoriseKeepsPermissionsOffByDefault() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        repo.setLearningEnabled(profile.id, true, now)

        repo.setAuthorised(profile.id, false, now + 1)
        val revoked = repo.findById(profile.id)!!
        assertFalse(revoked.authorised)
        assertFalse(revoked.learningEnabled)
        assertFalse(revoked.allowsProcessing)

        repo.setAuthorised(profile.id, true, now + 2)
        val restored = repo.findById(profile.id)!!
        assertTrue(restored.authorised)
        assertFalse(restored.learningEnabled) // explicitly off until the user enables it
        assertEquals(now + 2, restored.authorisedAtMs)
    }

    @Test
    fun authoriseOnExistingRevokedProfileReusesIdAndLabel() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        repo.setAuthorised(profile.id, false, now + 1)
        val again = repo.authorise(identity("chat-a"), "", "Alice (WA)", now + 2)
        assertEquals(profile.id, again.id)
        assertTrue(again.authorised)
        assertFalse(again.learningEnabled)
        assertEquals("Alice", again.displayLabel) // existing user-approved label kept when none supplied
    }

    @Test
    fun deleteRemovesOnlyThatProfileAndDeleteAllClearsEverything() = runBlocking {
        val a = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        val b = repo.authorise(identity("chat-b"), "Bob", "Bob", now)
        assertTrue(repo.delete(a.id))
        assertNull(repo.findById(a.id))
        assertNotNull(repo.findById(b.id))
        repo.deleteAll()
        assertTrue(repo.contacts.value.isEmpty())
        assertNull(repo.findById(b.id))
    }

    @Test
    fun sensitiveFieldsAreEncryptedAtRest() = runBlocking {
        val profile = repo.authorise(identity("chat-secret-identifier"), "Secret Name", "Secret Name", now)
        repo.updatePreferences(
            profile.id,
            ContactPreferences(preferredTone = "warm", languages = setOf("hinglish")),
            now,
        )
        val entity = dao.getAll().single()
        assertFalse(entity.identityCiphertext.contains("chat-secret-identifier"))
        assertFalse(entity.displayNameCiphertext.contains("Secret Name"))
        assertFalse(entity.lastObservedNameCiphertext!!.contains("Secret Name"))
        assertFalse(entity.preferencesCiphertext!!.contains("hinglish"))
        assertTrue(entity.identityCiphertext.startsWith(FakeCipher.PREFIX))
        assertTrue(entity.displayNameCiphertext.startsWith(FakeCipher.PREFIX))

        // Round-trip through a fresh repository decrypts correctly.
        val reloaded = RoomContactRepository(dao, cipher, clock = { now })
        reloaded.load()
        val stored = reloaded.findById(profile.id)!!
        assertEquals("shortcut:chat-secret-identifier", stored.identityKey)
        assertEquals("Secret Name", stored.displayLabel)
    }

    @Test
    fun preferencesRoundTripAndDefaultEmpty() = runBlocking {
        val profile = repo.authorise(identity("chat-a"), "Alice", "Alice", now)
        assertTrue(profile.preferences.isEmpty)

        val prefs = ContactPreferences(
            preferredTone = "casual",
            formality = 0.25f,
            languages = setOf("en", "hi", "hinglish"),
            emojiUsage = 0.75f,
            replyLength = "short",
            personalisationConfidence = 0.8f,
            evaluatedInteractions = 52,
        )
        assertTrue(repo.updatePreferences(profile.id, prefs, now + 1))

        val reloaded = RoomContactRepository(dao, cipher, clock = { now })
        reloaded.load()
        assertEquals(prefs, reloaded.findById(profile.id)!!.preferences)
    }

    @Test
    fun undecryptableRowIsSkippedWithoutCrashing() = runBlocking {
        dao.upsert(
            ContactEntity(
                id = "ct_corrupt",
                identityCiphertext = "not-a-valid-ciphertext",
                identitySource = "SHORTCUT_ID",
                displayNameCiphertext = "also-invalid",
                lastObservedNameCiphertext = null,
                authorised = true,
                learningEnabled = true,
                paused = false,
                nameChangePending = false,
                createdAtMs = 1,
                updatedAtMs = 1,
                authorisedAtMs = 1,
                lastSeenAtMs = null,
                preferencesCiphertext = null,
            )
        )
        val loaded = RoomContactRepository(dao, cipher, clock = { now })
        loaded.load()
        assertTrue(loaded.contacts.value.isEmpty())
        assertNull(loaded.findById("ct_corrupt"))
    }
}
