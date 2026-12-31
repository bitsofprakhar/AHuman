package com.ahuman.assistant.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageDeduperTest {

    private var now = 1_000_000L
    private val deduper = MessageDeduper(clock = { now }, maxEntries = 4, ttlMs = 10_000L)

    private fun msg(text: String, ts: Long, sender: String = "Alice") =
        IncomingMessage(senderName = sender, messageText = text, messageTimestampMs = ts)

    @Test
    fun firstOccurrenceIsNewSecondIsDuplicate() {
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
        assertFalse(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
        assertFalse(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
    }

    @Test
    fun identicalConsecutiveMessagesWithDifferentTimestampsAreDistinct() {
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("ok", 1000L)))
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("ok", 2000L)))
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("ok", 3000L)))
        // ...while a repost of any of them stays a duplicate.
        assertFalse(deduper.markIfNew("shortcut:chat-1", msg("ok", 2000L)))
    }

    @Test
    fun differentTextSameTimestampIsDistinct() {
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("first", 1000L)))
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("second", 1000L)))
    }

    @Test
    fun sameMessageInDifferentConversationsIsDistinct() {
        assertTrue(deduper.markIfNew("shortcut:chat-a", msg("hi", 1000L)))
        assertTrue(deduper.markIfNew("shortcut:chat-b", msg("hi", 1000L)))
    }

    @Test
    fun differentSenderSameTextAndTimestampIsDistinct() {
        assertTrue(deduper.markIfNew("title:groupish", msg("hi", 1000L, sender = "Alice")))
        assertTrue(deduper.markIfNew("title:groupish", msg("hi", 1000L, sender = "Bob")))
    }

    @Test
    fun fingerprintIsNotReversiblePlaintext() {
        val fp = MessageDeduper.fingerprint("shortcut:chat-1", msg("secret text", 1000L))
        assertEquals(32, fp.length)
        assertTrue(fp.all { it in "0123456789abcdef" })
        assertFalse(fp.contains("secret"))
        assertNotEquals(MessageDeduper.fingerprint("shortcut:chat-2", msg("secret text", 1000L)), fp)
    }

    @Test
    fun entriesExpireAfterTtl() {
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
        now += 10_001L
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
    }

    @Test
    fun memoryIsBounded() {
        for (i in 1..4) assertTrue(deduper.markIfNew("shortcut:chat-1", msg("m$i", i.toLong())))
        assertEquals(4, deduper.size())
        // Adds a 5th entry, evicting the least-recently used one.
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("m5", 5L)))
        assertEquals(4, deduper.size())
    }

    @Test
    fun clearForgetsEverything() {
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
        deduper.clear()
        assertTrue(deduper.markIfNew("shortcut:chat-1", msg("hello", 1000L)))
    }
}
