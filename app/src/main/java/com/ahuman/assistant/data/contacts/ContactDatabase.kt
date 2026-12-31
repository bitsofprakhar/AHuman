package com.ahuman.assistant.data.contacts

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ahuman.assistant.data.learning.LearningDao
import com.ahuman.assistant.data.learning.LearningProfileEntity
import com.ahuman.assistant.data.learning.PersonalFactEntity
import com.ahuman.assistant.data.learning.SessionMetaEntity

/**
 * Persisted contact profile.
 *
 * Sensitive text columns (identity key, display label, last observed label,
 * preferences) are stored only as authenticated ciphertext produced by a
 * Keystore-backed cipher. No message content, reply text or PendingIntent
 * fields exist in this schema.
 */
@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val id: String,
    val identityCiphertext: String,
    val identitySource: String,
    val displayNameCiphertext: String,
    val lastObservedNameCiphertext: String?,
    val authorised: Boolean,
    val learningEnabled: Boolean,
    val paused: Boolean,
    val nameChangePending: Boolean,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val authorisedAtMs: Long?,
    val lastSeenAtMs: Long?,
    val preferencesCiphertext: String?,
)

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY createdAtMs ASC")
    suspend fun getAll(): List<ContactEntity>

    @Query("SELECT * FROM contacts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ContactEntity)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM contacts")
    suspend fun deleteAll()
}

@Database(
    entities = [
        ContactEntity::class,
        LearningProfileEntity::class,
        PersonalFactEntity::class,
        SessionMetaEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class ContactDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao

    abstract fun learningDao(): LearningDao

    companion object {
        private const val DB_NAME = "ahuman.db"

        @Volatile
        private var instance: ContactDatabase? = null

        /** v1 → v2: learning profiles, personal facts and session metadata. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `learning_profiles` (" +
                        "`contactId` TEXT NOT NULL, `profileCiphertext` TEXT NOT NULL, " +
                        "`mode` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`contactId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `personal_facts` (" +
                        "`id` TEXT NOT NULL, `factCiphertext` TEXT NOT NULL, " +
                        "`updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_meta` (" +
                        "`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))",
                )
            }
        }

        fun getInstance(context: Context): ContactDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ContactDatabase::class.java,
                    DB_NAME,
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}


