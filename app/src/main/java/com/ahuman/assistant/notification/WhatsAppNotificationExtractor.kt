package com.ahuman.assistant.notification

import android.app.Notification
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Extracts *only* the fields needed from a WhatsApp notification, handling
 * missing/redacted/group/unsupported structures without ever logging content.
 *
 * MessagingStyle is parsed with AndroidX's compatibility extractor, which
 * understands both platform and compat notification templates.
 */
object WhatsAppNotificationExtractor {

    const val WHATSAPP_PACKAGE = "com.whatsapp"

    fun extract(sbn: StatusBarNotification): ExtractionResult {
        if (sbn.packageName != WHATSAPP_PACKAGE) {
            return ExtractionResult.Unsupported("unsupported_package")
        }
        val notification = sbn.notification ?: return ExtractionResult.Unsupported("no_notification")

        // Group summaries duplicate the messages of their child notifications.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            return ExtractionResult.Unsupported("group_summary")
        }

        val extras = notification.extras
        val messagingStyle = NotificationCompat.MessagingStyle
            .extractMessagingStyleFromNotification(notification)

        if (messagingStyle != null) {
            return extractMessagingStyle(sbn, messagingStyle)
        }

        // Redaction, or a notification structure we do not understand: if
        // there is no title/text at all, treat as redacted/unreadable.
        if (extras == null ||
            (extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() &&
                extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank() &&
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT).isNullOrBlank())
        ) {
            return ExtractionResult.Redacted
        }
        return extractFallback(sbn)
    }

    private fun extractMessagingStyle(
        sbn: StatusBarNotification,
        style: NotificationCompat.MessagingStyle,
    ): ExtractionResult {
        val conversationTitle = style.conversationTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()?.takeIf { it.isNotBlank() }

        val messages = style.messages.orEmpty()
        if (messages.isEmpty()) {
            return ExtractionResult.Unsupported("no_messages")
        }

        val selfName = style.userDisplayName?.toString()?.takeIf { it.isNotBlank() }
        val incoming = messages.filter { msg ->
            val sender = msg.person?.name?.toString() ?: msg.sender?.toString()
            !sender.isNullOrBlank() && sender != selfName && msg.person?.isBot != true
        }
        if (incoming.isEmpty()) {
            return ExtractionResult.Unsupported("no_incoming_message")
        }

        val senders = incoming.mapNotNull { it.person?.name?.toString()?.takeIf { n -> n.isNotBlank() } }.distinct()
        val isGroup = senders.size > 1

        val latest = incoming.maxByOrNull { it.timestamp }
        if (latest == null) return ExtractionResult.Unsupported("no_messages")
        val senderName = latest.person?.name?.toString()?.takeIf { it.isNotBlank() }
            ?: latest.sender?.toString()?.takeIf { it.isNotBlank() }
            ?: conversationTitle
            ?: ""

        return ExtractionResult.Extracted(
            ExtractedNotification(
                notificationKey = sbn.key,
                packageName = sbn.packageName,
                postedAtMs = sbn.postTime,
                shortcutId = notificationShortcutId(sbn),
                conversationTitle = conversationTitle,
                latestMessage = IncomingMessage(
                    senderName = senderName,
                    messageText = latest.text?.toString().orEmpty(),
                    messageTimestampMs = latest.timestamp,
                ),
                matchingMessageCount = messages.size,
                isGroupConversation = isGroup,
                isMessagingStyle = true,
            )
        )
    }

    private fun notificationShortcutId(sbn: StatusBarNotification): String? =
        sbn.notification.shortcutId?.takeIf { it.isNotBlank() }

    private fun extractFallback(sbn: StatusBarNotification): ExtractionResult {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        if (text.isNullOrBlank()) return ExtractionResult.Unsupported("no_text")
        if (title.isBlank()) return ExtractionResult.Unsupported("no_title")

        return ExtractionResult.Extracted(
            ExtractedNotification(
                notificationKey = sbn.key,
                packageName = sbn.packageName,
                postedAtMs = sbn.postTime,
                shortcutId = notificationShortcutId(sbn),
                conversationTitle = title,
                latestMessage = IncomingMessage(
                    senderName = title,
                    messageText = text,
                    messageTimestampMs = sbn.postTime,
                ),
                matchingMessageCount = 1,
                isGroupConversation = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false),
                isMessagingStyle = false,
            )
        )
    }
}
