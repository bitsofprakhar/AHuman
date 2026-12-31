package com.ahuman.assistant.ai

import com.ahuman.assistant.knowledge.GroundedReplyEngine
import com.ahuman.assistant.knowledge.GroundedResult
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConversationIntent
import com.ahuman.assistant.learning.LearningProfile
import com.ahuman.assistant.ai.model.GenerationFailure
import com.ahuman.assistant.ai.model.GenerationOutcome
import com.ahuman.assistant.ai.model.GenerationRequest
import com.ahuman.assistant.ai.model.ModelManager
import java.util.concurrent.atomic.AtomicLong

/** What the orchestrator produced for one incoming message. All raw text stays in memory. */
sealed interface SuggestionOutcome {
    data class Ready(
        val text: String,
        val source: SuggestionSource,
        val generationId: Long,
        val latencyMs: Long,
        val needsUserInputReason: String? = null,
        val factIds: List<String> = emptyList(),
    ) : SuggestionOutcome

    data class Unavailable(
        val reason: SuggestionUnavailableReason,
        val needsUserInputReason: String? = null,
    ) : SuggestionOutcome

    data object Skipped : SuggestionOutcome
}

/**
 * Coordinates grounded personal-knowledge replies, the on-device language
 * model, and deterministic fallbacks. It never fabricates AI output: when the
 * model is missing or fails, the result is an explicit [SuggestionOutcome.Unavailable].
 */
class SuggestionOrchestrator(
    private val modelManager: ModelManager,
    private val modelPathProvider: () -> String?,
    private val factsProvider: () -> List<PersonalFact>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val seedSource: () -> Int = { (System.nanoTime() and 0x7FFFFFFF).toInt() },
) {
    private val generationIds = AtomicLong(0L)

    fun nextGenerationId(): Long = generationIds.incrementAndGet()

    /**
     * @param mode contact's operating mode. MANUAL_LEARNING produces a private
     *   draft used only for shadow evaluation; it is never shown.
     * @param maxTokens generation cap from settings.
     * @param temperature sampling temperature from settings.
     * @param timeoutMs generation timeout.
     */
    suspend fun suggest(
        incomingText: String,
        contactId: String,
        profile: LearningProfile,
        language: String,
        intent: ConversationIntent,
        mode: ContactMode,
        generationId: Long,
        maxTokens: Int,
        temperature: Float,
        timeoutMs: Long,
        variant: Int = 0,
        recentHistory: List<String>? = null,
    ): SuggestionOutcome {
        val now = clock()
        val facts = factsProvider()

        // 1. Sensitive messages are never sent to a model and never answered.
        if (SensitiveContentFilter.isSensitive(incomingText)) {
            return SuggestionOutcome.Unavailable(SuggestionUnavailableReason.SENSITIVE_MESSAGE)
        }

        // 2. Personal-knowledge questions are grounded deterministically first.
        val grounded = GroundedReplyEngine.respond(incomingText, language, contactId, facts, now)
        when (grounded) {
            is GroundedResult.Suggestion -> {
                return SuggestionOutcome.Ready(
                    text = grounded.text,
                    source = grounded.source,
                    generationId = generationId,
                    latencyMs = 0L,
                    factIds = grounded.factIds,
                )
            }
            is GroundedResult.NeedsUserInput -> {
                return SuggestionOutcome.Unavailable(
                    reason = SuggestionUnavailableReason.NEEDS_USER_INPUT,
                    needsUserInputReason = grounded.reason,
                )
            }
            GroundedResult.NotApplicable -> Unit
        }

        // 3. Model path must exist and be loadable.
        val path = modelPathProvider()
        if (path.isNullOrBlank()) {
            return SuggestionOutcome.Unavailable(SuggestionUnavailableReason.MODEL_NOT_INSTALLED)
        }
        if (!modelManager.isRuntimeAvailable()) {
            return SuggestionOutcome.Unavailable(SuggestionUnavailableReason.MODEL_UNAVAILABLE)
        }
        if (!modelManager.ensureLoaded(path)) {
            return SuggestionOutcome.Unavailable(SuggestionUnavailableReason.MODEL_UNAVAILABLE)
        }

        // 4. Build the prompt: learned style + visible personal facts + current message.
        val knowledgeContext = GroundedReplyEngine.buildKnowledgeContext(facts, contactId, now)
        val prompt = PromptBuilder.build(
            incomingText = incomingText,
            profile = profile,
            language = language,
            knowledgeContext = knowledgeContext,
            mode = mode,
            variant = variant,
            historyText = recentHistory?.joinToString("\n").takeIf { !it.isNullOrBlank() },
        )
        val request = GenerationRequest(
            requestId = generationId,
            modelPath = path,
            systemPrompt = prompt.systemPrompt,
            userPrompt = prompt.userPrompt,
            maxTokens = maxTokens,
            temperature = temperature,
            topP = 0.9f,
            seed = seedSource(),
            timeoutMs = timeoutMs,
            nCtx = 2048,
            nThreads = ModelManager.defaultThreads(),
        )

        // 5. Generate with timeout + cancellation inside ModelManager.
        val start = clock()
        val outcome = modelManager.generate(request)
        val latency = clock() - start
        return when (outcome) {
            is GenerationOutcome.Success -> {
                val cleaned = PromptBuilder.cleanOutput(outcome.text)
                if (cleaned.isNullOrBlank()) {
                    SuggestionOutcome.Unavailable(SuggestionUnavailableReason.GENERATION_FAILED)
                } else {
                    SuggestionOutcome.Ready(
                        text = cleaned,
                        source = SuggestionSource.MODEL,
                        generationId = generationId,
                        latencyMs = latency,
                    )
                }
            }
            is GenerationOutcome.Failure -> SuggestionOutcome.Unavailable(
                when (outcome.reason) {
                    GenerationFailure.CANCELLED -> SuggestionUnavailableReason.CANCELLED
                    GenerationFailure.TIMEOUT -> SuggestionUnavailableReason.TIMEOUT
                    GenerationFailure.PROMPT_TOO_LONG -> SuggestionUnavailableReason.PROMPT_TOO_LONG
                    GenerationFailure.MODEL_LOAD_FAILED, GenerationFailure.MODEL_UNAVAILABLE ->
                        SuggestionUnavailableReason.MODEL_UNAVAILABLE
                    GenerationFailure.GENERATION_FAILED -> SuggestionUnavailableReason.GENERATION_FAILED
                },
            )
        }
    }
}
