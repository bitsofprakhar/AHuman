package com.ahuman.assistant.data.learning

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.ahuman.assistant.data.contacts.PayloadCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Persisted learning state. Every sensitive column is an opaque ciphertext
 * produced by the Keystore-backed cipher; the database itself stores no
 * plaintext names, messages, replies or facts.
 */
@Entity(tableName = "learning_profiles")
data class LearningProfileEntity(
    @PrimaryKey val contactId: String,
    val profileCiphertext: String,
    val mode: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "personal_facts")
data class PersonalFactEntity(
    @PrimaryKey val id: String,
    val factCiphertext: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "session_meta")
data class SessionMetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Dao
interface LearningDao {
    @Query("SELECT * FROM learning_profiles")
    suspend fun getAllProfiles(): List<LearningProfileEntity>

    @Query("SELECT * FROM learning_profiles WHERE contactId = :contactId LIMIT 1")
    suspend fun getProfile(contactId: String): LearningProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(entity: LearningProfileEntity)

    @Query("DELETE FROM learning_profiles WHERE contactId = :contactId")
    suspend fun deleteProfile(contactId: String)

    @Query("DELETE FROM learning_profiles")
    suspend fun deleteAllProfiles()

    @Query("SELECT * FROM personal_facts")
    suspend fun getAllFacts(): List<PersonalFactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFact(entity: PersonalFactEntity)

    @Query("DELETE FROM personal_facts WHERE id = :id")
    suspend fun deleteFact(id: String)

    @Query("DELETE FROM personal_facts")
    suspend fun deleteAllFacts()

    @Query("SELECT value FROM session_meta WHERE `key` = :key LIMIT 1")
    suspend fun getMeta(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(entity: SessionMetaEntity)

    @Query("DELETE FROM session_meta")
    suspend fun deleteAllMeta()
}

/**
 * In-memory cache over the encrypted learning store. Keeps the latest profile
 * and fact snapshots as StateFlows so the UI updates reactively.
 */
class LearningStore(
    private val dao: LearningDao,
    private val cipher: PayloadCipher,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _profiles = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Raw encrypted profile payloads by contact id (never exposed decrypted). */
    val encryptedProfiles: StateFlow<Map<String, String>> = _profiles.asStateFlow()

    private val _factsSnapshot = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Raw encrypted personal-fact payloads by fact id. */
    val encryptedFacts: StateFlow<Map<String, String>> = _factsSnapshot.asStateFlow()

    private val profileCache = ConcurrentHashMap<String, String>()
    private val factCache = ConcurrentHashMap<String, String>()
    private val metaCache = ConcurrentHashMap<String, String>()

    suspend fun load() {
        profileCache.clear()
        factCache.clear()
        metaCache.clear()
        for (e in dao.getAllProfiles()) profileCache[e.contactId] = e.profileCiphertext
        for (e in dao.getAllFacts()) factCache[e.id] = e.factCiphertext
        for (k in META_KEYS) dao.getMeta(k)?.let { metaCache[k] = it }
        _profiles.value = profileCache.toMap()
        _factsSnapshot.value = factCache.toMap()
    }

    fun cachedProfileCipher(contactId: String): String? = profileCache[contactId]

    fun cachedFactCipher(id: String): String? = factCache[id]

    suspend fun putProfile(contactId: String, json: String, mode: String, nowMs: Long) {
        val ct = cipher.encrypt(json)
        dao.upsertProfile(LearningProfileEntity(contactId, ct, mode, nowMs))
        profileCache[contactId] = ct
        _profiles.value = profileCache.toMap()
    }

    suspend fun deleteProfile(contactId: String) {
        dao.deleteProfile(contactId)
        profileCache.remove(contactId)
        _profiles.value = profileCache.toMap()
    }

    suspend fun deleteAllProfiles() {
        dao.deleteAllProfiles()
        profileCache.clear()
        _profiles.value = emptyMap()
    }

    suspend fun putFact(id: String, json: String, nowMs: Long) {
        val ct = cipher.encrypt(json)
        dao.upsertFact(PersonalFactEntity(id, ct, nowMs))
        factCache[id] = ct
        _factsSnapshot.value = factCache.toMap()
    }

    suspend fun deleteFact(id: String) {
        dao.deleteFact(id)
        factCache.remove(id)
        _factsSnapshot.value = factCache.toMap()
    }

    suspend fun deleteAllFacts() {
        dao.deleteAllFacts()
        factCache.clear()
        _factsSnapshot.value = emptyMap()
    }

    suspend fun putMeta(key: String, telegraph: String) {
        val ct = cipher.encrypt(telegraph)
        dao.putMeta(SessionMetaEntity(key, ct))
        metaCache[key] = ct
    }

    fun cachedMetaCipher(key: String): String? = metaCache[key]

    suspend fun deleteAllMeta() {
        dao.deleteAllMeta()
        metaCache.clear()
    }

    suspend fun deleteEverything() {
        deleteAllProfiles()
        deleteAllFacts()
        deleteAllMeta()
    }

    companion object {
        const val META_AUTOMATION_DISCLOSED = "automation_disclosed"
        val META_KEYS = listOf(META_AUTOMATION_DISCLOSED)
    }
}
