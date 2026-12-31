package com.ahuman.assistant.notification

import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentitySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationIdentityResolverTest {

    private fun hint(key: String, shortcut: String? = null, title: String? = null) =
        ActiveConversationHint(notificationKey = key, shortcutId = shortcut, normalizedTitle = title)

    @Test
    fun shortcutIdIsPreferredAndStable() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = "chat-42",
            normalizedTitle = "alice",
            activeConversations = listOf(hint("n1", "chat-42", "alice"), hint("n2", null, "alice")),
        )
        assertFalse(r.ambiguous)
        assertEquals(IdentitySource.SHORTCUT_ID, r.identity?.source)
        assertEquals("shortcut:chat-42", r.identity?.key)
    }

    @Test
    fun titleIsRejectedWhenAnotherActiveConversationSharesIt() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = null,
            normalizedTitle = "alice",
            activeConversations = listOf(
                hint("n1", null, "alice"),
                hint("n2", "chat-7", "alice"),
            ),
        )
        assertTrue(r.ambiguous)
        assertNull(r.identity)
    }

    @Test
    fun titleIsAcceptedWhenUnambiguous() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = null,
            normalizedTitle = "bob",
            activeConversations = listOf(hint("n1", null, "bob"), hint("n2", "chat-7", "carol")),
        )
        assertFalse(r.ambiguous)
        assertEquals(IdentitySource.CONVERSATION_TITLE, r.identity?.source)
        assertEquals("title:bob", r.identity?.key)
    }

    @Test
    fun noShortcutAndNoTitleYieldsNoIdentityNotAmbiguous() {
        val r = ConversationIdentityResolver.resolve("n1", null, null, emptyList())
        assertFalse(r.ambiguous)
        assertNull(r.identity)
    }

    @Test
    fun ownNotificationKeyDoesNotCountAsCompetitor() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = null,
            normalizedTitle = "zoe",
            activeConversations = listOf(hint("n1", null, "zoe")),
        )
        assertFalse(r.ambiguous)
        assertEquals("title:zoe", r.identity?.key)
    }

    @Test
    fun titleBasedIdentityDiffersFromShortcutIdentityForSameName() {
        val byTitle = ConversationIdentity.create(null, "alice")
        val byShortcut = ConversationIdentity.create("chat-1", null)
        assertTrue(byTitle!!.contactId != byShortcut!!.contactId)
    }

    @Test
    fun genericTitleWithoutStableIdIsNotAnIdentity() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = null,
            normalizedTitle = "whatsapp",
            activeConversations = emptyList(),
        )
        assertTrue(r.genericTitle)
        assertFalse(r.ambiguous)
        assertNull(r.identity)
    }

    @Test
    fun genericLookingTitleWithStableIdStillUsesStableId() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = "chat-9",
            normalizedTitle = "whatsapp",
            activeConversations = emptyList(),
        )
        assertFalse(r.genericTitle)
        assertEquals(IdentitySource.SHORTCUT_ID, r.identity?.source)
        assertEquals("shortcut:chat-9", r.identity?.key)
    }

    @Test
    fun unknownIsALegitimateContactNameNotAGenericTitle() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = null,
            normalizedTitle = "unknown",
            activeConversations = emptyList(),
        )
        assertFalse(r.genericTitle)
        assertFalse(r.ambiguous)
        assertEquals(IdentitySource.CONVERSATION_TITLE, r.identity?.source)
        assertEquals("title:unknown", r.identity?.key)
    }

    @Test
    fun titleMatchIsAmbiguousWhenAnotherConversationWithStableIdSharesTheName() {
        val r = ConversationIdentityResolver.resolve(
            notificationKey = "n1",
            shortcutId = null,
            normalizedTitle = "unknown",
            activeConversations = listOf(
                hint("n1", null, "unknown"),
                hint("n2", "chat-7", "unknown"),
            ),
        )
        assertTrue(r.ambiguous)
        assertNull(r.identity)
    }
}
