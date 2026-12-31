package com.ahuman.assistant.ui

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ahuman.assistant.AHumanApplication
import com.ahuman.assistant.ai.SuggestionSource
import com.ahuman.assistant.ai.model.DownloadPhase
import com.ahuman.assistant.ai.model.DownloadStatus
import com.ahuman.assistant.ai.model.ImportedModel
import com.ahuman.assistant.ai.model.ImportResult
import com.ahuman.assistant.ai.model.ModelCatalog
import com.ahuman.assistant.ai.model.ModelManager
import com.ahuman.assistant.ai.model.ModelRuntimeStatus
import com.ahuman.assistant.ai.model.ModelSpec
import com.ahuman.assistant.ai.model.ModelState
import com.ahuman.assistant.ai.model.ModelStore
import com.ahuman.assistant.ai.model.ReadinessTestResult
import com.ahuman.assistant.context.PendingExchange
import com.ahuman.assistant.context.SuggestionState
import com.ahuman.assistant.diagnostics.DiagnosticsSnapshot
import com.ahuman.assistant.diagnostics.ListenerRebinder
import com.ahuman.assistant.importer.ImportPreview
import com.ahuman.assistant.importer.WhatsAppChatParser
import com.ahuman.assistant.knowledge.FactCategory
import com.ahuman.assistant.knowledge.GroundedReplyEngine
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.learning.ConfidenceEngine
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.LearningProfile
import com.ahuman.assistant.learning.LearningSummary
import com.ahuman.assistant.learning.SuggestionOutcome as LearningSuggestionOutcome
import com.ahuman.assistant.model.ContactProfile
import com.ahuman.assistant.model.ConversationIdentity
import com.ahuman.assistant.notification.DispatchOutcome
import com.ahuman.assistant.notification.WhatsAppNotificationExtractor
import com.ahuman.assistant.notification.WhatsAppNotificationListenerService
import com.ahuman.assistant.storage.SeenConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID

data class DashboardState(
    val listenerConnected: Boolean = false,
    val notificationAccessGranted: Boolean = false,
    val postalNotificationsGranted: Boolean = false,
    val whatsappInstalled: Boolean = false,
    val globalPaused: Boolean = false,
    val activeSessions: Int = 0,
    val aiRuntimeAvailable: Boolean = false,
    val modelInstalled: Boolean = false,
    val modelLabel: String? = null,
    val modelState: ModelState = ModelState.UNLOADED,
    val automationMasterEnabled: Boolean = false,
    val readinessTargetPercent: Int = 80,
)

/** Transient UI result for model readiness test. */
data class ReadinessUiState(
    val running: Boolean = false,
    val result: ReadinessTestResult? = null,
)

/** An in-app pending suggestion awaiting the user's decision. */
data class ReviewItem(
    val exchange: PendingExchange,
    val contact: ContactProfile?,
)

data class ImportSessionState(
    val fileName: String? = null,
    val senders: List<String> = emptyList(),
    val confirmUser: String? = null,
    val preview: ImportPreview? = null,
    val parsed: com.ahuman.assistant.importer.ImportResult? = null,
    val contactId: String? = null,
    val applying: Boolean = false,
    val progress: Int = 0,
    val total: Int = 0,
    val applied: Int? = null,
    val error: String? = null,
)

class AHumanViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AHumanApplication
    private val deps = app.container

    private val dashboardState = MutableStateFlow(DashboardState())
    val dashboard: StateFlow<DashboardState> = dashboardState.asStateFlow()

    val diagnostics: StateFlow<DiagnosticsSnapshot> = deps.diagnostics.snapshot
    /** All stored profiles, including revoked ones (authorised == false). */
    val contacts: StateFlow<List<ContactProfile>> = deps.contactRepository.contacts
    val seen: StateFlow<List<SeenConversation>> = deps.seenRegistry.seen
    val lastDispatchOutcome: StateFlow<DispatchOutcome?> = deps.coordinator.lastDispatchOutcome
    val lastAutomationNotice: StateFlow<String?> = deps.coordinator.lastAutomationNotice
    val globalPaused: StateFlow<Boolean> = deps.settingsStore.globalPaused
    val automationMasterEnabled: StateFlow<Boolean> = deps.settingsStore.automationMasterEnabled
    val readinessTargetPercent: StateFlow<Int> = deps.settingsStore.readinessTargetPercent
    val idleUnloadMinutes: StateFlow<Int> = deps.settingsStore.modelIdleUnloadMinutes
    val generationMaxTokens: StateFlow<Int> = deps.settingsStore.generationMaxTokens
    val generationTemperature: StateFlow<Float> = deps.settingsStore.generationTemperature
    val generationTimeoutSeconds: StateFlow<Int> = deps.settingsStore.generationTimeoutSeconds
    val activeModelId: StateFlow<String?> = deps.settingsStore.activeModelId

    val learningProfiles: StateFlow<Map<String, LearningProfile>> = deps.learningRepository.profilesFlow
    val facts: StateFlow<List<PersonalFact>> = deps.learningRepository.factsFlow
    val exchanges: StateFlow<Map<String, PendingExchange>> = deps.contextStore.exchanges
    val modelStatus: StateFlow<ModelRuntimeStatus> = deps.modelManager.status
    val downloadStates: StateFlow<Map<String, DownloadStatus>> = deps.downloadManager.states
    val importedModels: StateFlow<List<ImportedModel>> = deps.modelStore.importedModels

    val repliesForwarded: StateFlow<Int> = deps.settingsStore.repliesForwarded
    val suggestionsGenerated: StateFlow<Int> = deps.settingsStore.suggestionsGenerated
    val suggestionsAccepted: StateFlow<Int> = deps.settingsStore.suggestionsAccepted
    val suggestionsEdited: StateFlow<Int> = deps.settingsStore.suggestionsEdited
    val automationSent: StateFlow<Int> = deps.settingsStore.automationSent

    private val _readiness = MutableStateFlow(ReadinessUiState())
    val readiness: StateFlow<ReadinessUiState> = _readiness.asStateFlow()

    private val _modelNotice = MutableStateFlow<String?>(null)
    val modelNotice: StateFlow<String?> = _modelNotice.asStateFlow()

    private val _importState = MutableStateFlow(ImportSessionState())
    val importState: StateFlow<ImportSessionState> = _importState.asStateFlow()
    @Volatile
    private var importCancelled = false
    private var importJob: kotlinx.coroutines.Job? = null

    private val _reviewDrafts = MutableStateFlow<Map<String, String>>(emptyMap())
    /** In-app edit drafts for suggestions, by session id (memory only). */
    val reviewDrafts: StateFlow<Map<String, String>> = _reviewDrafts.asStateFlow()

    private val _reviewNotice = MutableStateFlow<String?>(null)
    val reviewNotice: StateFlow<String?> = _reviewNotice.asStateFlow()

    private val _factNotice = MutableStateFlow<String?>(null)
    val factNotice: StateFlow<String?> = _factNotice.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                deps.listenerStatus.connected,
                deps.settingsStore.globalPaused,
                deps.diagnostics.snapshot,
            ) { connected, paused, diag ->
                Triple(connected, paused, diag.activeSessions)
            }.collect { (connected, _ /* paused is read from the store */, active) ->
                refreshDashboard(connectedOverride = connected, activeOverride = active)
            }
        }
        viewModelScope.launch {
            // Keep the dashboard's model readiness in sync with runtime state.
            deps.modelManager.status.collect { refreshDashboard() }
        }
        viewModelScope.launch {
            deps.learningRepository.loaded.collect { refreshDashboard() }
        }
        viewModelScope.launch {
            deps.settingsStore.readinessTargetPercent.collect { refreshDashboard() }
        }
        viewModelScope.launch {
            deps.settingsStore.modelIdleUnloadMinutes.collect { minutes ->
                deps.modelManager.setIdleUnloadPolicy(minutes * 60_000L)
            }
        }
        viewModelScope.launch {
            deps.contextStore.exchanges.collect { map ->
                // Drop drafts for exchanges that no longer exist.
                val keep = _reviewDrafts.value.filterKeys { it in map }
                if (keep.size != _reviewDrafts.value.size) _reviewDrafts.value = keep
            }
        }
    }

    /**
     * Re-reads system permission state and recomputes the dashboard.
     * Listener "connected" is taken from real service callbacks; when access is
     * granted but the listener is not bound, a safe rate-limited rebind is
     * requested and the UI updates automatically when the service reports back.
     */
    fun refreshDashboard(connectedOverride: Boolean? = null, activeOverride: Int? = null) {
        val context = getApplication<Application>()
        val accessGranted = WhatsAppNotificationListenerService.isNotificationAccessGranted(context)
        val notificationsGranted = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val whatsappInstalled = try {
            context.packageManager.getLaunchIntentForPackage(WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) != null
        } catch (_: Throwable) {
            false
        }
        val connected = connectedOverride ?: deps.listenerStatus.connected.value
        dashboardState.value = DashboardState(
            listenerConnected = connected && accessGranted,
            notificationAccessGranted = accessGranted,
            postalNotificationsGranted = notificationsGranted,
            whatsappInstalled = whatsappInstalled,
            globalPaused = deps.settingsStore.globalPaused.value,
            activeSessions = activeOverride ?: deps.sessionStore.activeCount(),
            aiRuntimeAvailable = deps.aiRuntimeAvailable,
            modelInstalled = deps.activeModelLabel() != null,
            modelLabel = deps.activeModelLabel(),
            modelState = deps.modelManager.status.value.state,
            automationMasterEnabled = deps.settingsStore.automationMasterEnabled.value,
            readinessTargetPercent = deps.settingsStore.readinessTargetPercent.value,
        )
        if (!accessGranted) {
            deps.coordinator.invalidateAllForAccessRevoked()
        } else if (!connected) {
            // Ask Android to bind the listener again (supported, rate-limited).
            ListenerRebinder.requestRebindIfNeeded(context)
        }
    }

    /** Manual "Reconnect" button: bypasses the short throttle once. */
    fun reconnectListener() {
        val context = getApplication<Application>()
        if (WhatsAppNotificationListenerService.isNotificationAccessGranted(context)) {
            ListenerRebinder.requestRebindIfNeeded(context, force = true)
        }
        refreshDashboard()
    }

    fun openNotificationAccessSettings() {
        val context = getApplication<Application>()
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            // Fall back to this app's notification access details page on API 30+.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                            putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                WhatsAppNotificationListenerService::class.java.name,
                            )
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                    )
                } catch (_: Throwable) {
                    // Ignore: user can navigate manually.
                }
            }
        }
    }

    fun openAppNotificationSettings() {
        val context = getApplication<Application>()
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            try {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            } catch (_: Throwable) { /* ignore */ }
        }
    }

    fun openAppDetailsSettings() {
        val context = getApplication<Application>()
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = android.net.Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) { /* ignore */ }
    }

    fun openWhatsApp() {
        val context = getApplication<Application>()
        val launch = context.packageManager.getLaunchIntentForPackage(WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(launch)
        } catch (_: Throwable) { /* ignore */ }
    }

    // ---- Contact management -------------------------------------------------

    fun authoriseFromSeen(seen: SeenConversation, displayLabel: String) {
        viewModelScope.launch {
            val identity = ConversationIdentity.fromKey(seen.identityKey, seen.source)
            deps.coordinator.authoriseContact(identity, displayLabel, seen.displayLabel)
        }
    }

    fun setLearningEnabled(contactId: String, enabled: Boolean) {
        viewModelScope.launch { deps.coordinator.setContactLearningEnabled(contactId, enabled) }
    }

    fun setPaused(contactId: String, paused: Boolean) {
        viewModelScope.launch { deps.coordinator.setContactPaused(contactId, paused) }
    }

    fun revokeAuthorisation(contactId: String) {
        viewModelScope.launch { deps.coordinator.revokeContactAuthorisation(contactId) }
    }

    fun reauthorise(contactId: String) {
        viewModelScope.launch { deps.coordinator.reauthoriseContact(contactId) }
    }

    fun deleteProfile(contactId: String) {
        viewModelScope.launch {
            deps.coordinator.deleteContactProfile(contactId)
            clearReviewDraftsForContact(contactId)
        }
    }

    fun updateLabel(contactId: String, newLabel: String) {
        viewModelScope.launch { deps.coordinator.updateContactLabel(contactId, newLabel) }
    }

    fun applyNameChange(contactId: String) {
        viewModelScope.launch { deps.coordinator.applyObservedNameChange(contactId) }
    }

    fun dismissNameChange(contactId: String) {
        viewModelScope.launch { deps.coordinator.dismissObservedNameChange(contactId) }
    }

    fun setGlobalPaused(paused: Boolean) {
        viewModelScope.launch {
            deps.coordinator.setGlobalPaused(paused)
            if (paused) _reviewDrafts.value = emptyMap()
            refreshDashboard()
        }
    }

    fun resetAll() {
        viewModelScope.launch {
            deps.coordinator.resetAll()
            _reviewDrafts.value = emptyMap()
            refreshDashboard()
        }
    }

    fun resetAllIncludingModels() {
        viewModelScope.launch {
            deps.coordinator.resetAllIncludingModels()
            _reviewDrafts.value = emptyMap()
            refreshDashboard()
        }
    }

    fun clearDiagnosticsHistory() {
        deps.diagnostics.clearHistory()
    }

    // ---- Contact mode / learning -------------------------------------------

    fun setContactMode(contactId: String, mode: ContactMode) {
        viewModelScope.launch { deps.coordinator.setContactMode(contactId, mode) }
    }

    fun clearAutomationNotice() {
        deps.coordinator.clearAutomationNotice()
    }

    fun resetContactLearning(contactId: String) {
        viewModelScope.launch {
            deps.coordinator.resetContactLearning(contactId)
            clearReviewDraftsForContact(contactId)
        }
    }

    fun setAutomationMaster(enabled: Boolean) {
        deps.settingsStore.setAutomationMasterEnabled(enabled)
        refreshDashboard()
    }

    fun setReadinessTarget(percent: Int) {
        deps.settingsStore.setReadinessTargetPercent(percent)
    }

    fun setModelIdleUnloadMinutes(minutes: Int) {
        deps.settingsStore.setModelIdleUnloadMinutes(minutes)
    }

    fun setGenerationMaxTokens(tokens: Int) {
        deps.settingsStore.setGenerationMaxTokens(tokens)
    }

    fun setGenerationTemperature(temp: Float) {
        deps.settingsStore.setGenerationTemperature(temp)
    }

    fun setGenerationTimeoutSeconds(seconds: Int) {
        deps.settingsStore.setGenerationTimeoutSeconds(seconds)
    }

    // ---- Personal knowledge -------------------------------------------------

    fun addFact(
        category: FactCategory,
        label: String,
        value: String,
        contactIds: Set<String>,
        expiresAtMs: Long?,
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val fact = PersonalFact(
                id = "fact_" + UUID.randomUUID().toString().replace("-", "").take(12),
                category = category,
                label = label.trim().ifEmpty { category.title },
                value = value.trim(),
                contactIds = contactIds,
                createdAtMs = now,
                updatedAtMs = now,
                expiresAtMs = expiresAtMs,
            )
            if (fact.value.isEmpty()) {
                _factNotice.value = "Enter a value for the fact."
                return@launch
            }
            deps.learningRepository.addFact(fact)
            deps.diagnostics.record(com.ahuman.assistant.diagnostics.DiagnosticEvent.PERSONAL_FACT_SAVED, category.name.lowercase())
            _factNotice.value = "Saved \"${fact.label}\"."
        }
    }

    fun updateFact(fact: PersonalFact) {
        viewModelScope.launch {
            deps.learningRepository.updateFact(fact)
            deps.diagnostics.record(com.ahuman.assistant.diagnostics.DiagnosticEvent.PERSONAL_FACT_SAVED, "updated")
            _factNotice.value = "Updated \"${fact.label}\"."
        }
    }

    fun deleteFact(id: String) {
        viewModelScope.launch {
            deps.learningRepository.deleteFact(id)
            deps.diagnostics.record(com.ahuman.assistant.diagnostics.DiagnosticEvent.PERSONAL_FACT_DELETED)
            _factNotice.value = "Fact deleted."
        }
    }

    fun clearFactNotice() {
        _factNotice.value = null
    }

    // ---- AI model management -----------------------------------------------

    fun downloadModel(spec: ModelSpec) {
        _modelNotice.value = null
        deps.downloadManager.start(spec)
    }

    fun pauseDownload(modelId: String) = deps.downloadManager.pause(modelId)

    fun cancelDownload(modelId: String) = deps.downloadManager.cancel(modelId)

    fun retryDownload(spec: ModelSpec) = deps.downloadManager.retry(spec)

    fun dismissDownloadError(modelId: String) = deps.downloadManager.dismissError(modelId)

    fun verifyModel(spec: ModelSpec) = deps.downloadManager.verifyInstalled(spec)

    fun deleteModel(spec: ModelSpec) {
        deps.downloadManager.delete(spec)
        if (deps.settingsStore.activeModelId.value == spec.id) deps.settingsStore.setActiveModelId(null)
        if (deps.modelManager.loadedModelPath() == deps.modelStore.fileFor(spec.fileName).absolutePath) {
            deps.modelManager.requestUnload()
        }
        refreshDashboard()
    }

    fun deleteImportedModel(model: ImportedModel) {
        deps.modelStore.deleteImportedModel(model.id)
        if (deps.settingsStore.activeModelId.value == model.id) deps.settingsStore.setActiveModelId(null)
        if (deps.modelManager.loadedModelPath() == deps.modelStore.fileFor(model.fileName).absolutePath) {
            deps.modelManager.requestUnload()
        }
        refreshDashboard()
    }

    fun selectModel(modelId: String) {
        deps.settingsStore.setActiveModelId(modelId)
        if (deps.modelManager.loadedModelPath() != deps.activeModelPath()) {
            deps.modelManager.requestUnload()
        }
        refreshDashboard()
    }

    fun unloadModel() {
        deps.modelManager.requestUnload()
        refreshDashboard()
    }

    /** Starts the one-shot readiness test against the currently active model. */
    fun runReadinessTest() {
        if (_readiness.value.running) return
        val path = deps.activeModelPath()
        if (path == null) {
            _readiness.value = ReadinessUiState(false, ReadinessTestResult(false, "No model is installed. Download or import one first.", 0L))
            return
        }
        _readiness.value = ReadinessUiState(running = true, result = null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { deps.modelManager.runReadinessTest(path) }
                    .getOrElse { ReadinessTestResult(false, "Readiness test failed: ${it.javaClass.simpleName}", 0L) }
            }
            _readiness.value = ReadinessUiState(running = false, result = result)
            deps.diagnostics.record(
                if (result.success) com.ahuman.assistant.diagnostics.DiagnosticEvent.MODEL_READINESS_TEST_PASSED
                else com.ahuman.assistant.diagnostics.DiagnosticEvent.MODEL_READINESS_TEST_FAILED,
                if (result.success) "ok" else "failed",
            )
            refreshDashboard()
        }
    }

    fun clearReadiness() {
        _readiness.value = ReadinessUiState()
    }

    fun clearModelNotice() {
        _modelNotice.value = null
    }

    /** Imports a user-picked GGUF file through the system file picker. */
    fun importGguf(fileName: String, sizeBytes: Long?, openStream: () -> InputStream?) {
        _modelNotice.value = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val stream = openStream()
                if (stream == null) {
                    ImportResult.Failure("cannot_open_file")
                } else {
                    deps.modelStore.importFromStream(
                        displayName = fileName.substringBeforeLast('.').ifBlank { "Imported GGUF" },
                        input = stream,
                        expectedSize = sizeBytes,
                        onProgress = { },
                        isCancelled = { false },
                    )
                }
            }
            when (result) {
                is ImportResult.Success -> {
                    deps.settingsStore.setActiveModelId(result.model.id)
                    _modelNotice.value = "Imported \"${result.model.displayName}\". It is now the active model."
                    refreshDashboard()
                }
                is ImportResult.Failure -> {
                    _modelNotice.value = "Import failed (${result.code})."
                }
                ImportResult.Cancelled -> {
                    _modelNotice.value = "Import cancelled."
                }
            }
        }
    }

    // ---- Review / suggestions -----------------------------------------------

    fun updateReviewDraft(sessionId: String, text: String) {
        _reviewDrafts.value = _reviewDrafts.value + (sessionId to text)
    }

    fun discardReviewDraft(sessionId: String) {
        _reviewDrafts.value = _reviewDrafts.value - sessionId
    }

    fun clearReviewNotice() {
        _reviewNotice.value = null
    }

    /** Edits are typed in the review screen and sent through the same verified path. */
    fun sendEditedSuggestion(sessionId: String) {
        val draft = _reviewDrafts.value[sessionId] ?: return
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { deps.coordinator.submitEditedSuggestion(sessionId, draft) }
            _reviewDrafts.value = _reviewDrafts.value - sessionId
            _reviewNotice.value = when (outcome) {
                DispatchOutcome.ACCEPTED_UNVERIFIED -> "Edited reply sent — Android accepted the request. Check WhatsApp to confirm delivery."
                DispatchOutcome.EMPTY -> "Reply was empty — nothing sent."
                DispatchOutcome.FAILED -> "Reply could not be forwarded. Nothing was sent."
                DispatchOutcome.SESSION_EXPIRED -> "This reply session has expired or the suggestion is stale. Nothing was sent."
            }
        }
    }

    /** Sends the unmodified suggestion from the in-app review screen. */
    fun sendSuggestionFromReview(sessionId: String) {
        viewModelScope.launch {
            val claimed = deps.sessionStore.consume(sessionId)
            if (claimed !is com.ahuman.assistant.session.ConsumeResult.Ready) {
                deps.coordinator.reportStaleOrDuplicate(sessionId)
                _reviewNotice.value = "This reply session has expired. Nothing was sent."
                return@launch
            }
            withContext(Dispatchers.IO) { deps.coordinator.onSendSuggestionTapped(claimed.session, generationIdFor(sessionId)) }
            _reviewNotice.value = when (deps.coordinator.lastDispatchOutcome.value) {
                DispatchOutcome.ACCEPTED_UNVERIFIED -> "Suggestion sent — Android accepted the request. Check WhatsApp to confirm delivery."
                else -> "Suggestion could not be sent. Nothing was sent."
            }
        }
    }

    fun regenerateSuggestion(sessionId: String) {
        viewModelScope.launch { deps.coordinator.onRegenerateRequested(sessionId) }
    }

    fun rejectSuggestion(sessionId: String) {
        viewModelScope.launch {
            deps.coordinator.rejectSuggestion(sessionId, LearningSuggestionOutcome.REJECTED)
            _reviewDrafts.value = _reviewDrafts.value - sessionId
            _reviewNotice.value = "Suggestion rejected. AHuman learns from your feedback."
        }
    }

    fun pauseLearningForExchange(sessionId: String) {
        viewModelScope.launch {
            deps.coordinator.onPauseContact(sessionId)
            _reviewNotice.value = "Learning paused for this contact."
        }
    }

    private fun generationIdFor(sessionId: String): Long =
        deps.contextStore.get(sessionId)?.readySuggestion?.generationId ?: 0L

    private fun clearReviewDraftsForContact(contactId: String) {
        val ids = deps.contextStore.exchanges.value.values.filter { it.contactId == contactId }.map { it.sessionId }.toSet()
        if (ids.isEmpty()) return
        _reviewDrafts.value = _reviewDrafts.value - ids
    }

    // ---- Chat import (Phase 9) ----------------------------------------------

    fun beginImport(fileName: String, content: String) {
        importCancelled = false
        importJob?.cancel()
        val senders = WhatsAppChatParser.distinctSenders(content)
        _importState.value = ImportSessionState(fileName = fileName, senders = senders)
        pendingImportContent = content
    }

    private var pendingImportContent: String? = null

    fun confirmImportUser(sender: String?) {
        val content = pendingImportContent ?: return
        val result = WhatsAppChatParser.parse(content, if (sender.isNullOrBlank()) emptySet() else setOf(sender))
        val preview = deps.chatImportProcessor.previewStats(result)
        _importState.value = _importState.value.copy(
            confirmUser = sender,
            preview = preview,
            parsed = result,
            error = if (result.pairs.isEmpty()) "No usable (incoming → your reply) pairs were found. Check that you selected the right sender name." else null,
        )
    }

    fun setImportContact(contactId: String?) {
        _importState.value = _importState.value.copy(contactId = contactId)
    }

    fun applyImport() {
        val state = _importState.value
        val parsed = state.parsed ?: return
        val contactId = state.contactId ?: return
        if (state.applying) return
        importCancelled = false
        _importState.value = state.copy(applying = true, progress = 0, total = parsed.pairs.size, error = null)
        deps.diagnostics.record(com.ahuman.assistant.diagnostics.DiagnosticEvent.CHAT_IMPORT_STARTED, "pairs_${parsed.pairs.size}")
        importJob = viewModelScope.launch {
            val applied = withContext(Dispatchers.IO) {
                deps.chatImportProcessor.apply(
                    contactId = contactId,
                    result = parsed,
                    isCancelled = { importCancelled },
                    onProgress = { done, total ->
                        _importState.value = _importState.value.copy(progress = done, total = total)
                    },
                )
            }
            pendingImportContent = null
            deps.diagnostics.record(
                if (importCancelled) com.ahuman.assistant.diagnostics.DiagnosticEvent.CHAT_IMPORT_CANCELLED
                else com.ahuman.assistant.diagnostics.DiagnosticEvent.CHAT_IMPORT_COMPLETED,
                "examples_${applied.examplesApplied}",
            ) { it.copy(chatImportExamples = it.chatImportExamples + applied.examplesApplied, chatImportSensitiveSkipped = it.chatImportSensitiveSkipped + applied.sensitiveSkipped) }
            _importState.value = _importState.value.copy(applying = false, applied = applied.examplesApplied, parsed = null)
        }
    }

    fun cancelImport() {
        importCancelled = true
        importJob?.cancel()
        _importState.value = _importState.value.copy(applying = false, error = "Import cancelled. Nothing was learned.")
    }

    fun resetImport() {
        importCancelled = true
        importJob?.cancel()
        pendingImportContent = null
        _importState.value = ImportSessionState()
    }

    /** Clears all learned data for the chosen contact after an import. */
    fun resetLearningAfterImport(contactId: String) {
        resetContactLearning(contactId)
        _importState.value = ImportSessionState()
    }

    /** Helper for the contact profile screen: summary of learned progress. */
    fun summaryFor(profile: LearningProfile, nowMs: Long = System.currentTimeMillis()): LearningSummary =
        ConfidenceEngine.summarize(profile, nowMs, deps.settingsStore.readinessTargetPercent.value)

    /** Helper for the knowledge screen preview: how a sample question would be answered. */
    fun previewGroundedReply(question: String, language: String, contactId: String): GroundedReplyEngineResult =
        when (val r = GroundedReplyEngine.respond(question, language, contactId, deps.learningRepository.activeFacts(System.currentTimeMillis()), System.currentTimeMillis())) {
            is com.ahuman.assistant.knowledge.GroundedResult.Suggestion -> GroundedReplyEngineResult.Suggestion(r.text, r.source)
            is com.ahuman.assistant.knowledge.GroundedResult.NeedsUserInput -> GroundedReplyEngineResult.NeedsInput(r.reason)
            com.ahuman.assistant.knowledge.GroundedResult.NotApplicable -> GroundedReplyEngineResult.NotPersonal
        }

    fun factsForContact(contactId: String): List<PersonalFact> =
        deps.learningRepository.factsFor(contactId, System.currentTimeMillis())

    fun isModelSpecInstalled(spec: ModelSpec): Boolean = deps.modelStore.isCatalogModelInstalled(spec)

    fun catalogModels(): List<ModelSpec> = ModelCatalog.models

    fun downloadStatus(modelId: String): DownloadStatus = deps.downloadManager.status(modelId)

    fun modelFileSize(imported: ImportedModel): Long = deps.modelStore.fileFor(imported.fileName).length()

    fun verifyImported(model: ImportedModel) {
        deps.downloadManager.verifyImported(model) { ok ->
            viewModelScope.launch { _modelNotice.value = if (ok) "Integrity check passed for \"${model.displayName}\"." else "Integrity check failed — the file was modified." }
        }
    }
}

sealed interface GroundedReplyEngineResult {
    data class Suggestion(val text: String, val source: SuggestionSource) : GroundedReplyEngineResult
    data class NeedsInput(val reason: String) : GroundedReplyEngineResult
    data object NotPersonal : GroundedReplyEngineResult
}
