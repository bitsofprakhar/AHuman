package com.ahuman.assistant.data.contacts

import com.ahuman.assistant.model.ContactPreferences
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentitySource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persistent storage for authorised contact profiles and their permissions.
 * Only metadata is stored — never message content, reply text or
 * PendingIntents.
 */
interface ContactRepository {
    /** All stored profiles, keyed by creation time. Includes revoked profiles. */
    val contacts: StateFlow<List<ContactProfile>>

    /** Loads persisted profiles into [contacts]. Safe to call more than once. */
    suspend fun load()

    suspend fun findById(contactId: String): ContactProfile?

    /** Creates or re-enables a profile. New profiles start with learning disabled. */
    suspend fun authorise(
        identity: ConversationIdentity,
        displayLabel: String,
        observedLabel: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): ContactProfile

    suspend fun setLearningEnabled(contactId: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean

    suspend fun setPaused(contactId: String, paused: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean

    /** Revokes or restores authorisation. Revoking also disables learning. */
    suspend fun setAuthorised(contactId: String, authorised: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean

    suspend fun updateLabel(contactId: String, newLabel: String, nowMs: Long = System.currentTimeMillis()): Boolean

    /** Detects an observed WhatsApp display-name change. Never changes the label automatically. */
    suspend fun recordSeen(contactId: String, observedLabel: String?, nowMs: Long = System.currentTimeMillis()): ContactProfile?

    /** User confirmed: adopt the latest observed WhatsApp name as display label. */
    suspend fun applyObservedNameChange(contactId: String, nowMs: Long = System.currentTimeMillis()): Boolean

    /** User declined the suggested name change. */
    suspend fun dismissObservedNameChange(contactId: String, nowMs: Long = System.currentTimeMillis()): Boolean

    /** Persists the reserved AI preference structure (no learning logic here). */
    suspend fun updatePreferences(contactId: String, preferences: ContactPreferences, nowMs: Long = System.currentTimeMillis()): Boolean

    suspend fun delete(contactId: String): Boolean

    suspend fun deleteAll()
}

/**
 * Room-backed implementation. Encrypts all sensitive text columns before
 * writing and decrypts them on load. Rows that cannot be decrypted (for
 * example after a Keystore key reset) are skipped rather than crashing.
 */
class RoomContactRepository(
    private val dao: ContactDao,
    private val cipher: PayloadCipher,
    private val clock: () -> Long = System::currentTimeMillis,
) : ContactRepository {

    private val _contacts = MutableStateFlow<List<ContactProfile>>(emptyList())
    override val contacts: StateFlow<List<ContactProfile>> = _contacts.asStateFlow()

    override suspend fun load() {
        refresh()
    }

    override suspend fun findById(contactId: String): ContactProfile? =
        _contacts.value.firstOrNull { it.id == contactId } ?: run {
            // Cache may not include a row written by another process/instance.
            val entity = dao.getById(contactId) ?: return@run null
            toDomain(entity)
        }

    override suspend fun authorise(
        identity: ConversationIdentity,
        displayLabel: String,
        observedLabel: String?,
        nowMs: Long,
    ): ContactProfile {
        val existing = findById(identity.contactId)
        val cleanedObserved = observedLabel?.trim()?.takeIf { it.isNotEmpty() }
        val label = displayLabel.trim().ifEmpty { cleanedObserved.orEmpty() }
            .ifEmpty { existing?.displayLabel.orEmpty() }
            .ifEmpty { defaultLabel(identity.source) }
        val profile = if (existing == null) {
            ContactProfile(
                id = identity.contactId,
                identityKey = identity.key,
                identitySource = identity.source,
                displayLabel = label,
                authorised = true,
                learningEnabled = false,
                paused = false,
                lastObservedLabel = cleanedObserved ?: label,
                nameChangePending = false,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
                authorisedAtMs = nowMs,
                lastSeenAtMs = nowMs,
            )
        } else {
            existing.copy(
                displayLabel = if (displayLabel.isNotBlank()) label else existing.displayLabel,
                authorised = true,
                learningEnabled = false,
                paused = false,
                authorisedAtMs = nowMs,
                updatedAtMs = nowMs,
            )
        }
        write(profile)
        refresh()
        return profile
    }

    override suspend fun setLearningEnabled(contactId: String, enabled: Boolean, nowMs: Long): Boolean =
        mutate(contactId) { it.copy(learningEnabled = enabled, updatedAtMs = nowMs) }

    override suspend fun setPaused(contactId: String, paused: Boolean, nowMs: Long): Boolean =
        mutate(contactId) { it.copy(paused = paused, updatedAtMs = nowMs) }

    override suspend fun setAuthorised(contactId: String, authorised: Boolean, nowMs: Long): Boolean =
        mutate(contactId) {
            if (authorised) {
                it.copy(
                    authorised = true,
                    learningEnabled = false,
                    paused = false,
                    authorisedAtMs = nowMs,
                    updatedAtMs = nowMs,
                )
            } else {
                it.copy(
                    authorised = false,
                    learningEnabled = false,
                    updatedAtMs = nowMs,
                )
            }
        }

    override suspend fun updateLabel(contactId: String, newLabel: String, nowMs: Long): Boolean {
        val label = newLabel.trim()
        if (label.isEmpty()) return false
        return mutate(contactId) { it.copy(displayLabel = label, nameChangePending = false, updatedAtMs = nowMs) }
    }

    override suspend fun recordSeen(contactId: String, observedLabel: String?, nowMs: Long): ContactProfile? {
        val current = findById(contactId) ?: return null
        val observed = observedLabel?.trim()?.takeIf { it.isNotEmpty() }
        var updated = current.copy(lastSeenAtMs = nowMs, updatedAtMs = nowMs)
        if (observed != null && current.identitySource == IdentitySource.SHORTCUT_ID) {
            updated = when {
                observed.equals(current.displayLabel, ignoreCase = true) ->
                    updated.copy(nameChangePending = false, lastObservedLabel = observed)
                observed.equals(current.lastObservedLabel, ignoreCase = true) ->
                    updated // same pending name; keep current pending flag
                else ->
                    updated.copy(nameChangePending = true, lastObservedLabel = observed)
            }
        }
        if (updated != current) {
            write(updated)
            refresh()
        }
        return updated
    }

    override suspend fun applyObservedNameChange(contactId: String, nowMs: Long): Boolean {
        val current = findById(contactId) ?: return false
        val newLabel = current.lastObservedLabel?.trim().orEmpty()
        if (newLabel.isEmpty()) return false
        return mutate(contactId) {
            it.copy(displayLabel = newLabel, nameChangePending = false, updatedAtMs = nowMs)
        }
    }

    override suspend fun dismissObservedNameChange(contactId: String, nowMs: Long): Boolean =
        mutate(contactId) { it.copy(nameChangePending = false, updatedAtMs = nowMs) }

    override suspend fun updatePreferences(contactId: String, preferences: ContactPreferences, nowMs: Long): Boolean =
        mutate(contactId) { it.copy(preferences = preferences, updatedAtMs = nowMs) }

    override suspend fun delete(contactId: String): Boolean {
        val existed = findById(contactId) != null
        dao.deleteById(contactId)
        refresh()
        return existed
    }

    override suspend fun deleteAll() {
        dao.deleteAll()
        _contacts.value = emptyList()
    }

    private suspend fun mutate(contactId: String, transform: (ContactProfile) -> ContactProfile): Boolean {
        val current = findById(contactId) ?: return false
        write(transform(current))
        refresh()
        return true
    }

    private suspend fun write(profile: ContactProfile) {
        dao.upsert(toEntity(profile))
    }

    private suspend fun refresh() {
        val loaded = dao.getAll().mapNotNull(::toDomain)
        _contacts.value = loaded
    }

    private fun toDomain(entity: ContactEntity): ContactProfile? {
        return try {
            val prefs = entity.preferencesCiphertext?.let { ciphertext ->
                runCatching { ContactPreferencesCodec.decode(cipher.decrypt(ciphertext)) }
                    .getOrDefault(ContactPreferences())
            } ?: ContactPreferences()
            ContactProfile(
                id = entity.id,
                identityKey = cipher.decrypt(entity.identityCiphertext),
                identitySource = IdentitySource.valueOf(entity.identitySource),
                displayLabel = cipher.decrypt(entity.displayNameCiphertext),
                authorised = entity.authorised,
                learningEnabled = entity.learningEnabled,
                paused = entity.paused,
                lastObservedLabel = entity.lastObservedNameCiphertext?.let { cipher.decrypt(it) },
                nameChangePending = entity.nameChangePending,
                createdAtMs = entity.createdAtMs,
                updatedAtMs = entity.updatedAtMs,
                authorisedAtMs = entity.authorisedAtMs,
                lastSeenAtMs = entity.lastSeenAtMs,
                preferences = prefs,
            )
        } catch (_: Exception) {
            // Corrupt or undecryptable row: never crash, never expose raw data.
            null
        }
    }

    private fun toEntity(profile: ContactProfile): ContactEntity = ContactEntity(
        id = profile.id,
        identityCiphertext = cipher.encrypt(profile.identityKey),
        identitySource = profile.identitySource.name,
        displayNameCiphertext = cipher.encrypt(profile.displayLabel),
        lastObservedNameCiphertext = profile.lastObservedLabel?.let { cipher.encrypt(it) },
        authorised = profile.authorised,
        learningEnabled = profile.learningEnabled,
        paused = profile.paused,
        nameChangePending = profile.nameChangePending,
        createdAtMs = profile.createdAtMs,
        updatedAtMs = profile.updatedAtMs,
        authorisedAtMs = profile.authorisedAtMs,
        lastSeenAtMs = profile.lastSeenAtMs,
        preferencesCiphertext = if (profile.preferences.isEmpty) null else cipher.encrypt(ContactPreferencesCodec.encode(profile.preferences)),
    )

    private fun defaultLabel(source: IdentitySource): String = when (source) {
        IdentitySource.SHORTCUT_ID -> "WhatsApp contact"
        IdentitySource.CONVERSATION_TITLE -> "WhatsApp contact (title match)"
    }
}
