package com.ahuman.assistant.ai.model

/**
 * Curated catalogue of supported on-device Small Language Models.
 *
 * All downloadable models are GGUF files published by their upstream authors
 * under open licences that permit redistribution (Qwen2.5: Apache-2.0).
 * Models that require accepting an upstream licence (e.g. Gemma) are NOT
 * downloaded by AHuman; the user downloads them from the official page and
 * imports the GGUF file manually through the system file picker.
 */
data class ModelSpec(
    val id: String,
    val displayName: String,
    val description: String,
    /** File name inside filesDir/models. */
    val fileName: String,
    /** Direct HTTPS download URL, or null when manual import is required. */
    val downloadUrl: String?,
    /** Expected exact size in bytes (0 when only known after import). */
    val sizeBytes: Long,
    /** Expected SHA-256 (lowercase hex) of the complete file; empty for manual imports. */
    val sha256: String,
    val licenseName: String,
    val licenseUrl: String,
    val approxRamMb: Int,
    val contextTokens: Int,
    val recommended: Boolean = false,
    val requiresManualImport: Boolean = false,
    /** Official page where a licence-gated model can be obtained by the user. */
    val officialPageUrl: String? = null,
    val notes: String = "",
)

object ModelCatalog {
    const val QWEN_05B_ID = "qwen2.5-0.5b-instruct-q4_k_m"
    const val QWEN_15B_ID = "qwen2.5-1.5b-instruct-q4_k_m"
    const val GEMMA_3_1B_ID = "gemma-3-1b-it-import"

    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = QWEN_05B_ID,
            displayName = "Qwen2.5 0.5B Instruct (Q4_K_M)",
            description = "Small, fast multilingual model. Recommended for Samsung Galaxy F56: low memory use and quick replies in English, Hindi and Hinglish.",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491_400_032L,
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            licenseName = "Apache-2.0",
            licenseUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/blob/main/LICENSE",
            approxRamMb = 750,
            contextTokens = 2048,
            recommended = true,
            notes = "Supports English, Hindi (Devanagari) and romanised Hindi/Hinglish. Runs on CPU only.",
        ),
        ModelSpec(
            id = QWEN_15B_ID,
            displayName = "Qwen2.5 1.5B Instruct (Q4_K_M)",
            description = "Larger, more capable model with better instruction following and multilingual quality. Needs roughly 1.5 GB of RAM while loaded.",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sizeBytes = 1_117_320_736L,
            sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            licenseName = "Apache-2.0",
            licenseUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/blob/main/LICENSE",
            approxRamMb = 1500,
            contextTokens = 2048,
            notes = "Slower than 0.5B on CPU. Use if you want higher quality and have RAM to spare.",
        ),
        ModelSpec(
            id = GEMMA_3_1B_ID,
            displayName = "Gemma 3 1B IT (manual import)",
            description = "Google's Gemma 3 1B instruction-tuned model. Distribution requires accepting Google's Gemma Terms of Use on Hugging Face, so AHuman does not download it for you.",
            fileName = "",
            downloadUrl = null,
            sizeBytes = 0L,
            sha256 = "",
            licenseName = "Gemma Terms of Use",
            licenseUrl = "https://ai.google.dev/gemma/terms",
            approxRamMb = 1100,
            contextTokens = 2048,
            requiresManualImport = true,
            officialPageUrl = "https://huggingface.co/google/gemma-3-1b-it-qat-q4_0-gguf",
            notes = "Download a Q4 GGUF file from the official page after accepting the licence, then use \"Import GGUF\" below. AHuman never uploads your file anywhere.",
        ),
    )

    fun byId(id: String?): ModelSpec? = models.firstOrNull { it.id == id }
}
