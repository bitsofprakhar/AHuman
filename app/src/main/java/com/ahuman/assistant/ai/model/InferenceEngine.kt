package com.ahuman.assistant.ai.model

/** One on-device generation request. Prompts live in memory only. */
data class GenerationRequest(
    val requestId: Long,
    val modelPath: String,
    val systemPrompt: String,
    val userPrompt: String,
    val maxTokens: Int = 80,
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val seed: Int = 0,
    val timeoutMs: Long = 20_000L,
    val nCtx: Int = 2048,
    val nThreads: Int = 4,
)

enum class GenerationFailure {
    CANCELLED,
    TIMEOUT,
    MODEL_LOAD_FAILED,
    MODEL_UNAVAILABLE,
    PROMPT_TOO_LONG,
    GENERATION_FAILED,
}

sealed interface GenerationOutcome {
    data class Success(val text: String, val latencyMs: Long) : GenerationOutcome
    data class Failure(val reason: GenerationFailure, val latencyMs: Long = 0L) : GenerationOutcome
}

/**
 * Replaceable inference backend. Production uses [LlamaInferenceEngine]
 * (llama.cpp via JNI, CPU only). Tests inject a deterministic fake.
 */
interface InferenceEngine {
    /** True when the native runtime is present and loadable on this device. */
    fun isRuntimeAvailable(): Boolean

    fun isLoaded(): Boolean

    fun loadedModelPath(): String?

    /** Loads [path] into memory. Returns false on failure. Blocking. */
    fun loadModel(path: String, nCtx: Int, nThreads: Int): Boolean

    /** Releases model and context memory. Blocking. */
    fun unloadModel()

    /** Runs a blocking generation on the current thread. */
    fun generate(request: GenerationRequest): GenerationOutcome

    /** Requests cooperative cancellation of an in-flight generation (thread-safe). */
    fun cancelGeneration()
}
