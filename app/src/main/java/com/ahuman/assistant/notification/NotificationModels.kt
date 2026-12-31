package com.ahuman.assistant.notification

data class IncomingMessage(
    /** Sender name from the notification's MessagingStyle message. */
    val senderName: String,
    val messageText: String,
    val messageTimestampMs: Long,
)

/**
 * Minimum data needed from a WhatsApp notification to build our interactive
 * notification. Never persisted.
 */
data class ExtractedNotification(
    val notificationKey: String,
    val packageName: String,
    val postedAtMs: Long,
    val shortcutId: String?,
    val conversationTitle: String?,
    /** Most recent incoming message shown by the notification (may be truncated by WhatsApp). */
    val latestMessage: IncomingMessage?,
    val matchingMessageCount: Int,
    val isGroupConversation: Boolean,
    /** True when the notification is a MessagingStyle conversation notification. */
    val isMessagingStyle: Boolean,
)

sealed interface ExtractionResult {
    data class Extracted(val notification: ExtractedNotification) : ExtractionResult
    data class Unsupported(val reason: String) : ExtractionResult
    data object Redacted : ExtractionResult
}
