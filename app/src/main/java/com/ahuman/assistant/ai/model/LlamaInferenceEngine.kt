package com.ahuman.assistant.ai.model

import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * llama.cpp-backed CPU inference engine. One model is kept loaded at a time.
 * Loading, generation and unloading are serialised; cancellation is lock-free
 * so it can interrupt an in-flight generation from another thread.
 */
class LlamaInferenceEngine(
    private val native: NativeLlama = NativeLlama,
    private val clock: () -> Long = System::currentTimeMillis,
) : InferenceEngine {

    private val lock = ReentrantLock()
    @Volatile
    private var handle: Long = 0L
    @Volatile
    private var loadedPath: String? = null
    @Volatile
    private var runtimeChecked: Boolean = false
    @Volatile
    private var runtimeAvailable: Boolean = false

    override fun isRuntimeAvailable(): Boolean {
        if (runtimeChecked) return runtimeAvailable
        synchronized(this) {
            if (!runtimeChecked) {
                runtimeAvailable = runCatching { native.isAvailable() }.getOrDefault(false)
                runtimeChecked = true
            }
        }
        return runtimeAvailable
    }

    override fun isLoaded(): Boolean = handle != 0L

    override fun loadedModelPath(): String? = loadedPath

    override fun loadModel(path: String, nCtx: Int, nThreads: Int): Boolean = lock.withLock {
        if (handle != 0L && loadedPath == path) return true
        if (handle != 0L) unloadLocked()
        if (!isRuntimeAvailable()) return false
        if (!File(path).isFile) return false
        val h = runCatching { native.nativeLoadModel(path, nCtx, nThreads.coerceIn(1, 8)) }.getOrDefault(0L)
        if (h == 0L) return false
        handle = h
        loadedPath = path
        true
    }

    override fun unloadModel() {
        lock.withLock { unloadLocked() }
    }

    private fun unloadLocked() {
        val h = handle
        handle = 0L
        loadedPath = null
        if (h != 0L) runCatching { native.nativeFree(h) }
    }

    override fun generate(request: GenerationRequest): GenerationOutcome {
        val start = clock()
        val h = handle
        if (h == 0L) return GenerationOutcome.Failure(GenerationFailure.MODEL_UNAVAILABLE)
        val raw = runCatching {
            native.nativeGenerate(
                h,
                request.systemPrompt.toByteArray(Charsets.UTF_8),
                request.userPrompt.toByteArray(Charsets.UTF_8),
                request.maxTokens,
                request.temperature,
                request.topP,
                request.seed,
            )
        }.getOrNull() ?: return GenerationOutcome.Failure(GenerationFailure.GENERATION_FAILED, clock() - start)
        val text = String(raw, Charsets.UTF_8)
        val latency = clock() - start
        if (text.isBlank()) {
            val err = runCatching { String(native.nativeLastError(h), Charsets.UTF_8) }.getOrDefault("")
            val reason = when {
                err == "cancelled" -> GenerationFailure.CANCELLED
                err == "prompt_too_long" -> GenerationFailure.PROMPT_TOO_LONG
                else -> GenerationFailure.GENERATION_FAILED
            }
            return GenerationOutcome.Failure(reason, latency)
        }
        return GenerationOutcome.Success(text, latency)
    }

    override fun cancelGeneration() {
        val h = handle
        if (h != 0L) runCatching { native.nativeCancel(h) }
    }
}
