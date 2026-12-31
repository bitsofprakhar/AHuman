package com.ahuman.assistant

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import com.ahuman.assistant.ai.AutomationAssessment
import com.ahuman.assistant.ai.AutomationDecision
import com.ahuman.assistant.ai.AutomationPolicy
import com.ahuman.assistant.ai.SensitiveCategory
import com.ahuman.assistant.ai.SensitivityAssessment
import com.ahuman.assistant.ai.SensitiveContentFilter
import com.ahuman.assistant.ai.PromptBuilderAutomation
import com.ahuman.assistant.ai.SuggestionOrchestrator
import com.ahuman.assistant.ai.SuggestionOutcome
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.SuggestionUnavailableReason
import com.ahuman.assistant.ai.model.InferenceEngine
import com.ahuman.assistant.ai.model.LlamaInferenceEngine
import com.ahuman.assistant.ai.model.ModelDownloadManager
import com.ahuman.assistant.ai.model.ModelManager
import com.ahuman.assistant.ai.model.ModelSpec
import com.ahuman.assistant.ai.model.ModelState
import com.ahuman.assistant.ai.model.ModelStore
import com.ahuman.assistant.ai.model.ReadinessTestResult
import com.ahuman.assistant.context.ConversationContextStore
import com.ahuman.assistant.context.PendingExchange
import com.ahuman.assistant.context.SuggestionState
import com.ahuman.assistant.data.contacts.AndroidKeystoreCipher
import com.ahuman.assistant.data.contacts.ContactDatabase
import com.ahuman.assistant.data.contacts.ContactRepository
import com.ahuman.assistant.data.contacts.PayloadCipher
import com.ahuman.assistant.data.contacts.RoomContactRepository
import com.ahuman.assistant.data.learning.LearningStore
import com.ahuman.assistant.diagnostics.ActiveConversationHints
import com.ahuman.assistant.diagnostics.DiagnosticEvent
import com.ahuman.assistant.diagnostics.DiagnosticsStore
import com.ahuman.assistant.diagnostics.ListenerStatusStore
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.learning.ConfidenceEngine
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConversationIntent
import com.ahuman.assistant.learning.IntentClassifier
import com.ahuman.assistant.learning.LanguageDetector
import com.ahuman.assistant.learning.LearningEngine
import com.ahuman.assistant.learning.LearningProfile
import com.ahuman.assistant.learning.LearningRepository
import com.ahuman.assistant.learning.ReplySource
import com.ahuman.assistant.learning.ShadowEvaluator
import com.ahuman.assistant.learning.SuggestionOutcome as LearningSuggestionOutcome
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.model.IdentityConfidence
import com.ahuman.assistant.model.IdentitySource
import com.ahuman.assistant.model.normalizeConversationTitle
import com.ahuman.assistant.notification.ActionVerification
import com.ahuman.assistant.notification.ConversationIdentityResolver
import com.ahuman.assistant.notification.DispatchOutcome
import com.ahuman.assistant.notification.ExtractionResult
import com.ahuman.assistant.notification.MessageDeduper
import com.ahuman.assistant.notification.NotificationReplyBuilder
import com.ahuman.assistant.notification.RecentReplyTargets
import com.ahuman.assistant.notification.ReplyActionVerifier
import com.ahuman.assistant.notification.ReplyDispatcher
import com.ahuman.assistant.notification.ReplyTarget
import com.ahuman.assistant.notification.ReplyUndoStore
import com.ahuman.assistant.notification.UndoActionVerifier
import com.ahuman.assistant.notification.WhatsAppNotificationExtractor
import com.ahuman.assistant.notification.WhatsAppNotificationListenerService
import com.ahuman.assistant.session.ConsumeResult
import com.ahuman.assistant.session.ReplySession
import com.ahuman.assistant.session.ReplySessionStore
import com.ahuman.assistant.session.SessionTermination
import com.ahuman.assistant.session.ourNotificationIdFor
import com.ahuman.assistant.storage.AppSettingsStore
import com.ahuman.assistant.storage.SeenConversationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.UUID

/**
 * Manual dependency container.
 *
 * Persistent state: encrypted contact profiles, encrypted learned preferences
 * and encrypted personal facts (Room), non-sensitive settings, downloaded
 * model files. Everything else (sessions, temporary conversation context,
 * message dedupe fingerprints, diagnostics, undo targets) is in memory only.
 *
 * [cipher], [database], [inferenceEngine] and the permission/action seams are
 * injectable so tests can run the whole pipeline without a real device.
 */
class AppContainer(
    private val app: Application,
    val cipher: PayloadCipher = AndroidKeystoreCipher(),
    database: ContactDatabase = ContactDatabase.getInstance(app),
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Reply-action verification. Injectable so JVM tests can exercise the full
     * pipeline (Robolectric cannot fabricate a PendingIntent owned by WhatsApp).
     */
    val verifyReplyAction: (Notification, String) -> ActionVerification = { notification, pkg ->
        ReplyActionVerifier.verify(notification, pkg)
    },
    /** PendingIntent creator-package lookup; injectable for the same reason. */
    creatorPackageOf: (PendingIntent) -> String? = { it.creatorPackage },
    /** Whether notification access is currently granted; injectable for tests. */
    val notificationAccessGranted: () -> Boolean = {
        WhatsAppNotificationListenerService.isNotificationAccessGranted(app)
    },
    /** Inference backend; production is llama.cpp via JNI. */
    private val inferenceEngine: InferenceEngine = LlamaInferenceEngine(),
    /** Lambda for the built-in "Delete message" undo; overridden in tests. */
    val findDeleteAction: (Notification) -> PendingIntent? = { UndoActionVerifier.findDeleteAction(it) },
    /** Dispatcher for background AI work (suggestion generation, shadow learning). Injectable for tests. */
    aiDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    /** Overrides the active model path lookup in tests. */
    private val modelPathOverride: (() -> String?)? = null,
) {
    val contactRepository: ContactRepository = RoomContactRepository(database.contactDao(), cipher)
    val learningDao = database.learningDao()
    val learningStore = LearningStore(learningDao, cipher, clock)
    val learningEngine = LearningEngine()
    val settingsStore = AppSettingsStore(app)
    val seenRegistry = SeenConversationRegistry()
    val sessionStore = ReplySessionStore(clock = clock)
    val diagnostics = DiagnosticsStore(clock = clock)
    val listenerStatus = ListenerStatusStore(clock = clock)
    val activeHints = ActiveConversationHints()
    val messageDeduper = MessageDeduper(clock = clock)
    val contextStore = ConversationContextStore(clock = clock)
    val reactionTargets = RecentReplyTargets(clock = clock)
    val undoStore = ReplyUndoStore(clock = clock)
    val modelStore = ModelStore(app, clock)
    private val aiCoroutineScope = CoroutineScope(SupervisorJob() + aiDispatcher)
    val modelManager = ModelManager(
        engine = inferenceEngine,
        clock = clock,
        scope = aiCoroutineScope,
        onEvent = { event, detail -> recordModelEvent(event, detail) },
    )
    val downloadManager = ModelDownloadManager(
        store = modelStore,
        clock = clock,
        scope = aiCoroutineScope,
        onEvent = { event, detail -> recordModelEvent(event, detail) },
    )
    val learningRepository = LearningRepository(
        store = learningStore,
        cipher = cipher,
        contactRepository = contactRepository,
        engine = learningEngine,
        clock = clock,
    )
    val orchestrator = SuggestionOrchestrator(
        modelManager = modelManager,
        modelPathProvider = { activeModelPath() },
        factsProvider = { learningRepository.activeFacts(clock()) },
        clock = clock,
    )
    val dispatcher = ReplyDispatcher(app, clock = clock, creatorPackageOf = creatorPackageOf)
    val chatImportProcessor = com.ahuman.assistant.importer.ChatImportProcessor(learningRepository, learningEngine, clock)
    val coordinator = NotificationCoordinator(app, this, clock)

    /** Alias used by receivers/services. */
    val notificationCoordinator: NotificationCoordinator get() = coordinator

    /** Background scope for suggestion generation and shadow learning. */
    val aiScope = aiCoroutineScope

    /** Whether the AI runtime library could be loaded on this device. */
    val aiRuntimeAvailable: Boolean get() = inferenceEngine.isRuntimeAvailable()

    init {
        // Load persisted profiles, learned preferences and personal facts before the
        // first notification or UI access.
        runBlocking(Dispatchers.IO) {
            contactRepository.load()
            learningStore.load()
            learningRepository.load()
        }
        modelManager.setIdleUnloadPolicy(settingsStore.modelIdleUnloadMinutes.value * 60_000L)
        downloadManager.refreshInstalledStates()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun recordModelEvent(event: String, detail: String?) {
        val diagEvent = runCatching { DiagnosticEvent.valueOf(event) }.getOrNull() ?: return
        diagnostics.record(diagEvent, detail)
    }

    /** Resolves the model file path to use: chosen model, or the recommended installed one. */
    fun activeModelPath(): String? {
        modelPathOverride?.let { return it() }
        val chosenId = settingsStore.activeModelId.value
        if (chosenId != null) {
            ModelCatalogLookup.pathFor(chosenId, modelStore)?.let { return it }
        }
        // Fall back to any installed catalogue model (recommended first), then an imported one.
        val spec = com.ahuman.assistant.ai.model.ModelCatalog.models
            .sortedByDescending { it.recommended }
            .firstOrNull { modelStore.isCatalogModelInstalled(it) }
        if (spec != null) return modelStore.fileFor(spec.fileName).absolutePath
        return modelStore.importedModels.value.firstOrNull()?.let { modelStore.fileFor(it.fileName).absolutePath }
    }

    /** Full label for the active model, or null when no model is installed. */
    fun activeModelLabel(): String? {
        if (modelPathOverride != null) return if (modelPathOverride.invoke() != null) "Test model" else null
        val chosenId = settingsStore.activeModelId.value
        val catalog = com.ahuman.assistant.ai.model.ModelCatalog.byId(chosenId)
        if (catalog != null && modelStore.isCatalogModelInstalled(catalog)) {
            return catalog.displayName
        }
        val installed = com.ahuman.assistant.ai.model.ModelCatalog.models.firstOrNull { modelStore.isCatalogModelInstalled(it) }
        if (installed != null) return installed.displayName
        return modelStore.importedModels.value.firstOrNull()?.displayName
    }

    fun hasInstalledModel(): Boolean = activeModelPath() != null

    fun shutdown() {
        modelManager.shutdown()
    }
}

/** Small lookup helper kept outside the container for readability. */
object ModelCatalogLookup {
    fun pathFor(modelId: String, store: ModelStore): String? {
        val spec = com.ahuman.assistant.ai.model.ModelCatalog.byId(modelId)
        if (spec != null) {
            return if (store.isCatalogModelInstalled(spec)) store.fileFor(spec.fileName).absolutePath else null
        }
        val imported = store.importedModels.value.firstOrNull { it.id == modelId } ?: return null
        val f = store.fileFor(imported.fileName)
        return if (f.isFile) f.absolutePath else null
    }
}

class AHumanApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NotificationReplyBuilder.ensureChannel(this)
        // Reply sessions and temporary conversation context live only in memory.
        // Any AHuman notification left over from a previous process can no longer
        // be dispatched, so retire it.
        runCatching { NotificationManagerCompat.from(this).cancelAll() }
    }

    override fun onTerminate() {
        runCatching { container.shutdown() }
        super.onTerminate()
    }
}

