package com.ahuman.assistant.ai.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class ModelState { LOADING, LOADED, UNLOADED, FAILED }

data class ModelRuntimeStatus(
    val state: ModelState = ModelState.UNLOADED,
    val modelPath: String? = null,
    val modelSizeBytes: Long = 0L,
    val lastLoadMs: Long = 0L,
    val lastError: String? = null,
    val activeGeneration: Boolean = false,
    val generationCount: Int = 0,
)

/**
 * Single-flight inference manager. Guarantees:
 *  - at most one model is resident and at most one generation runs at a time;
 *  - a newer request supersedes (cancels) a running or queued older request,
 *    so stale suggestions can never be delivered;
 *  - strict timeouts and cooperative cancellation;
 *  - the model is unloaded after a period of inactivity to free RAM.
 */
class ModelManager(
    engine: InferenceEngine,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onEvent: (event: String, detail: String?) -> Unit = { _, _ -> },
) {
    private val _status = MutableStateFlow(ModelRuntimeStatus())
    val status: StateFlow<ModelRuntimeStatus> = _status.asStateFlow()

    private val requestSeq = AtomicLong(0L)
    private val busy = AtomicBoolean(false)
    private val completedCount = AtomicInteger(0)

    @Volatile
    private var activeRequestId: Long = -1L
    @Volatile
    private var currentJob: Job? = null
    private var idleJob: Job? = null
    @Volatile
    private var idleUnloadMs: Long = 5 * 60_000L
    @Volatile
    private var lastActivityAt: Long = 0L
    @Volatile
    private var engineRef: InferenceEngine = engine

    fun isRuntimeAvailable(): Boolean = engineRef.isRuntimeAvailable()

    fun isLoaded(): Boolean = engineRef.isLoaded() && _status.value.state == ModelState.LOADED

    fun loadedModelPath(): String? = engineRef.loadedModelPath()

    /** Whether the model file is currently loadable at [path]. */
    fun setIdleUnloadPolicy(idleMs: Long) {
        idleUnloadMs = idleMs.coerceAtLeast(15_000L)
        rescheduleIdleUnload()
    }
    fun isLoadable(path: String?): Boolean = !path.isNullOrBlank() && File(path).isFile && engineRef.isRuntimeAvailable()

    /** Ensures [path] is resident. Loads on a background dispatcher. */
    suspend fun ensureLoaded(path: String, nCtx: Int = 2048, nThreads: Int = defaultThreads()): Boolean {
        if (engineRef.isLoaded() && engineRef.loadedModelPath() == path) {
            lastActivityAt = clock()
            return true
        }
        if (!File(path).isFile || !engineRef.isRuntimeAvailable()) {
            _status.value = _status.value.copy(
                state = ModelState.FAILED,
                modelPath = path,
                lastError = if (!engineRef.isRuntimeAvailable()) "runtime_unavailable" else "model_file_missing",
            )
            return false
        }
        _status.value = _status.value.copy(state = ModelState.LOADING, modelPath = path, lastError = null)
        val start = clock()
        val ok = engineRef.loadModel(path, nCtx, nThreads)
        val elapsed = clock() - start
        _status.value = if (ok) {
            _status.value.copy(
                state = ModelState.LOADED,
                modelPath = path,
                modelSizeBytes = File(path).length(),
                lastLoadMs = elapsed,
                lastError = null,
            )
        } else {
            _status.value.copy(state = ModelState.FAILED, lastError = "model_load_failed")
        }
        if (ok) {
            lastActivityAt = clock()
            onEvent("MODEL_LOADED", elapsed.toString())
            rescheduleIdleUnload()
        } else {
            onEvent("MODEL_LOAD_FAILED", null)
        }
        return ok
    }

    fun requestUnload() {
        idleJob?.cancel()
        idleJob = null
        unloadInternal("manual")
    }

    private fun unloadInternal(reason: String) {
        if (!engineRef.isLoaded() && _status.value.state == ModelState.UNLOADED) return
        runCatching { engineRef.unloadModel() }
        _status.value = ModelState.UNLOADED.let {
            ModelRuntimeStatus(
                state = it,
                generationCount = completedCount.get(),
            )
        }
        onEvent("MODEL_UNLOADED", reason)
    }

    private fun rescheduleIdleUnload() {
        idleJob?.cancel()
        val idle = idleUnloadMs
        idleJob = scope.launch {
            while (isActive) {
                val remaining = idle - (clock() - lastActivityAt)
                if (remaining <= 0L) {
                    if (!busy.get()) {
                        unloadInternal("idle")
                        break
                    }
                }
                delay(remaining.coerceIn(1_000L, 30_000L))
            }
        }
    }

    /**
     * Runs one generation. If another generation is running or queued, the
     * older one is cancelled and its caller receives [GenerationFailure.CANCELLED].
     * The result of a superseded request is never delivered as success (stale guard).
     */
    suspend fun generate(request: GenerationRequest): GenerationOutcome {
        val myId = requestSeq.incrementAndGet()
        val previousId = activeRequestId
        activeRequestId = myId
        currentJob?.cancel()
        if (previousId != -1L && previousId != myId) {
            engineRef.cancelGeneration()
            onEvent("GENERATION_SUPERSEDED", null)
        }

        if (busy.get()) {
            // Wait briefly for the previous single-flight to release the native lock.
            var waited = 0
            while (busy.get() && waited < 2_000) {
                delay(25)
                waited += 25
            }
            if (busy.get()) return GenerationOutcome.Failure(GenerationFailure.GENERATION_FAILED)
        }
        if (activeRequestId != myId) return GenerationOutcome.Failure(GenerationFailure.CANCELLED)
        if (!engineRef.isLoaded()) return GenerationOutcome.Failure(GenerationFailure.MODEL_UNAVAILABLE)

        busy.set(true)
        _status.value = _status.value.copy(activeGeneration = true)
        lastActivityAt = clock()
        val cancelled = AtomicBoolean(false)
        val deferred = CompletableDeferred<GenerationOutcome>()

        val job = scope.launch {
            try {
                if (cancelled.get()) {
                    deferred.complete(GenerationOutcome.Failure(GenerationFailure.CANCELLED))
                    return@launch
                }
                val outcome = engineRef.generate(request)
                if (cancelled.get() || activeRequestId != myId) {
                    deferred.complete(GenerationOutcome.Failure(GenerationFailure.CANCELLED))
                } else {
                    deferred.complete(outcome)
                }
            } catch (_: Throwable) {
                deferred.complete(GenerationOutcome.Failure(GenerationFailure.GENERATION_FAILED))
            } finally {
                busy.set(false)
                lastActivityAt = clock()
                val count = completedCount.incrementAndGet()
                _status.value = _status.value.copy(activeGeneration = false, generationCount = count)
            }
        }
        currentJob = job

        val timeout = request.timeoutMs.coerceAtLeast(1_000L)
        val outcome = withTimeoutOrNull(timeout) { deferred.await() } ?: run {
            cancelled.set(true)
            engineRef.cancelGeneration()
            job.cancel()
            GenerationOutcome.Failure(GenerationFailure.TIMEOUT, timeout)
        }
        lastActivityAt = clock()
        return outcome
    }

    /** Cancels whatever is running and marks it stale. */
    fun cancelActive() {
        activeRequestId = -1L
        currentJob?.cancel()
        engineRef.cancelGeneration()
    }

    /** One-shot readiness test: loads the model when needed and checks the runtime. */
    suspend fun runReadinessTest(path: String, timeoutMs: Long = 45_000L): ReadinessTestResult {
        if (!engineRef.isRuntimeAvailable()) {
            return ReadinessTestResult(false, "Native runtime could not be loaded on this device.", 0L)
        }
        if (!File(path).isFile) {
            return ReadinessTestResult(false, "Model file not found.", 0L)
        }
        val start = clock()
        val loaded = ensureLoaded(path, nThreads = defaultThreads())
        if (!loaded) return ReadinessTestResult(false, "The model file could not be loaded. It may be corrupt or incompatible.", clock() - start)
        val outcome = generate(
            GenerationRequest(
                requestId = 0L,
                modelPath = path,
                systemPrompt = "You reply to a short message with one short, natural sentence.",
                userPrompt = "Message from a friend: Namaste! Kaise ho?\nWrite a short, natural reply.",
                maxTokens = 24,
                temperature = 0.3f,
                topP = 0.9f,
                seed = 42,
                timeoutMs = timeoutMs,
            ),
        )
        val elapsed = clock() - start
        return when (outcome) {
            is GenerationOutcome.Success -> {
                if (outcome.text.isBlank()) {
                    ReadinessTestResult(false, "The model loaded but returned no text.", elapsed)
                } else {
                    ReadinessTestResult(true, "Model loaded and generated a reply in ${elapsed} ms.", elapsed)
                }
            }
            is GenerationOutcome.Failure -> ReadinessTestResult(false, "Generation failed (${outcome.reason.name.lowercase()}).", elapsed)
        }
    }

    fun shutdown() {
        idleJob?.cancel()
        currentJob?.cancel()
        engineRef.cancelGeneration()
        runCatching { engineRef.unloadModel() }
        _status.value = ModelRuntimeStatus()
    }

    companion object {
        fun defaultThreads(): Int {
            val cores = Runtime.getRuntime().availableProcessors()
            return (cores - 1).coerceIn(2, 4)
        }
    }
}

data class ReadinessTestResult(
    val success: Boolean,
    val message: String,
    val elapsedMs: Long,
)
