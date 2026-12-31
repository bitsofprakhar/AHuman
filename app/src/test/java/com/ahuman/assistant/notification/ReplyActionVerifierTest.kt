package com.ahuman.assistant.notification

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReplyActionVerifierTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun pendingIntent(mutability: Int, packageName: String? = null): PendingIntent {
        val intent = if (packageName != null) {
            Intent().setPackage(packageName)
        } else {
            Intent("com.ahuman.test.ACTION")
        }
        return PendingIntent.getBroadcast(
            context,
            (Math.random() * 100000).toInt(),
            intent,
            mutability or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun replyAction(
        pi: PendingIntent,
        key: String = "reply_key",
        title: String = "Reply",
        allowFreeForm: Boolean = true,
        remoteInputLabel: String = "Reply",
    ): Notification.Action {
        val remoteInput = RemoteInput.Builder(key)
            .setLabel(remoteInputLabel)
            .setAllowFreeFormInput(allowFreeForm)
            .build()
        return Notification.Action.Builder(null, title, pi).addRemoteInput(remoteInput).build()
    }

    private fun notificationWith(vararg actions: Notification.Action): Notification {
        val builder = Notification.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Alice")
        actions.forEach { builder.addAction(it) }
        return builder.build()
    }

    @Test
    fun mutableWhatsAppReplyActionIsSupported() {
        // Robolectric's pending intents report their creator package as the app
        // under test, so the creator-package check is injected here to exercise
        // the full supported path.
        val pi = pendingIntent(PendingIntent.FLAG_MUTABLE)
        val result = ReplyActionVerifier.verify(notificationWith(replyAction(pi)), "com.whatsapp") { "com.whatsapp" }
        assertTrue(result is ActionVerification.Supported)
        val supported = result as ActionVerification.Supported
        assertEquals(listOf("reply_key"), supported.action.textResultKeys)
        assertEquals("Reply", supported.action.actionTitle)
    }

    @Test
    fun wrongCreatorPackageIsRejected() {
        val pi = pendingIntent(PendingIntent.FLAG_MUTABLE)
        val result = ReplyActionVerifier.verify(notificationWith(replyAction(pi)), "com.whatsapp") { "com.evil.app" }
        assertEquals(ActionVerification.Unsupported("unexpected_pending_intent_creator"), result)
    }

    @Test
    fun immutableReplyPendingIntentIsRejected() {
        val pi = pendingIntent(PendingIntent.FLAG_IMMUTABLE)
        val result = ReplyActionVerifier.verify(notificationWith(replyAction(pi)), "com.whatsapp")
        assertTrue(result is ActionVerification.Unsupported)
        assertTrue((result as ActionVerification.Unsupported).reason in setOf("immutable_reply_pending_intent", "unexpected_pending_intent_creator"))
    }

    @Test
    fun noActionsIsUnsupported() {
        val result = ReplyActionVerifier.verify(notificationWith(), "com.whatsapp")
        assertEquals(ActionVerification.Unsupported("no_actions"), result)
    }

    @Test
    fun plainActionWithoutRemoteInputIsIgnored() {
        val pi = pendingIntent(PendingIntent.FLAG_IMMUTABLE)
        val open = Notification.Action.Builder(null, "Open", pi).build()
        val result = ReplyActionVerifier.verify(notificationWith(open), "com.whatsapp")
        assertEquals(ActionVerification.Unsupported("no_reply_action"), result)
    }

    @Test
    fun nonReplyRemoteInputActionIsAmbiguous() {
        val pi = pendingIntent(PendingIntent.FLAG_MUTABLE)
        val action = replyAction(pi, title = "Quick note", remoteInputLabel = "Add note")
        val result = ReplyActionVerifier.verify(notificationWith(action), "com.whatsapp") { "com.whatsapp" }
        assertEquals(ActionVerification.Unsupported("ambiguous_remote_input_action"), result)
    }

    @Test
    fun twoReplyActionsAreAmbiguous() {
        val a = replyAction(pendingIntent(PendingIntent.FLAG_MUTABLE), key = "k1")
        val b = replyAction(pendingIntent(PendingIntent.FLAG_MUTABLE), key = "k2")
        val result = ReplyActionVerifier.verify(notificationWith(a, b), "com.whatsapp") { "com.whatsapp" }
        assertEquals(ActionVerification.Unsupported("multiple_reply_actions"), result)
    }

    @Test
    fun dataOnlyRemoteInputIsNotFreeFormText() {
        val pi = pendingIntent(PendingIntent.FLAG_MUTABLE)
        val remoteInput = RemoteInput.Builder("img").setAllowDataType("image/*", true).build()
        val action = Notification.Action.Builder(null, "Reply", pi).addRemoteInput(remoteInput).build()
        val result = ReplyActionVerifier.verify(notificationWith(action), "com.whatsapp")
        assertTrue(result is ActionVerification.Unsupported)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WhatsAppNotificationExtractorTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun sbn(packageName: String = "com.whatsapp", notification: Notification): android.service.notification.StatusBarNotification {
        return android.service.notification.StatusBarNotification(
            packageName,
            "com.ahuman.assistant",
            1,
            null,
            1,
            0,
            0,
            notification,
            android.os.Process.myUserHandle(),
            System.currentTimeMillis(),
        )
    }

    private fun messagingNotification(title: String, messages: List<Notification.MessagingStyle.Message>, shortcutId: String? = null): Notification {
        val style = Notification.MessagingStyle(Person.Builder().setName("Me").build())
            .setConversationTitle(title)
        messages.forEach { style.addMessage(it) }
        val builder = Notification.Builder(context, "test")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setStyle(style)
        if (shortcutId != null) builder.setShortcutId(shortcutId)
        return builder.build()
    }

    private fun incoming(from: String, text: String, ts: Long = 1000L): Notification.MessagingStyle.Message =
        Notification.MessagingStyle.Message(text, ts, Person.Builder().setName(from).build())

    private fun outgoing(text: String, ts: Long = 2000L): Notification.MessagingStyle.Message =
        Notification.MessagingStyle.Message(text, ts, Person.Builder().setName("Me").build())

    @Test
    fun ignoresOtherPackages() {
        val n = NotificationCompat.Builder(context, "test").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("x").setContentText("y").build()
        val result = WhatsAppNotificationExtractor.extract(sbn("com.example.other", n))
        assertEquals(ExtractionResult.Unsupported("unsupported_package"), result)
    }

    @Test
    fun extractsOneToOneMessagingStyle() {
        val n = messagingNotification("Alice", listOf(incoming("Alice", "hello"), outgoing("hi")), shortcutId = "chat-1")
        val result = WhatsAppNotificationExtractor.extract(sbn(notification = n))
        assertTrue(result is ExtractionResult.Extracted)
        val e = (result as ExtractionResult.Extracted).notification
        assertEquals("Alice", e.conversationTitle)
        assertEquals("chat-1", e.shortcutId)
        assertEquals("hello", e.latestMessage?.messageText)
        assertEquals("Alice", e.latestMessage?.senderName)
        assertTrue(!e.isGroupConversation)
        assertTrue(e.isMessagingStyle)
    }

    @Test
    fun groupConversationWithMultipleSendersIsFlagged() {
        val n = messagingNotification(
            "Friends",
            listOf(incoming("Alice", "yo", 1000L), incoming("Bob", "hey", 2000L)),
        )
        val result = WhatsAppNotificationExtractor.extract(sbn(notification = n))
        assertTrue(result is ExtractionResult.Extracted)
        assertTrue((result as ExtractionResult.Extracted).notification.isGroupConversation)
    }

    @Test
    fun groupSummaryIsRejected() {
        val n = messagingNotification("Friends", listOf(incoming("Alice", "yo")))
        n.flags = n.flags or Notification.FLAG_GROUP_SUMMARY
        val result = WhatsAppNotificationExtractor.extract(sbn(notification = n))
        assertEquals(ExtractionResult.Unsupported("group_summary"), result)
    }

    @Test
    fun onlyOutgoingMessagesIsNotIncoming() {
        val n = messagingNotification("Alice", listOf(outgoing("sent by me")))
        val result = WhatsAppNotificationExtractor.extract(sbn(notification = n))
        assertEquals(ExtractionResult.Unsupported("no_incoming_message"), result)
    }

    @Test
    fun latestIncomingMessageIsSelected() {
        val n = messagingNotification(
            "Alice",
            listOf(incoming("Alice", "first", 1000L), incoming("Alice", "second", 3000L)),
        )
        val e = (WhatsAppNotificationExtractor.extract(sbn(notification = n)) as ExtractionResult.Extracted).notification
        assertEquals("second", e.latestMessage?.messageText)
    }
}
