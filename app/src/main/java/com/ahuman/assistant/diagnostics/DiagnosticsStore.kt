package com.ahuman.assistant.diagnostics

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Event codes shown in Diagnostics. Deliberately free of message content,
 * contact names, phone numbers and PendingIntent details.
 */
enum class DiagnosticEvent {
    /** One raw WhatsApp notification post callback (includes summaries and updates). */
    WHATSAPP_NOTIFICATION_RAW,

    /** A genuinely new incoming message (after summaries/updates/reposts are excluded). */
    UNIQUE_INCOMING_MESSAGE,

    /** A notification update/repost for a message that was already processed. */
    NOTIFICATION_UPDATE_OR_REPOST_SKIPPED,

    IGNORED_NON_WHATSAPP_PACKAGE,
    IGNORED_UNSUPPORTED_STRUCTURE,
    IGNORED_REDACTED,
    IGNORED_GENERIC_TITLE,
    IGNORED_GROUP_SUMMARY,
    IGNORED_GROUP_CONVERSATION,
    IGNORED_NO_INCOMING_MESSAGE,
    SKIPPED_AMBIGUOUS_IDENTITY,
    SKIPPED_UNAUTHORISED_CONVERSATION,
    SKIPPED_LEARNING_DISABLED,
    SKIPPED_CONTACT_PAUSED,
    SKIPPED_PAUSED,
    SKIPPED_NO_NOTIFICATION_PERMISSION,
    REPLY_ACTION_SUPPORTED,
    REPLY_ACTION_UNSUPPORTED,
    INTERACTIVE_NOTIFICATION_POSTED,
    NOTIFICATION_REMOVED_SESSION_INVALIDATED,
    NOTIFICATION_REPLACED_SESSION_INVALIDATED,
    REPLY_CAPTURED,
    DISPATCH_ACCEPTED_UNVERIFIED,
    DISPATCH_FAILED,
    DISPATCH_EMPTY,
    SESSION_EXPIRED,
    DUPLICATE_OR_STALE_REPLY_BLOCKED,
    SESSION_IGNORED_BY_USER,
    CONTACT_PAUSED_BY_USER,
    ALL_SESSIONS_INVALIDATED_ACCESS_REVOKED,
    ALL_SESSIONS_INVALIDATED_PAUSED,
    ALL_SESSIONS_INVALIDATED_RESET,

    // ---- Phase 3: privacy ----------------------------------------------------
    /** Incoming message was detected as sensitive and excluded from learning/AI. */
    SENSITIVE_MESSAGE_FILTERED,
    /** A reply containing sensitive content was forwarded manually but not learned from. */
    SENSITIVE_REPLY_NOT_LEARNED,

    // ---- Phase 4: learning ---------------------------------------------------
    LEARNING_EXAMPLE_RECORDED,
    LEARNING_PROFILE_RESET,
    LEARNING_PROFILE_DELETED,

    // ---- Phase 5: model ------------------------------------------------------
    MODEL_DOWNLOAD_STARTED,
    MODEL_DOWNLOAD_PAUSED,
    MODEL_DOWNLOAD_CANCELLED,
    MODEL_DOWNLOAD_COMPLETED,
    MODEL_DOWNLOAD_FAILED,
    MODEL_VERIFIED,
    MODEL_DELETED,
    MODEL_LOADED,
    MODEL_LOAD_FAILED,
    MODEL_UNLOADED,
    MODEL_READINESS_TEST_PASSED,
    MODEL_READINESS_TEST_FAILED,

    // ---- Phase 6/7: suggestions and shadow learning ---------------------------
    SUGGESTION_GENERATED,
    SUGGESTION_FAILED,
    SUGGESTION_ACCEPTED,
    SUGGESTION_EDITED,
    SUGGESTION_REJECTED,
    SUGGESTION_IGNORED,
    SUGGESTION_REGENERATED,
    SUGGESTION_SUPERSEDED,
    SHADOW_DRAFT_GENERATED,
    SHADOW_DRAFT_FAILED,
    SHADOW_DRAFT_EVALUATED,
    SHADOW_DRAFT_SKIPPED,
    GENERATION_CANCELLED,
    GENERATION_TIMEOUT,
    AUTOMATION_SENT,
    AUTOMATION_BLOCKED,
    AUTOMATION_DISCLOSED,

    // ---- Phase 8: personal knowledge ------------------------------------------
    PERSONAL_KNOWLEDGE_USED,
    PERSONAL_KNOWLEDGE_NEEDS_INPUT,
    PERSONAL_FACT_SAVED,
    PERSONAL_FACT_DELETED,

    // ---- Phase 9: chat import -------------------------------------------------
    CHAT_IMPORT_STARTED,
    CHAT_IMPORT_COMPLETED,
    CHAT_IMPORT_CANCELLED,
    CHAT_IMPORT_FAILED,
    CHAT_IMPORT_RESET,
}

