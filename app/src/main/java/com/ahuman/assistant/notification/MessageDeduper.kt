package com.ahuman.assistant.notification

import java.security.MessageDigest

/**
 * In-memory, bounded deduplicator for incoming messages.
 *
 * WhatsApp frequently re-posts or updates the same notification (for example
 * when the notification shade re-binds, when the notification is refreshed, or
 * when extras change). Such reposts must not be counted as new messages or
 * create duplicate reply sessions.
 *
 * A message is identified by a SHA-256 fingerprint over:
 *   conversation identity key + message timestamp + sender + message text.
 * Identical consecutive messages sent at different times therefore remain
 * distinct, while a repost of the same message is recognised. Only hashes are
 * kept, in memory, bounded and time-limited; message text is never stored.
 */
class MessageDeduper(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    private val seen = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > maxEntries
    }

    /**
     * Records the message and returns true if this is a newly seen message,
     * false if an equivalent message was already recorded (update/repost).
     */
    @Synchronized
    fun markIfNew(identityKey: String, message: IncomingMessage): Boolean {
        val now = clock()
        purgeExpired(now)
        val fingerprint = fingerprint(identityKey, message)
        val alreadySeen = seen.containsKey(fingerprint)
        seen[fingerprint] = now
        return !alreadySeen
    }

    @Synchronized
    fun clear() {
        seen.clear()
    }

    @Synchronized
    internal fun size(): Int = seen.size

    private fun purgeExpired(now: Long) {
        val iterator = seen.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value > ttlMs) iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 512
        const val DEFAULT_TTL_MS = 24 * 60 * 60 * 1000L

        /** Deterministic, non-reversible fingerprint of one incoming message. */
        fun fingerprint(identityKey: String, message: IncomingMessage): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(identityKey.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(message.messageTimestampMs.toString().toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(message.senderName.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(message.messageText.toByteArray(Charsets.UTF_8))
            return hex(digest.digest(), 16)
        }

        private fun hex(bytes: ByteArray, count: Int): String {
            val chars = CharArray(count * 2)
            val digits = "0123456789abcdef"
            for (i in 0 until count) {
                val b = bytes[i].toInt()
                chars[i * 2] = digits[(b shr 4) and 0x0F]
                chars[i * 2 + 1] = digits[b and 0x0F]
            }
            return String(chars)
        }
    }
}
