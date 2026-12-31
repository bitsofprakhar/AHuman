package com.ahuman.assistant.ai.model

/**
 * Thin JNI bridge to the bundled llama.cpp CPU runtime.
 *
 * All methods are blocking; callers must run them on a background thread.
 * Prompts and outputs are exchanged as UTF-8 byte arrays so Devanagari and
 * emoji survive the JNI boundary intact.
 */
object NativeLlama {

    @Volatile
    private var libraryLoaded: Boolean? = null

    fun isAvailable(): Boolean {
        val cached = libraryLoaded
        if (cached != null) return cached
        synchronized(this) {
            val loaded = libraryLoaded ?: runCatching {
                System.loadLibrary("ahuman_llm")
                nativeInit()
                true
            }.getOrDefault(false)
            libraryLoaded = loaded
            return loaded
        }
    }

    /** Returns an opaque handle, or 0 when loading failed. */
    external fun nativeLoadModel(path: String, nCtx: Int, nThreads: Int): Long

    /** Returns generated UTF-8 bytes; empty on error or cancellation. */
    external fun nativeGenerate(
        handle: Long,
        systemPromptUtf8: ByteArray,
        userPromptUtf8: ByteArray,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        seed: Int,
    ): ByteArray

    external fun nativeCancel(handle: Long)

    external fun nativeLastError(handle: Long): ByteArray

    external fun nativeModelInfo(handle: Long): ByteArray

    external fun nativeFree(handle: Long)

    private external fun nativeInit(): Boolean
}