data class DiagnosticEntry(
    val timestampMs: Long,
    val event: DiagnosticEvent,
    /** Short machine-readable reason code (never message content). */
    val detail: String? = null,
)

data class DiagnosticsSnapshot(
    val listenerConnected: Boolean = false,
    // Raw vs unique message accounting
    val rawNotificationEvents: Int = 0,
    val uniqueIncomingMessages: Int = 0,
    val updateOrRepostSkipped: Int = 0,
    // Filtered / ignored notifications
    val unsupportedNotifications: Int = 0,
    val redactedNotifications: Int = 0,
    val groupSummariesIgnored: Int = 0,
    val groupConversationsIgnored: Int = 0,
    val genericTitleSkipped: Int = 0,
    // Identity / authorisation gating
    val ambiguousIdentitySkipped: Int = 0,
    val unauthorisedConversationsSkipped: Int = 0,
    val pausedSkipped: Int = 0,
    val contactPausedSkipped: Int = 0,
    val learningDisabledSkipped: Int = 0,
    val notificationPermissionDenied: Int = 0,
    // Reply action verification
    val supportedReplyActions: Int = 0,
    val unsupportedReplyActions: Int = 0,
    val lastActionUnsupportedReason: String? = null,
    // Sessions / replies
    val interactiveNotificationsPosted: Int = 0,
    val repliesCaptured: Int = 0,
    val dispatchAcceptedUnverified: Int = 0,
    val dispatchFailed: Int = 0,
    val emptyReplies: Int = 0,
    val sessionsExpired: Int = 0,
    val duplicateOrStaleRepliesBlocked: Int = 0,
    val sessionsInvalidatedByRemoval: Int = 0,
    val sessionsInvalidatedByReplacement: Int = 0,
    val activeSessions: Int = 0,
    // Phase 3-9
    val sensitiveMessagesFiltered: Int = 0,
    val sensitiveRepliesNotLearned: Int = 0,
    val learningExamplesRecorded: Int = 0,
    val shadowDraftsGenerated: Int = 0,
    val shadowDraftsFailed: Int = 0,
    val shadowDraftsEvaluated: Int = 0,
    val shadowDraftsSkipped: Int = 0,
    val suggestionsGenerated: Int = 0,
    val suggestionsFailed: Int = 0,
    val suggestionsAccepted: Int = 0,
    val suggestionsEdited: Int = 0,
    val suggestionsRejected: Int = 0,
    val suggestionsIgnored: Int = 0,
    val suggestionsRegenerated: Int = 0,
    val suggestionsSuperseded: Int = 0,
    val generationsCancelled: Int = 0,
    val generationsTimedOut: Int = 0,
    val automationSent: Int = 0,
    val automationBlocked: Int = 0,
    val personalKnowledgeUsed: Int = 0,
    val personalKnowledgeNeedsInput: Int = 0,
    val chatImportExamples: Int = 0,
    val chatImportSensitiveSkipped: Int = 0,
    val lastGenerationErrorCode: String? = null,
    val lastAutomationBlockedCode: String? = null,
    val recentEvents: List<DiagnosticEntry> = emptyList(),
)

/**
 * In-memory aggregate diagnostics. No persistence, no message content.
 */
class DiagnosticsStore(private val clock: () -> Long = System::currentTimeMillis) {
    private val _snapshot = MutableStateFlow(DiagnosticsSnapshot())
    val snapshot: StateFlow<DiagnosticsSnapshot> = _snapshot.asStateFlow()

    private val events = ArrayDeque<DiagnosticEntry>()

    /** Records an event and applies an aggregate update atomically. */
    @Synchronized
    fun record(
        event: DiagnosticEvent,
        detail: String? = null,
        transform: (DiagnosticsSnapshot) -> DiagnosticsSnapshot = { it },
    ) {
        events.addFirst(DiagnosticEntry(clock(), event, detail))
        while (events.size > MAX_EVENTS) events.removeLast()
        _snapshot.value = transform(_snapshot.value).copy(recentEvents = events.toList())
    }

    @Synchronized
    fun update(transform: (DiagnosticsSnapshot) -> DiagnosticsSnapshot) {
        _snapshot.value = transform(_snapshot.value)
    }

    @Synchronized
    fun clearHistory() {
        events.clear()
        _snapshot.value = _snapshot.value.copy(recentEvents = emptyList())
    }

    @Synchronized
    fun resetAll() {
        events.clear()
        val connected = _snapshot.value.listenerConnected
        _snapshot.value = DiagnosticsSnapshot(listenerConnected = connected)
    }

    companion object {
        const val MAX_EVENTS = 100
    }
}