/**
 * Orchestrates the notification pipeline, learning, suggestions and contact
 * permission changes. Safe to call from background threads. Never logs or
 * persists message content.
 */
class NotificationCoordinator(
    private val app: Application,
    private val deps: AppContainer,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _lastDispatchOutcome = MutableStateFlow<DispatchOutcome?>(null)
    /** Last dispatch outcome for UI feedback (contains no message content). */
    val lastDispatchOutcome: StateFlow<DispatchOutcome?> = _lastDispatchOutcome.asStateFlow()

    private val _lastAutomationNotice = MutableStateFlow<String?>(null)
    /** Last automation gate result code/detail for the contact screen and diagnostics. */
    val lastAutomationNotice: StateFlow<String?> = _lastAutomationNotice.asStateFlow()

    fun clearAutomationNotice() {
        _lastAutomationNotice.value = null
    }

    /** Low-memory callback registered by the app so the model can be released on trim. */
    fun onLowMemory() {
        deps.modelManager.requestUnload()
    }

    private fun notificationsAllowed(): Boolean =
        NotificationManagerCompat.from(app).areNotificationsEnabled()

    // =========================================================================
    // Incoming notification pipeline
    // =========================================================================

    suspend fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification) {
        val now = clock()
        if (sbn.packageName != WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) {
            deps.diagnostics.record(DiagnosticEvent.IGNORED_NON_WHATSAPP_PACKAGE)
            return
        }
        // Receiving a posted callback proves the listener service is bound.
        deps.listenerStatus.onCallback()
        // Drop any expired sessions/exchanges so active counts stay truthful.
        deps.sessionStore.pruneExpired()
        deps.contextStore.pruneExpired()
        // RAW notification event (includes group summaries and updates).
        deps.diagnostics.record(DiagnosticEvent.WHATSAPP_NOTIFICATION_RAW) {
            it.copy(rawNotificationEvents = it.rawNotificationEvents + 1)
        }

        if (deps.settingsStore.globalPaused.value) {
            deps.diagnostics.record(DiagnosticEvent.SKIPPED_PAUSED) {
                it.copy(pausedSkipped = it.pausedSkipped + 1)
            }
            return
        }
        // Access can be revoked while our listener is still bound.
        if (!deps.notificationAccessGranted()) {
            invalidateAllForAccessRevoked()
            return
        }
        if (!notificationsAllowed()) {
            deps.diagnostics.record(DiagnosticEvent.SKIPPED_NO_NOTIFICATION_PERMISSION) {
                it.copy(notificationPermissionDenied = it.notificationPermissionDenied + 1)
            }
            return
        }

        val extraction = WhatsAppNotificationExtractor.extract(sbn)
        val extracted = when (extraction) {
            is ExtractionResult.Redacted -> {
                deps.diagnostics.record(DiagnosticEvent.IGNORED_REDACTED) {
                    it.copy(
                        redactedNotifications = it.redactedNotifications + 1,
                        unsupportedNotifications = it.unsupportedNotifications + 1,
                    )
                }
                return
            }
            is ExtractionResult.Unsupported -> {
                val isSummary = extraction.reason == "group_summary"
                deps.diagnostics.record(
                    if (isSummary) DiagnosticEvent.IGNORED_GROUP_SUMMARY else DiagnosticEvent.IGNORED_UNSUPPORTED_STRUCTURE,
                    extraction.reason,
                ) {
                    it.copy(
                        unsupportedNotifications = it.unsupportedNotifications + 1,
                        groupSummariesIgnored = it.groupSummariesIgnored + if (isSummary) 1 else 0,
                    )
                }
                return
            }
            is ExtractionResult.Extracted -> extraction.notification
        }

        if (extracted.isGroupConversation) {
            deps.diagnostics.record(DiagnosticEvent.IGNORED_GROUP_CONVERSATION) {
                it.copy(
                    groupConversationsIgnored = it.groupConversationsIgnored + 1,
                    unsupportedNotifications = it.unsupportedNotifications + 1,
                )
            }
            return
        }
        val message = extracted.latestMessage
        if (message == null || message.messageText.isBlank()) {
            deps.diagnostics.record(DiagnosticEvent.IGNORED_NO_INCOMING_MESSAGE) {
                it.copy(unsupportedNotifications = it.unsupportedNotifications + 1)
            }
            return
        }

        // Resolve conversation identity: shortcut id preferred; conservative title fallback.
        val normalizedTitle = extracted.conversationTitle?.let(::normalizeConversationTitle)
        val resolution = ConversationIdentityResolver.resolve(
            notificationKey = extracted.notificationKey,
            shortcutId = extracted.shortcutId,
            normalizedTitle = normalizedTitle,
            activeConversations = deps.activeHints.snapshot(),
        )
        if (resolution.genericTitle) {
            deps.diagnostics.record(DiagnosticEvent.IGNORED_GENERIC_TITLE, "generic_title_without_stable_id") {
                it.copy(
                    genericTitleSkipped = it.genericTitleSkipped + 1,
                    unsupportedNotifications = it.unsupportedNotifications + 1,
                )
            }
            return
        }
        val identity: ConversationIdentity = when {
            resolution.identity != null -> resolution.identity
            resolution.ambiguous -> {
                deps.diagnostics.record(DiagnosticEvent.SKIPPED_AMBIGUOUS_IDENTITY) {
                    it.copy(ambiguousIdentitySkipped = it.ambiguousIdentitySkipped + 1)
                }
                return
            }
            else -> {
                deps.diagnostics.record(DiagnosticEvent.IGNORED_UNSUPPORTED_STRUCTURE, "no_conversation_identity") {
                    it.copy(unsupportedNotifications = it.unsupportedNotifications + 1)
                }
                return
            }
        }

        val displayLabel = extracted.conversationTitle?.trim().orEmpty().ifEmpty { message.senderName }

        // A title-only identity must never merge with a stored profile that has
        // a stable shortcut identity under the same name.
        if (identity.source == IdentitySource.CONVERSATION_TITLE && displayLabel.isNotEmpty()) {
            val conflictsWithStableProfile = deps.contactRepository.contacts.value.any { profile ->
                profile.identitySource == IdentitySource.SHORTCUT_ID && (
                    profile.displayLabel.equals(displayLabel, ignoreCase = true) ||
                        profile.lastObservedLabel?.equals(displayLabel, ignoreCase = true) == true
                    )
            }
            if (conflictsWithStableProfile) {
                deps.diagnostics.record(DiagnosticEvent.SKIPPED_AMBIGUOUS_IDENTITY, "title_conflicts_with_stable_profile") {
                    it.copy(ambiguousIdentitySkipped = it.ambiguousIdentitySkipped + 1)
                }
                return
            }
        }

        // Deduplicate updates / reposts of the same message BEFORE counting it
        // as a unique message or touching reply sessions / notifications.
        if (!deps.messageDeduper.markIfNew(identity.key, message)) {
            deps.diagnostics.record(DiagnosticEvent.NOTIFICATION_UPDATE_OR_REPOST_SKIPPED) {
                it.copy(updateOrRepostSkipped = it.updateOrRepostSkipped + 1)
            }
            return
        }

        // Genuinely new incoming message (summaries, updates and reposts excluded).
        deps.diagnostics.record(DiagnosticEvent.UNIQUE_INCOMING_MESSAGE) {
            it.copy(uniqueIncomingMessages = it.uniqueIncomingMessages + 1)
        }
        deps.seenRegistry.record(identity, displayLabel, message.messageTimestampMs)

        val profile = deps.contactRepository.findById(identity.contactId)
        if (profile == null || !profile.authorised) {
            deps.diagnostics.record(DiagnosticEvent.SKIPPED_UNAUTHORISED_CONVERSATION) {
                it.copy(unauthorisedConversationsSkipped = it.unauthorisedConversationsSkipped + 1)
            }
            return
        }

        // Update last-seen and detect (never auto-apply) WhatsApp name changes.
        val updatedProfile = runCatching {
            deps.contactRepository.recordSeen(profile.id, displayLabel, now)
        }.getOrNull() ?: profile

        if (updatedProfile.paused) {
            deps.diagnostics.record(DiagnosticEvent.SKIPPED_CONTACT_PAUSED) {
                it.copy(contactPausedSkipped = it.contactPausedSkipped + 1)
            }
            return
        }
        if (!updatedProfile.learningEnabled) {
            deps.diagnostics.record(DiagnosticEvent.SKIPPED_LEARNING_DISABLED) {
                it.copy(learningDisabledSkipped = it.learningDisabledSkipped + 1)
            }
            return
        }

        val verification = deps.verifyReplyAction(sbn.notification, WhatsAppNotificationExtractor.WHATSAPP_PACKAGE)
        val action = when (verification) {
            is ActionVerification.Unsupported -> {
                deps.diagnostics.record(DiagnosticEvent.REPLY_ACTION_UNSUPPORTED, verification.reason) {
                    it.copy(
                        unsupportedReplyActions = it.unsupportedReplyActions + 1,
                        lastActionUnsupportedReason = verification.reason,
                    )
                }
                return
            }
            is ActionVerification.Supported -> verification.action
        }
        deps.diagnostics.record(DiagnosticEvent.REPLY_ACTION_SUPPORTED) {
            it.copy(supportedReplyActions = it.supportedReplyActions + 1)
        }

        // Keep WhatsApp's latest verified reply target IN MEMORY so a suggestion
        // can still be forwarded if WhatsApp removes its notification from the
        // shade before the user taps "Send suggestion".
        val deletePendingIntent = runCatching { deps.findDeleteAction(sbn.notification) }.getOrNull()
        val fingerprint = MessageDeduper.fingerprint(identity.key, message)
        deps.reactionTargets.remember(
            identityKey = identity.key,
            fingerprint = fingerprint,
            target = ReplyTarget(
                notificationKey = extracted.notificationKey,
                replyPendingIntent = action.replyPendingIntent,
                remoteInputs = action.remoteInputs,
                textResultKeys = action.textResultKeys,
                deletePendingIntent = deletePendingIntent,
                capturedAtMs = now,
                messageFingerprint = fingerprint,
            ),
        )

        // A new message replaces any earlier session for this notification key
        // or contact, so an old reply action can never be reused. Superseded
        // generation requests are cancelled so stale suggestions can never arrive.
        val replacedByKey = deps.sessionStore.invalidateByNotificationKey(
            extracted.notificationKey,
            SessionTermination.INVALIDATED_REPLACED,
        )
        val replacedByContact = deps.sessionStore.invalidateByContact(
            profile.id,
            SessionTermination.INVALIDATED_REPLACED,
        )
        val replaced = (replacedByKey + replacedByContact).distinctBy { it.sessionId }
        for (old in replaced) {
            cancelOurNotification(old.ourNotificationId)
            deps.contextStore.remove(old.sessionId)
            deps.undoStore.remove(old.sessionId)
        }
        if (replaced.isNotEmpty()) {
            deps.diagnostics.record(DiagnosticEvent.NOTIFICATION_REPLACED_SESSION_INVALIDATED) {
                it.copy(
                    sessionsInvalidatedByReplacement = it.sessionsInvalidatedByReplacement + replaced.size,
                    activeSessions = deps.sessionStore.activeCount(),
                )
            }
        }

        // ===== Phase 3: sensitive-content gate ==============================
        val assessment = SensitiveContentFilter.assess(message.messageText)

        // ===== Learning profile & mode =====================================
        val learningProfile = deps.learningRepository.profileOrNew(profile.id)
        val mode = learningProfile.mode
        val language = preferredLanguage(learningProfile)
        val intent = IntentClassifier.classifyIncoming(message.messageText)
        val myId = deps.orchestrator.nextGenerationId()

        val ourId = ourNotificationIdFor(profile.id)
        val session = deps.sessionStore.create(
            notificationKey = extracted.notificationKey,
            ourNotificationId = ourId,
            contactId = profile.id,
            identityKey = identity.key,
            replyPendingIntent = action.replyPendingIntent,
            remoteInputs = action.remoteInputs,
            textResultKeys = action.textResultKeys,
            deletePendingIntent = deletePendingIntent,
        )

        // In Limited Automation mode a blocked message falls back to a normal
        // assisted prompt, so a suggestion is generated for it like in Assisted mode.
        val initialSuggestionState: SuggestionState = when {
            assessment.sensitive -> SuggestionState.Unavailable(SuggestionUnavailableReason.SENSITIVE_MESSAGE)
            mode == ContactMode.MANUAL_LEARNING -> SuggestionState.None
            else -> SuggestionState.Generating
        }
        val exchange = deps.contextStore.put(
            PendingExchange(
                sessionId = session.sessionId,
                contactId = profile.id,
                identityKey = identity.key,
                messageFingerprint = fingerprint,
                incomingText = message.messageText,
                incomingTimestampMs = message.messageTimestampMs,
                receivedAtMs = now,
                expiresAtMs = session.expiresAtMs,
                assessment = assessment,
                intent = intent,
                language = language,
                learningExcluded = assessment.sensitive,
                mode = mode,
                generationId = myId,
                suggestion = initialSuggestionState,
            ),
        )

        if (assessment.sensitive) {
            deps.diagnostics.record(DiagnosticEvent.SENSITIVE_MESSAGE_FILTERED, assessment.primary?.name?.lowercase()) {
                it.copy(sensitiveMessagesFiltered = it.sensitiveMessagesFiltered + 1)
            }
            deps.aiScope.launch {
                runCatching { deps.learningRepository.update(profile.id) { deps.learningEngine.recordSensitiveSkip(it, clock()) } }
            }
        }

        // ===== Limited automation gate (Phase 7) =============================
        if (mode == ContactMode.LIMITED_AUTOMATION) {
            val evalNow = clock()
            val summary = ConfidenceEngine.summarize(learningProfile, evalNow, deps.settingsStore.readinessTargetPercent.value)
            val automation = if (assessment.sensitive) {
                AutomationAssessment(
                    decision = AutomationDecision.BLOCK,
                    reasonCode = "sensitive_content",
                    userExplanation = "Message contains sensitive content (${assessment.label}).",
                )
            } else AutomationPolicy.assess(
                incomingText = message.messageText,
                intent = intent,
                profile = learningProfile,
                confidencePercent = summary.confidencePercent,
                readyForAssisted = summary.readyForAssisted,
                automationMasterEnabled = deps.settingsStore.automationMasterEnabled.value,
                globalPaused = deps.settingsStore.globalPaused.value,
                mode = mode,
                identityHighConfidence = updatedProfile.identityConfidence == IdentityConfidence.HIGH,
                nowMs = evalNow,
            )
            if (automation.decision == AutomationDecision.ALLOW) {
                val sent = runCatching {
                    attemptAutomation(session, exchange, updatedProfile, learningProfile, language, intent, target = ReplyTarget(
                        notificationKey = extracted.notificationKey,
                        replyPendingIntent = action.replyPendingIntent,
                        remoteInputs = action.remoteInputs,
                        textResultKeys = action.textResultKeys,
                        deletePendingIntent = deletePendingIntent,
                        capturedAtMs = now,
                        messageFingerprint = fingerprint,
                    ), fingerprint = fingerprint)
                }.getOrDefault(false)
                if (sent) return
                // If automation could not run (model unavailable etc.), fall through to a normal prompt.
            } else {
                deps.diagnostics.record(DiagnosticEvent.AUTOMATION_BLOCKED, automation.reasonCode) {
                    it.copy(automationBlocked = it.automationBlocked + 1, lastAutomationBlockedCode = automation.reasonCode)
                }
                _lastAutomationNotice.value = "${automation.userExplanation} (${automation.reasonCode})"
                deps.aiScope.launch {
                    runCatching {
                        deps.learningRepository.update(profile.id) {
                            deps.learningEngine.recordAutomation(it, sent = false, blockReason = automation.reasonCode, nowMs = clock())
                        }
                    }
                }
            }
        }

        // ===== Post the interactive prompt (immediately in manual mode; updated later) ==
        val initialSuggestion: SuggestionState = initialSuggestionState
        postPrompt(
            session = session,
            contactProfile = updatedProfile,
            currency = deps.contextStore.get(session.sessionId) ?: exchange,
            suggestion = initialSuggestion,
            assisted = mode != ContactMode.MANUAL_LEARNING,
        )
        deps.diagnostics.record(DiagnosticEvent.INTERACTIVE_NOTIFICATION_POSTED) {
            it.copy(
                interactiveNotificationsPosted = it.interactiveNotificationsPosted + 1,
                activeSessions = deps.sessionStore.activeCount(),
            )
        }

        // ===== Phase 5/6/7: generate suggestion or private shadow draft =======
        if (!assessment.sensitive) {
            val sessionId = session.sessionId
            deps.aiScope.launch {
                runCatching {
                    generateForExchange(sessionId, myId, variant = 0)
                }
            }
        }
    }

    /**
     * Generates a suggestion (Assisted) or a private shadow draft (Manual
     * learning) for [sessionId]. Guarded by generation id so a superseded
     * request can never overwrite a newer state.
     */
    private suspend fun generateForExchange(sessionId: String, generationId: Long, variant: Int) {
        val exchange = deps.contextStore.get(sessionId) ?: return
        if (exchange.generationId != generationId) return
        val contactProfile = deps.contactRepository.findById(exchange.contactId) ?: return
        if (!contactProfile.allowsProcessing || deps.settingsStore.globalPaused.value) return
        val lp = deps.learningRepository.profileOrNew(exchange.contactId)
        val mode = exchange.mode

        if (exchange.learningExcluded) return

        val outcome = deps.orchestrator.suggest(
            incomingText = exchange.incomingText,
            contactId = exchange.contactId,
            profile = lp,
            language = exchange.language,
            intent = exchange.intent,
            mode = mode,
            generationId = generationId,
            maxTokens = deps.settingsStore.generationMaxTokens.value,
            temperature = deps.settingsStore.generationTemperature.value,
            timeoutMs = deps.settingsStore.generationTimeoutSeconds.value * 1000L,
            variant = variant,
            recentHistory = deps.contextStore.historyFor(exchange.contactId).dropLast(1).takeIf { it.isNotEmpty() },
        )

        // Stale guard: the exchange may have been replaced, removed, or a newer
        // generation may have started while we were waiting for the model.
        val current = deps.contextStore.get(sessionId) ?: return
        if (current.generationId != generationId || current.sessionId != exchange.sessionId) {
            deps.diagnostics.record(DiagnosticEvent.SUGGESTION_SUPERSEDED)
            return
        }
        if (!deps.sessionStore.hasActive(sessionId) && mode != ContactMode.MANUAL_LEARNING) {
            // Session already replied/ignored/expired: discard silently.
            return
        }

        when (outcome) {
            is SuggestionOutcome.Ready -> {
                val now = clock()
                if (mode == ContactMode.MANUAL_LEARNING) {
                    // Private shadow draft: never shown to the user.
                    deps.contextStore.update(sessionId) { it.copy(privateDraft = outcome.text, suggestion = SuggestionState.None) }
                    deps.diagnostics.record(
                        DiagnosticEvent.SHADOW_DRAFT_GENERATED,
                        if (outcome.source == SuggestionSource.MODEL) "model" else "personal_knowledge",
                    ) { it.copy(shadowDraftsGenerated = it.shadowDraftsGenerated + 1) }
                    deps.learningRepository.update(exchange.contactId) {
                        deps.learningEngine.recordDraftGenerated(it, success = true, nowMs = now)
                    }
                } else {
                    val offered = outcome.source == SuggestionSource.MODEL
                    val suggestionState = SuggestionState.Ready(
                        text = outcome.text,
                        source = outcome.source,
                        generationId = generationId,
                        latencyMs = outcome.latencyMs,
                    )
                    val updated = deps.contextStore.update(sessionId) {
                        it.copy(
                            suggestion = suggestionState,
                            needsUserInputReason = outcome.needsUserInputReason,
                            groundedFactIds = outcome.factIds,
                            suggestionCountedAsShown = it.suggestionCountedAsShown || offered,
                        )
                    } ?: return
                    deps.diagnostics.record(
                        DiagnosticEvent.SUGGESTION_GENERATED,
                        if (offered) "model" else "personal_knowledge",
                    ) { it.copy(suggestionsGenerated = it.suggestionsGenerated + 1) }
                    if (outcome.source == SuggestionSource.PERSONAL_KNOWLEDGE) {
                        deps.diagnostics.record(DiagnosticEvent.PERSONAL_KNOWLEDGE_USED, "fact_match") {
                            it.copy(personalKnowledgeUsed = it.personalKnowledgeUsed + 1)
                        }
                    }
                    if (outcome.source == SuggestionSource.MODEL && !current.suggestionCountedAsShown) {
                        deps.settingsStore.incrementSuggestionsGenerated()
                        deps.learningRepository.update(exchange.contactId) {
                            deps.learningEngine.recordSuggestionShown(it, now)
                        }
                    } else if (outcome.source == SuggestionSource.PERSONAL_KNOWLEDGE && !current.suggestionCountedAsShown) {
                        deps.learningRepository.update(exchange.contactId) {
                            deps.learningEngine.recordSuggestionShown(it, now)
                        }
                    }
                    // Update the visible prompt with the suggestion.
                    val session = deps.sessionStore.findActive(sessionId)
                    if (session != null) {
                        postPrompt(
                            session = session,
                            contactProfile = contactProfile,
                            currency = updated,
                            suggestion = suggestionState,
                            assisted = true,
                        )
                    }
                }
            }
            is SuggestionOutcome.Unavailable -> {
                val now = clock()
                if (mode == ContactMode.MANUAL_LEARNING) {
                    deps.diagnostics.record(DiagnosticEvent.SHADOW_DRAFT_SKIPPED, outcome.reason.code) {
                        it.copy(shadowDraftsSkipped = it.shadowDraftsSkipped + 1)
                    }
                    if (outcome.reason == SuggestionUnavailableReason.GENERATION_FAILED ||
                        outcome.reason == SuggestionUnavailableReason.TIMEOUT ||
                        outcome.reason == SuggestionUnavailableReason.MODEL_UNAVAILABLE ||
                        outcome.reason == SuggestionUnavailableReason.PROMPT_TOO_LONG
                    ) {
                        deps.learningRepository.update(exchange.contactId) {
                            deps.learningEngine.recordDraftGenerated(it, success = false, nowMs = now)
                        }
                    }
                } else {
                    val state = SuggestionState.Unavailable(outcome.reason)
                    val updated = deps.contextStore.update(sessionId) {
                        it.copy(suggestion = state, needsUserInputReason = outcome.needsUserInputReason)
                    } ?: return
                    when (outcome.reason) {
                        SuggestionUnavailableReason.NEEDS_USER_INPUT -> deps.diagnostics.record(
                            DiagnosticEvent.PERSONAL_KNOWLEDGE_NEEDS_INPUT,
                            outcome.needsUserInputReason?.take(0)?.ifEmpty { "needs_user_input" } ?: "needs_user_input",
                        ) { it.copy(personalKnowledgeNeedsInput = it.personalKnowledgeNeedsInput + 1) }
                        SuggestionUnavailableReason.CANCELLED -> deps.diagnostics.record(DiagnosticEvent.GENERATION_CANCELLED) {
                            it.copy(generationsCancelled = it.generationsCancelled + 1)
                        }
                        SuggestionUnavailableReason.TIMEOUT -> deps.diagnostics.record(DiagnosticEvent.GENERATION_TIMEOUT) {
                            it.copy(generationsTimedOut = it.generationsTimedOut + 1, lastGenerationErrorCode = "timeout")
                        }
                        else -> deps.diagnostics.record(DiagnosticEvent.SUGGESTION_FAILED, outcome.reason.code) {
                            it.copy(suggestionsFailed = it.suggestionsFailed + 1, lastGenerationErrorCode = outcome.reason.code)
                        }
                    }
                    val session = deps.sessionStore.findActive(sessionId)
                    if (session != null) {
                        postPrompt(
                            session = session,
                            contactProfile = contactProfile,
                            currency = updated,
                            suggestion = state,
                            assisted = true,
                        )
                    }
                }
            }
            SuggestionOutcome.Skipped -> Unit
        }
    }

    /** Runs the full limited-automation path. Returns true only when the reply was sent. */
    private suspend fun attemptAutomation(
        session: ReplySession,
        exchange: PendingExchange,
        contactProfile: ContactProfile,
        learningProfile: LearningProfile,
        language: String,
        intent: ConversationIntent,
        target: ReplyTarget,
        fingerprint: String,
    ): Boolean {
        val now = clock()
        val path = deps.activeModelPath()
        if (path.isNullOrBlank() || !deps.modelManager.isRuntimeAvailable()) {
            // Cannot produce a personalised routine reply without the model: fall back to manual prompt.
            deps.diagnostics.record(DiagnosticEvent.AUTOMATION_BLOCKED, "model_unavailable") {
                it.copy(automationBlocked = it.automationBlocked + 1, lastAutomationBlockedCode = "model_unavailable")
            }
            return false
        }
        if (!deps.modelManager.ensureLoaded(path)) {
            deps.diagnostics.record(DiagnosticEvent.AUTOMATION_BLOCKED, "model_load_failed") {
                it.copy(automationBlocked = it.automationBlocked + 1, lastAutomationBlockedCode = "model_load_failed")
            }
            return false
        }
        val prompt = PromptBuilderAutomation.build(exchange.incomingText, language, learningProfile)
        val outcome = deps.modelManager.generate(
            com.ahuman.assistant.ai.model.GenerationRequest(
                requestId = exchange.generationId,
                modelPath = path,
                systemPrompt = prompt.systemPrompt,
                userPrompt = prompt.userPrompt,
                maxTokens = 24,
                temperature = 0.4f,
                topP = 0.9f,
                seed = (now and 0x7FFFFFFF).toInt(),
                timeoutMs = deps.settingsStore.generationTimeoutSeconds.value * 1000L,
            ),
        )
        if (outcome !is com.ahuman.assistant.ai.model.GenerationOutcome.Success) return false
        val cleaned = com.ahuman.assistant.ai.PromptBuilder.cleanOutput(outcome.text) ?: return false
        // Re-run the safety classifier on the generated text itself.
        if (SensitiveContentFilter.isSensitive(cleaned)) {
            deps.diagnostics.record(DiagnosticEvent.AUTOMATION_BLOCKED, "generated_text_sensitive") {
                it.copy(automationBlocked = it.automationBlocked + 1, lastAutomationBlockedCode = "generated_text_sensitive")
            }
            return false
        }
        if (cleaned.length > 80 || cleaned.contains('\n')) return false
        if (AutomationPolicy.isDuplicate(contactProfile.id, cleaned, now)) {
            deps.diagnostics.record(DiagnosticEvent.AUTOMATION_BLOCKED, "duplicate") {
                it.copy(automationBlocked = it.automationBlocked + 1, lastAutomationBlockedCode = "duplicate")
            }
            return false
        }
        // Only use a target captured for THIS exact message.
        if (target.messageFingerprint != fingerprint) return false
        val liveTarget = deps.reactionTargets.forFingerprint(fingerprint) ?: target

        val firstAutomation = learningProfile.automation.totalSent == 0
        val repliedText = AutomationPolicy.discloseIfFirst(cleaned, disclosureAlreadySent = !firstAutomation, language)

        deps.sessionStore.invalidate(session.sessionId, SessionTermination.CONSUMED)
        if (liveTarget.deletePendingIntent != null) deps.undoStore.put(session, liveTarget.deletePendingIntent)
        val dispatchOutcome = deps.dispatcher.dispatchUsingTarget(
            replyPendingIntent = liveTarget.replyPendingIntent,
            remoteInputs = liveTarget.remoteInputs,
            textResultKeys = liveTarget.textResultKeys,
            replyText = repliedText,
        )
        if (dispatchOutcome != DispatchOutcome.ACCEPTED_UNVERIFIED) {
            deps.undoStore.remove(session.sessionId)
            deps.diagnostics.record(DiagnosticEvent.AUTOMATION_BLOCKED, "dispatch_failed") {
                it.copy(automationBlocked = it.automationBlocked + 1, lastAutomationBlockedCode = "dispatch_failed")
            }
            return false
        }
        AutomationPolicy.remember(contactProfile.id, cleaned, now)
        deps.settingsStore.incrementAutomationSent()
        deps.settingsStore.incrementRepliesForwarded()
        _lastDispatchOutcome.value = dispatchOutcome
        deps.diagnostics.record(DiagnosticEvent.AUTOMATION_SENT, "routine") {
            it.copy(automationSent = it.automationSent + 1, dispatchAcceptedUnverified = it.dispatchAcceptedUnverified + 1)
        }
        if (firstAutomation) deps.diagnostics.record(DiagnosticEvent.AUTOMATION_DISCLOSED)
        deps.learningRepository.update(contactProfile.id) {
            deps.learningEngine.recordAutomation(it, sent = true, blockReason = null, nowMs = now)
        }
        // An automated acknowledgement is not a training signal for style: do not learn from the model's own text.
        deps.contextStore.remove(session.sessionId)
        deps.contextStore.clearHistory(contactProfile.id)
        postOutcome(ourNotificationId = session.ourNotificationId, outcome = dispatchOutcome, undoable = liveTarget.deletePendingIntent != null, sessionId = session.sessionId, automated = true)
        return true
    }

    private fun PendingExchange.incomingFingerprint(): String = fingerprint()

    // =========================================================================
    // Reply handling
    // =========================================================================

    /**
     * Called by [ReplyCaptureReceiver] after the session was atomically consumed.
     * [source] is SOURCE_MANUAL, SOURCE_ACCEPTED_SUGGESTION or SOURCE_EDITED_SUGGESTION.
     */
    suspend fun onCapturedReply(session: ReplySession, replyText: String, source: String, generationId: Long) {
        when (source) {
            com.ahuman.assistant.notification.ReplyCaptureReceiver.SOURCE_ACCEPTED_SUGGESTION ->
                sendSuggestion(session, generationId, editedText = null)
            com.ahuman.assistant.notification.ReplyCaptureReceiver.SOURCE_EDITED_SUGGESTION ->
                sendSuggestion(session, generationId, editedText = replyText)
            else -> dispatchManualClaimed(session, replyText)
        }
    }

    /** Manual reply path (also used by tests). */
    suspend fun dispatchClaimedSession(session: ReplySession, replyText: String) =
        dispatchManualClaimed(session, replyText)

    private suspend fun dispatchManualClaimed(session: ReplySession, replyText: String) {
        deps.diagnostics.record(DiagnosticEvent.REPLY_CAPTURED) {
            it.copy(repliesCaptured = it.repliesCaptured + 1)
        }
        // Re-check permissions at dispatch time (authorisation, pause, global pause).
        val profile = deps.contactRepository.findById(session.contactId)
        val allowed = profile != null && profile.allowsProcessing && !deps.settingsStore.globalPaused.value
        if (!allowed) {
            discardExchange(session.sessionId)
            completeDispatch(DispatchOutcome.SESSION_EXPIRED)
            replaceNotificationWithOutcome(session.ourNotificationId, DispatchOutcome.SESSION_EXPIRED)
            return
        }
        val exchange = deps.contextStore.get(session.sessionId)
        val outcome = deps.dispatcher.dispatch(session, replyText)
        completeDispatch(outcome)
        if (outcome == DispatchOutcome.ACCEPTED_UNVERIFIED) {
            deps.settingsStore.incrementRepliesForwarded()
            rememberUndo(session)
        }
        if (outcome == DispatchOutcome.ACCEPTED_UNVERIFIED || outcome == DispatchOutcome.EMPTY) {
            learnFromManualReply(session, exchange, profile!!, replyText)
        }
        discardExchange(session.sessionId)
    }

    /** Learns from a manual reply (Phase 4 + Phase 6 shadow evaluation). Never persists raw text. */
    private suspend fun learnFromManualReply(
        session: ReplySession,
        exchange: PendingExchange?,
        contactProfile: ContactProfile,
        replyText: String,
    ) {
        val now = clock()
        val text = replyText.trim()
        if (text.isEmpty()) return
        // Sensitive replies are forwarded but never learned from.
        if (SensitiveContentFilter.isSensitive(text)) {
            deps.diagnostics.record(DiagnosticEvent.SENSITIVE_REPLY_NOT_LEARNED) {
                it.copy(sensitiveRepliesNotLearned = it.sensitiveRepliesNotLearned + 1)
            }
            useHistory(exchange, contactProfile.id, text)
            return
        }
        val exchangeSensitive = exchange?.assessment?.sensitive ?: false
        if (exchange != null && !exchangeSensitive) {
            val incomingText = exchange.incomingText
            deps.learningRepository.update(contactProfile.id) { p ->
                var updated = deps.learningEngine.recordReply(
                    profile = p,
                    incomingText = incomingText,
                    replyText = text,
                    incomingTimestampMs = exchange.incomingTimestampMs,
                    nowMs = now,
                    source = ReplySource.MANUAL,
                )
                // Phase 6: compare the private shadow draft (if any) with the actual reply.
                val draft = exchange.privateDraft
                if (!draft.isNullOrBlank()) {
                    val eval = ShadowEvaluator.evaluate(draft, text)
                    updated = deps.learningEngine.recordShadowEvaluation(updated, eval, exchange.intent, now)
                    deps.diagnostics.record(DiagnosticEvent.SHADOW_DRAFT_EVALUATED, "score_${(eval.overall * 100).toInt()}") {
                        it.copy(shadowDraftsEvaluated = it.shadowDraftsEvaluated + 1)
                    }
                }
                updated
            }
            deps.diagnostics.record(DiagnosticEvent.LEARNING_EXAMPLE_RECORDED, "manual") {
                it.copy(learningExamplesRecorded = it.learningExamplesRecorded + 1)
            }
            // Phase 8: record whether a grounded personal-knowledge fact was used.
            if (exchange.groundedFactIds.isNotEmpty() || exchange.suggestion is SuggestionState.Ready &&
                (exchange.suggestion as SuggestionState.Ready).source == SuggestionSource.PERSONAL_KNOWLEDGE
            ) {
                // No confidence change: personal facts are user-provided, not model evaluation.
            }
        }
        useHistory(exchange, contactProfile.id, text)
    }

    private fun useHistory(exchange: PendingExchange?, contactId: String, replyText: String) {
        if (exchange != null && !exchange.assessment.sensitive) {
            deps.contextStore.appendHistory(contactId, "Them: ${exchange.incomingText.take(200)}")
        }
        deps.contextStore.appendHistory(contactId, "You: ${replyText.take(200)}")
    }

    /** User tapped "Send suggestion" on the notification. */
    suspend fun onSendSuggestionTapped(session: ReplySession, generationId: Long) {
        deps.diagnostics.record(DiagnosticEvent.REPLY_CAPTURED) {
            it.copy(repliesCaptured = it.repliesCaptured + 1)
        }
        sendSuggestion(session, generationId, editedText = null)
    }

    /**
     * Sends an accepted (unedited) suggestion, or an edited version typed in
     * the in-app review screen. [editedText] == null means the exact suggestion.
     * The suggestion is only sent if its generation id still matches — a stale
     * suggestion is never sent.
     */
    private suspend fun sendSuggestion(session: ReplySession, generationId: Long, editedText: String?) {
        val profile = deps.contactRepository.findById(session.contactId)
        val allowed = profile != null && profile.allowsProcessing && !deps.settingsStore.globalPaused.value
        if (!allowed) {
            discardExchange(session.sessionId)
            completeDispatch(DispatchOutcome.SESSION_EXPIRED)
            replaceNotificationWithOutcome(session.ourNotificationId, DispatchOutcome.SESSION_EXPIRED)
            return
        }
        val exchange = deps.contextStore.get(session.sessionId)
        val ready: SuggestionState.Ready? = exchange?.let { it.suggestion as? SuggestionState.Ready }
        if (exchange == null || ready == null || ready.generationId != generationId ||
            exchange.generationId != generationId
        ) {
            // Stale, cancelled or superseded suggestion: never send it.
            deps.diagnostics.record(DiagnosticEvent.SUGGESTION_SUPERSEDED) {
                it.copy(suggestionsSuperseded = it.suggestionsSuperseded + 1)
            }
            _lastDispatchOutcome.value = DispatchOutcome.SESSION_EXPIRED
            replaceNotificationWithOutcome(session.ourNotificationId, DispatchOutcome.SESSION_EXPIRED)
            discardExchange(session.sessionId)
            return
        }
        if (SensitiveContentFilter.isSensitive(ready.text) || (editedText != null && SensitiveContentFilter.isSensitive(editedText))) {
            // Model output that looks sensitive is never sent automatically.
            deps.diagnostics.record(DiagnosticEvent.SUGGESTION_REJECTED, "sensitive_output") {
                it.copy(suggestionsRejected = it.suggestionsRejected + 1)
            }
            _lastDispatchOutcome.value = DispatchOutcome.SESSION_EXPIRED
            replaceNotificationWithOutcome(session.ourNotificationId, DispatchOutcome.SESSION_EXPIRED)
            discardExchange(session.sessionId)
            return
        }

        val textToSend = (editedText ?: ready.text).trim()
        val wasEdited = editedText != null && editedText.trim() != ready.text.trim()
        val outcome = deps.dispatcher.dispatch(session, textToSend)
        val now = clock()
        completeDispatch(outcome)

        if (outcome == DispatchOutcome.ACCEPTED_UNVERIFIED) {
            deps.settingsStore.incrementRepliesForwarded()
            if (wasEdited) deps.settingsStore.incrementSuggestionsEdited() else deps.settingsStore.incrementSuggestionsAccepted()
            // Undo uses WhatsApp's own "Delete message" action when it was captured; the reply PendingIntent itself cannot undo.
            val undoPi = session.deletePendingIntent
                ?: deps.reactionTargets.forFingerprint(exchange.fingerprint())?.deletePendingIntent
            if (undoPi != null) deps.undoStore.put(session, undoPi) else deps.undoStore.remove(session.sessionId)
        }

        if (outcome == DispatchOutcome.ACCEPTED_UNVERIFIED || outcome == DispatchOutcome.EMPTY) {
            val editSimilarity = if (wasEdited) ShadowEvaluator.editSimilarity(ready.text, textToSend) else null
            val suggestionOutcome = if (wasEdited) LearningSuggestionOutcome.EDITED else LearningSuggestionOutcome.ACCEPTED
            val exchangeSensitive = exchange.assessment.sensitive
            deps.diagnostics.record(
                if (wasEdited) DiagnosticEvent.SUGGESTION_EDITED else DiagnosticEvent.SUGGESTION_ACCEPTED,
                if (wasEdited) "similarity_${((editSimilarity ?: 0f) * 100).toInt()}" else "accepted",
            ) {
                if (wasEdited) it.copy(suggestionsEdited = it.suggestionsEdited + 1)
                else it.copy(suggestionsAccepted = it.suggestionsAccepted + 1)
            }
            if (!exchangeSensitive) {
                val incomingText = exchange.incomingText
                deps.learningRepository.update(session.contactId) { p ->
                    // Phase 4: an accepted suggestion is a genuine reply in the user's style.
                    // An edited suggestion is learned ONLY as the final edited text the user sent.
                    var updated = deps.learningEngine.recordReply(
                        profile = p,
                        incomingText = incomingText,
                        replyText = textToSend,
                        incomingTimestampMs = exchange.incomingTimestampMs,
                        nowMs = now,
                        source = ReplySource.SUGGESTION_EDITED,
                    )
                    // Phase 6: evaluate the suggestion (not the edit) against the final text.
                    val eval = ShadowEvaluator.evaluate(ready.text, textToSend)
                    updated = deps.learningEngine.recordShadowEvaluation(updated, eval, exchange.intent, now)
                    // Phase 7: suggestion feedback + confidence evidence.
                    updated = deps.learningEngine.recordSuggestionOutcome(
                        profile = updated,
                        outcome = suggestionOutcome,
                        editSimilarity = editSimilarity,
                        incomingIntent = exchange.intent,
                        language = exchange.language,
                        nowMs = now,
                    )
                    updated
                }
                deps.diagnostics.record(DiagnosticEvent.LEARNING_EXAMPLE_RECORDED, if (wasEdited) "edited_suggestion" else "accepted_suggestion") {
                    it.copy(learningExamplesRecorded = it.learningExamplesRecorded + 1, shadowDraftsEvaluated = it.shadowDraftsEvaluated + 1)
                }
            }
            useHistory(exchange, session.contactId, textToSend)
        }
        discardExchange(session.sessionId)
    }

    /** User tapped Regenerate (in the notification). */
    suspend fun onRegenerateRequested(sessionId: String) {
        val exchange = deps.contextStore.get(sessionId) ?: return
        val session = deps.sessionStore.findActive(sessionId) ?: return
        val contactProfile = deps.contactRepository.findById(exchange.contactId) ?: return
        if (!contactProfile.allowsProcessing || deps.settingsStore.globalPaused.value) return
        if (exchange.assessment.sensitive) return
        val now = clock()
        val newGenId = deps.orchestrator.nextGenerationId()
        val updated = deps.contextStore.update(sessionId) {
            it.copy(
                generationId = newGenId,
                suggestion = SuggestionState.Generating,
                regenerationCount = it.regenerationCount + 1,
                rejectionRecorded = true,
                privateDraft = null,
            )
        } ?: return
        deps.diagnostics.record(DiagnosticEvent.SUGGESTION_REGENERATED, "count_${updated.regenerationCount}") {
            it.copy(suggestionsRegenerated = it.suggestionsRegenerated + 1)
        }
        if (exchange.readySuggestion != null && !exchange.rejectionRecorded) {
            // First regeneration after a shown suggestion counts as 'regenerated' feedback once.
            deps.learningRepository.update(exchange.contactId) {
                deps.learningEngine.recordSuggestionOutcome(
                    profile = it,
                    outcome = LearningSuggestionOutcome.REGENERATED,
                    editSimilarity = null,
                    incomingIntent = exchange.intent,
                    language = exchange.language,
                    nowMs = now,
                )
            }
        }
        // Cancel the previous generation and start a new one.
        deps.modelManager.cancelActive()
        postPrompt(
            session = session,
            contactProfile = contactProfile,
            currency = updated,
            suggestion = SuggestionState.Generating,
            assisted = true,
        )
        deps.aiScope.launch {
            runCatching { generateForExchange(sessionId, newGenId, variant = updated.regenerationCount) }
        }
    }

    /** Entry point for the in-app review screen: send an edited suggestion. */
    suspend fun submitEditedSuggestion(sessionId: String, editedText: String): DispatchOutcome {
        val claimed = deps.sessionStore.consume(sessionId)
        if (claimed !is ConsumeResult.Ready) {
            reportStaleOrDuplicate(sessionId)
            return DispatchOutcome.SESSION_EXPIRED
        }
        val exchange = deps.contextStore.get(sessionId)
        val genId = exchange?.readySuggestion?.generationId ?: 0L
        deps.diagnostics.record(DiagnosticEvent.REPLY_CAPTURED) {
            it.copy(repliesCaptured = it.repliesCaptured + 1)
        }
        sendSuggestion(claimed.session, genId, editedText = editedText)
        return _lastDispatchOutcome.value ?: DispatchOutcome.SESSION_EXPIRED
    }

    /** Records that the user rejected/ignored a suggestion from the in-app review screen. */
    suspend fun rejectSuggestion(sessionId: String, reason: LearningSuggestionOutcome) {
        val exchange = deps.contextStore.get(sessionId) ?: return
        if (exchange.rejectionRecorded) return
        val now = clock()
        deps.contextStore.update(sessionId) { it.copy(rejectionRecorded = true) }
        when (reason) {
            LearningSuggestionOutcome.REJECTED -> deps.diagnostics.record(DiagnosticEvent.SUGGESTION_REJECTED) {
                it.copy(suggestionsRejected = it.suggestionsRejected + 1)
            }
            LearningSuggestionOutcome.IGNORED -> deps.diagnostics.record(DiagnosticEvent.SUGGESTION_IGNORED) {
                it.copy(suggestionsIgnored = it.suggestionsIgnored + 1)
            }
            else -> Unit
        }
        if (!exchange.assessment.sensitive && exchange.readySuggestion?.source == SuggestionSource.MODEL) {
            deps.learningRepository.update(exchange.contactId) {
                deps.learningEngine.recordSuggestionOutcome(
                    profile = it,
                    outcome = reason,
                    editSimilarity = null,
                    incomingIntent = exchange.intent,
                    language = exchange.language,
                    nowMs = now,
                )
            }
        }
    }

    private fun rememberUndo(session: ReplySession) {
        val exchange = deps.contextStore.get(session.sessionId) ?: return
        val target = deps.reactionTargets.forFingerprint(exchange.incomingFingerprint())
        val deletePi = session.deletePendingIntent ?: target?.deletePendingIntent
        if (deletePi != null) deps.undoStore.put(session, deletePi) else deps.undoStore.remove(session.sessionId)
    }

    private fun discardExchange(sessionId: String) {
        deps.contextStore.remove(sessionId)
        deps.undoStore.pruneExpired()
    }

    /** One-step undo: fires ONLY WhatsApp's verified "Delete message" action for the last reply. */
    suspend fun onUndoLastReply(sessionId: String) {
        val undo = deps.undoStore.remove(sessionId) ?: return
        val ok = deps.dispatcher.dispatchDelete(undo.deletePendingIntent, undo.expiresAtMs)
        if (ok) {
            deps.diagnostics.record(DiagnosticEvent.REPLY_CAPTURED, "undo_attempted")
        }
    }

    fun reportSessionExpired(sessionId: String, ourNotificationId: Int? = null) {
        _lastDispatchOutcome.value = DispatchOutcome.SESSION_EXPIRED
        deps.diagnostics.record(DiagnosticEvent.SESSION_EXPIRED) {
            it.copy(sessionsExpired = it.sessionsExpired + 1, activeSessions = deps.sessionStore.activeCount())
        }
        if (ourNotificationId != null) {
            replaceNotificationWithOutcome(ourNotificationId, DispatchOutcome.SESSION_EXPIRED)
        }
    }

    fun reportStaleOrDuplicate(sessionId: String) {
        _lastDispatchOutcome.value = DispatchOutcome.SESSION_EXPIRED
        deps.diagnostics.record(DiagnosticEvent.DUPLICATE_OR_STALE_REPLY_BLOCKED) {
            it.copy(duplicateOrStaleRepliesBlocked = it.duplicateOrStaleRepliesBlocked + 1)
        }
    }

    /** Convenience for tests / in-process callers: claims and dispatches a manual reply. */
    suspend fun onReplySubmitted(sessionId: String, replyText: String) {
        when (val claimed = deps.sessionStore.consume(sessionId)) {
            is ConsumeResult.Ready -> dispatchClaimedSession(claimed.session, replyText)
            is ConsumeResult.Expired -> reportSessionExpired(sessionId, claimed.ourNotificationId)
            is ConsumeResult.AlreadyUsed -> reportStaleOrDuplicate(sessionId)
            is ConsumeResult.NotFound -> reportStaleOrDuplicate(sessionId)
        }
    }

    private fun completeDispatch(outcome: DispatchOutcome) {
        _lastDispatchOutcome.value = outcome
        when (outcome) {
            DispatchOutcome.ACCEPTED_UNVERIFIED ->
                deps.diagnostics.record(DiagnosticEvent.DISPATCH_ACCEPTED_UNVERIFIED) {
                    it.copy(dispatchAcceptedUnverified = it.dispatchAcceptedUnverified + 1, activeSessions = deps.sessionStore.activeCount())
                }
            DispatchOutcome.FAILED ->
                deps.diagnostics.record(DiagnosticEvent.DISPATCH_FAILED) {
                    it.copy(dispatchFailed = it.dispatchFailed + 1, activeSessions = deps.sessionStore.activeCount())
                }
            DispatchOutcome.EMPTY ->
                deps.diagnostics.record(DiagnosticEvent.DISPATCH_EMPTY) {
                    it.copy(emptyReplies = it.emptyReplies + 1)
                }
            DispatchOutcome.SESSION_EXPIRED ->
                deps.diagnostics.record(DiagnosticEvent.SESSION_EXPIRED) {
                    it.copy(sessionsExpired = it.sessionsExpired + 1, activeSessions = deps.sessionStore.activeCount())
                }
        }
    }

    // ---- Notification secondary actions -------------------------------------

    fun onIgnore(sessionId: String) {
        val session = deps.sessionStore.invalidate(sessionId, SessionTermination.INVALIDATED_PAUSED)
        if (session != null) cancelOurNotification(session.ourNotificationId)
        val exchange = deps.contextStore.remove(sessionId)
        val ignoredReady: SuggestionState.Ready? = exchange?.let { it.suggestion as? SuggestionState.Ready }
        if (exchange != null && !exchange.rejectionRecorded && ignoredReady != null) {
            // An ignored suggestion is a negative feedback signal (once per exchange).
            // The exchange itself is already removed and is never put back.
            deps.aiScope.launch {
                runCatching {
                    deps.learningRepository.update(exchange.contactId) {
                        deps.learningEngine.recordSuggestionOutcome(
                            profile = it, outcome = LearningSuggestionOutcome.IGNORED, editSimilarity = null,
                            incomingIntent = exchange.intent, language = exchange.language, nowMs = clock(),
                        )
                    }
                }
                deps.diagnostics.record(DiagnosticEvent.SUGGESTION_IGNORED) { it.copy(suggestionsIgnored = it.suggestionsIgnored + 1) }
            }
        }
        deps.diagnostics.record(DiagnosticEvent.SESSION_IGNORED_BY_USER) {
            it.copy(activeSessions = deps.sessionStore.activeCount())
        }
    }

    suspend fun onPauseContact(sessionId: String) {
        val session = deps.sessionStore.invalidate(sessionId, SessionTermination.INVALIDATED_PAUSED) ?: return
        deps.contactRepository.setLearningEnabled(session.contactId, false, clock())
        deps.contextStore.remove(sessionId)
        cancelOurNotification(session.ourNotificationId)
        deps.diagnostics.record(DiagnosticEvent.CONTACT_PAUSED_BY_USER) {
            it.copy(activeSessions = deps.sessionStore.activeCount())
        }
    }

    fun onDismiss(sessionId: String) {
        deps.sessionStore.invalidate(sessionId, SessionTermination.INVALIDATED_PAUSED)
        deps.contextStore.remove(sessionId)
        deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
    }

    /**
     * WhatsApp removed its own notification (e.g. the user opened the chat).
     * Any open prompt is retired and the exchange is dropped. The verified
     * reply target stays in RecentReplyTargets (memory only, 30 min) so the
     * user can still send a suggestion the model was generating.
     */
    fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification) {
        val removed = deps.sessionStore.invalidateByNotificationKey(
            sbn.key,
            SessionTermination.INVALIDATED_NOTIFICATION_REMOVED,
        )
        if (removed.isEmpty()) return
        for (session in removed) {
            cancelOurNotification(session.ourNotificationId)
            deps.contextStore.remove(session.sessionId)
        }
        deps.diagnostics.record(DiagnosticEvent.NOTIFICATION_REMOVED_SESSION_INVALIDATED) {
            it.copy(
                sessionsInvalidatedByRemoval = it.sessionsInvalidatedByRemoval + removed.size,
                activeSessions = deps.sessionStore.activeCount(),
            )
        }
    }

    // ---- Contact profile management -----------------------------------------

    suspend fun authoriseContact(
        identity: ConversationIdentity,
        displayLabel: String,
        observedLabel: String? = null,
    ): ContactProfile {
        val profile = deps.contactRepository.authorise(identity, displayLabel, observedLabel, clock())
        deps.seenRegistry.remove(identity.key)
        return profile
    }

    suspend fun setContactLearningEnabled(contactId: String, enabled: Boolean) {
        if (!deps.contactRepository.setLearningEnabled(contactId, enabled, clock())) return
        if (!enabled) invalidateSessionsForContact(contactId, SessionTermination.INVALIDATED_PAUSED)
        deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
    }

    suspend fun setContactPaused(contactId: String, paused: Boolean) {
        if (!deps.contactRepository.setPaused(contactId, paused, clock())) return
        if (paused) invalidateSessionsForContact(contactId, SessionTermination.INVALIDATED_PAUSED)
        deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
    }

    suspend fun setContactMode(contactId: String, mode: ContactMode) {
        val current = deps.learningRepository.profileOrNew(contactId)
        val now = clock()
        val target = deps.settingsStore.readinessTargetPercent.value
        val summary = ConfidenceEngine.summarize(current, now, target)
        // Assisted and Limited automation require the evidence threshold to be reached.
        // Reaching the threshold never enables automation by itself.
        if (mode != ContactMode.MANUAL_LEARNING && !summary.readyForAssisted) {
            _lastAutomationNotice.value =
                "Readiness target ${summary.readinessPercent}% not yet reached (confidence ${summary.confidencePercent}% with ${current.confidence.totalOutcomes} evaluated outcomes). Stay in Manual learning mode and keep replying manually."
            return
        }
        deps.learningRepository.setMode(contactId, mode)
        _lastAutomationNotice.value = null
        if (mode != ContactMode.LIMITED_AUTOMATION) {
            val exchanges = deps.contextStore.removeByContact(contactId)
            for (e in exchanges) deps.sessionStore.invalidate(e.sessionId, SessionTermination.INVALIDATED_PAUSED)
        }
    }

    suspend fun resetContactLearning(contactId: String) {
        invalidateSessionsForContact(contactId, SessionTermination.INVALIDATED_PAUSED)
        deps.contextStore.removeByContact(contactId)
        deps.learningRepository.resetLearning(contactId)
        deps.diagnostics.record(DiagnosticEvent.LEARNING_PROFILE_RESET)
    }

    suspend fun revokeContactAuthorisation(contactId: String) {
        val profile = deps.contactRepository.findById(contactId)
        invalidateSessionsForContact(contactId, SessionTermination.INVALIDATED_CONTACT_REMOVED)
        deps.contextStore.removeByContact(contactId)
        val changed = deps.contactRepository.setAuthorised(contactId, false, clock())
        if (changed && profile != null) {
            deps.seenRegistry.remove(profile.identityKey)
            deps.reactionTargets.removeContact(profile.identityKey)
        }
        deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
    }

    suspend fun reauthoriseContact(contactId: String) {
        deps.contactRepository.setAuthorised(contactId, true, clock())
        deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
    }

    suspend fun deleteContactProfile(contactId: String) {
        invalidateSessionsForContact(contactId, SessionTermination.INVALIDATED_CONTACT_REMOVED)
        deps.contextStore.removeByContact(contactId)
        deps.contextStore.clearHistory(contactId)
        deps.reactionTargets.removeContact(deps.contactRepository.findById(contactId)?.identityKey ?: "")
        deps.undoStore.removeByContact(contactId)
        deps.contactRepository.delete(contactId)
        deps.learningRepository.deleteProfile(contactId)
        deps.learningRepository.removeContactScope(contactId)
        deps.diagnostics.record(DiagnosticEvent.LEARNING_PROFILE_DELETED)
        deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
    }

    suspend fun updateContactLabel(contactId: String, newLabel: String) {
        deps.contactRepository.updateLabel(contactId, newLabel, clock())
    }

    suspend fun applyObservedNameChange(contactId: String) {
        deps.contactRepository.applyObservedNameChange(contactId, clock())
    }

    suspend fun dismissObservedNameChange(contactId: String) {
        deps.contactRepository.dismissObservedNameChange(contactId, clock())
    }

    suspend fun setGlobalPaused(paused: Boolean) {
        deps.settingsStore.setGlobalPaused(paused)
        if (paused) {
            // Global pause is also the emergency stop: cancel every generation,
            // invalidate sessions, drop temporary context and undo targets.
            deps.modelManager.cancelActive()
            deps.contextStore.clear()
            deps.undoStore.clear()
            invalidateAll(SessionTermination.INVALIDATED_PAUSED, DiagnosticEvent.ALL_SESSIONS_INVALIDATED_PAUSED)
        }
    }

    fun invalidateAllForAccessRevoked() {
        deps.modelManager.cancelActive()
        deps.contextStore.clear()
        invalidateAll(SessionTermination.INVALIDATED_PAUSED, DiagnosticEvent.ALL_SESSIONS_INVALIDATED_ACCESS_REVOKED)
    }

    /** Complete local data deletion (Phase 3): every store, in memory and on disk. */
    suspend fun resetAll() {
        deps.modelManager.cancelActive()
        deps.sessionStore.invalidateAll(SessionTermination.INVALIDATED_RESET).forEach { cancelOurNotification(it.ourNotificationId) }
        deps.contactRepository.deleteAll()
        deps.learningRepository.deleteAll()
        deps.seenRegistry.clear()
        deps.activeHints.clear()
        deps.messageDeduper.clear()
        deps.contextStore.clear()
        deps.reactionTargets.clear()
        deps.undoStore.clear()
        AutomationPolicy.clearMemory()
        deps.settingsStore.clear()
        deps.diagnostics.resetAll()
        deps.diagnostics.record(DiagnosticEvent.ALL_SESSIONS_INVALIDATED_RESET)
    }

    /** Complete local data deletion INCLUDING downloaded model files. */
    suspend fun resetAllIncludingModels() {
        resetAll()
        deps.modelManager.requestUnload()
        deps.downloadManager.deleteAll()
    }

    private fun invalidateSessionsForContact(contactId: String, reason: SessionTermination) {
        val removed = deps.sessionStore.invalidateByContact(contactId, reason)
        for (s in removed) {
            cancelOurNotification(s.ourNotificationId)
            deps.contextStore.remove(s.sessionId)
            deps.undoStore.remove(s.sessionId)
        }
        deps.modelManager.cancelActive()
    }

    private fun invalidateAll(reason: SessionTermination, event: DiagnosticEvent) {
        val removed = deps.sessionStore.invalidateAll(reason)
        for (s in removed) cancelOurNotification(s.ourNotificationId)
        if (removed.isNotEmpty()) {
            deps.diagnostics.record(event) { it.copy(activeSessions = deps.sessionStore.activeCount()) }
        } else {
            deps.diagnostics.update { it.copy(activeSessions = deps.sessionStore.activeCount()) }
        }
    }

    private fun postPrompt(
        session: ReplySession,
        contactProfile: ContactProfile,
        currency: PendingExchange,
        suggestion: SuggestionState,
        assisted: Boolean,
    ) {
        val redacted = if (currency.assessment.sensitive) SensitiveContentFilter.redactedPreview(currency.assessment) else null
        val notification = NotificationReplyBuilder.build(
            context = app,
            session = session,
            contactLabel = contactProfile.displayLabel,
            incomingText = currency.incomingText,
            senderName = null,
            suggestion = suggestion,
            assisted = assisted,
            textResultKeys = session.textResultKeys.ifEmpty { listOf(NotificationReplyBuilder.EXTRA_REMOTE_INPUT) },
            redactedPreview = redacted,
            needsUserInputReason = currency.needsUserInputReason,
        )
        try {
            NotificationManagerCompat.from(app).notify(session.ourNotificationId, notification)
        } catch (_: SecurityException) {
            deps.sessionStore.invalidate(session.sessionId, SessionTermination.INVALIDATED_REPLACED)
            deps.contextStore.remove(session.sessionId)
        }
    }

    private fun postOutcome(
        ourNotificationId: Int,
        outcome: DispatchOutcome,
        undoable: Boolean = false,
        sessionId: String? = null,
        automated: Boolean = false,
    ) {
        NotificationReplyBuilder.notifyOutcome(app, ourNotificationId, outcome, undoable, sessionId, automated)
    }

    private fun replaceNotificationWithOutcome(ourNotificationId: Int, outcome: DispatchOutcome) {
        NotificationReplyBuilder.notifyOutcome(app, ourNotificationId, outcome)
    }

    private fun cancelOurNotification(ourNotificationId: Int) {
        try {
            NotificationManagerCompat.from(app).cancel(ourNotificationId)
        } catch (_: Throwable) {
            // ignore
        }
    }

    private fun preferredLanguage(profile: LearningProfile): String {
        if (profile.languageMix.total <= 0.001f) return LanguageDetector.HINGLISH
        return profile.languageMix.dominant()
    }
}
