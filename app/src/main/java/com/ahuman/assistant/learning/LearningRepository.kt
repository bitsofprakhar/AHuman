package com.ahuman.assistant.learning

import com.ahuman.assistant.data.contacts.ContactRepository
import com.ahuman.assistant.data.contacts.PayloadCipher
import com.ahuman.assistant.data.learning.LearningStore
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.knowledge.PersonalKnowledgeCodec
import com.ahuman.assistant.model.ContactPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns per-contact [LearningProfile]s and user-saved [PersonalFact]s.
 *
 * - Profiles and facts are persisted only as Keystore-encrypted JSON.
 * - Each contact's learning is completely independent.
 * - Updates are serialised through a mutex so concurrent notifications for the
 *   same contact cannot lose an update.
 * - Corrupt or undecryptable records are skipped safely (never crash).
 */
class LearningRepository(
    private val store: LearningStore,
    private val cipher: PayloadCipher,
    private val contactRepository: ContactRepository,
    private val engine: LearningEngine = LearningEngine(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val profiles = HashMap<String, LearningProfile>()
    private val facts = LinkedHashMap<String, PersonalFact>()

    private val _profilesFlow = MutableStateFlow<Map<String, LearningProfile>>(emptyMap())
    val profilesFlow: StateFlow<Map<String, LearningProfile>> = _profilesFlow.asStateFlow()

    private val _factsFlow = MutableStateFlow<List<PersonalFact>>(emptyList())
    val factsFlow: StateFlow<List<PersonalFact>> = _factsFlow.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    /** Becomes true once persisted profiles and facts have been loaded. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    suspend fun load() {
        mutex.withLock {
            profiles.clear()
            facts.clear()
            for (contactId in store.encryptedProfiles.value.keys) {
                val ct = store.cachedProfileCipher(contactId) ?: continue
                val decoded = runCatching { LearningProfileCodec.decode(cipher.decrypt(ct)) }.getOrNull()
                if (decoded != null && decoded.contactId == contactId) {
                    profiles[contactId] = decoded
                }
            }
            for ((id, ct) in store.encryptedFacts.value) {
                val fact = runCatching { PersonalKnowledgeCodec.decode(cipher.decrypt(ct)) }.getOrNull() ?: continue
                if (fact.id == id) facts[id] = fact
            }
            publishProfiles()
            publishFacts()
            _loaded.value = true
        }
    }

    private fun publishProfiles() {
        val copy = HashMap<String, LearningProfile>()
        for (e in profiles) copy[e.key] = e.value
        _profilesFlow.value = copy
    }

    fun profileOrNew(contactId: String): LearningProfile =
        profiles[contactId] ?: engine.newProfile(contactId, clock())

    fun profile(contactId: String): LearningProfile? = profiles[contactId]

    suspend fun update(contactId: String, transform: (LearningProfile) -> LearningProfile): LearningProfile =
        mutex.withLock {
            val current = profiles[contactId] ?: engine.newProfile(contactId, clock())
            val updated = transform(current)
            profiles[contactId] = updated
            persistProfile(updated)
            publishProfiles()
            syncContactPreferences(updated)
            updated
        }

    suspend fun setMode(contactId: String, mode: ContactMode): LearningProfile =
        update(contactId) { engine.setMode(it, mode, clock()) }

    suspend fun resetLearning(contactId: String): LearningProfile =
        update(contactId) { engine.resetLearning(it, clock()) }

    suspend fun deleteProfile(contactId: String) {
        mutex.withLock {
            profiles.remove(contactId)
            store.deleteProfile(contactId)
            publishProfiles()
            runCatching {
                contactRepository.updatePreferences(contactId, ContactPreferences(), clock())
            }
        }
    }

    suspend fun deleteAll() {
        mutex.withLock {
            profiles.clear()
            facts.clear()
            store.deleteEverything()
            publishProfiles()
            _factsFlow.value = emptyList()
        }
    }

    private suspend fun persistProfile(profile: LearningProfile) {
        runCatching {
            store.putProfile(
                profile.contactId,
                LearningProfileCodec.encode(profile),
                profile.mode.name,
                profile.lastUpdatedAtMs,
            )
        }
    }

    private suspend fun syncContactPreferences(profile: LearningProfile) {
        // Keep the Phase 2 reserved preferences structure up to date for compatibility.
        runCatching {
            val derived = engine.derivePreferences(profile, clock())
            val existing = contactRepository.findById(profile.contactId) ?: return@runCatching
            if (existing.preferences != derived) {
                contactRepository.updatePreferences(profile.contactId, derived, clock())
            }
        }
    }

    // ---- personal facts -------------------------------------------------------

    suspend fun addFact(fact: PersonalFact) {
        mutex.withLock {
            val cleaned = fact.copy(
                label = fact.label.trim().take(60),
                value = fact.value.trim().take(300),
                updatedAtMs = clock(),
            )
            facts[cleaned.id] = cleaned
            runCatching { store.putFact(cleaned.id, PersonalKnowledgeCodec.encode(cleaned), cleaned.updatedAtMs) }
            publishFacts()
        }
    }

    suspend fun updateFact(fact: PersonalFact) {
        addFact(fact.copy(updatedAtMs = clock()))
    }

    suspend fun deleteFact(id: String) {
        mutex.withLock {
            facts.remove(id)
            runCatching { store.deleteFact(id) }
            publishFacts()
        }
    }

    suspend fun deleteAllFacts() {
        mutex.withLock {
            facts.clear()
            runCatching { store.deleteAllFacts() }
            publishFacts()
        }
    }

    /** Deletes facts that were restricted to [contactId] only, when the contact profile is deleted. */
    suspend fun removeContactScope(contactId: String) {
        mutex.withLock {
            val affected = facts.values.filter { contactId in it.contactIds }
            for (fact in affected) {
                val remaining = fact.contactIds - contactId
                val updated = if (remaining.isEmpty()) fact.copy(contactIds = emptySet()) else fact.copy(contactIds = remaining)
                facts[fact.id] = updated
                runCatching { store.putFact(updated.id, PersonalKnowledgeCodec.encode(updated), clock()) }
            }
            if (affected.isNotEmpty()) publishFacts()
        }
    }

    fun activeFacts(nowMs: Long): List<PersonalFact> = facts.values.filter { !it.isExpired(nowMs) }

    fun factsFor(contactId: String, nowMs: Long): List<PersonalFact> =
        facts.values.filter { !it.isExpired(nowMs) && it.isVisibleTo(contactId) }

    private fun publishFacts() {
        _factsFlow.value = facts.values.sortedBy { it.createdAtMs }
    }

    fun summary(profile: LearningProfile, targetPercent: Int, nowMs: Long = clock()): LearningSummary =
        ConfidenceEngine.summarize(profile, nowMs, targetPercent)
}
