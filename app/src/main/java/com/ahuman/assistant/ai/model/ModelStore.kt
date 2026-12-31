package com.ahuman.assistant.ai.model

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** A GGUF file imported manually by the user (e.g. a licence-gated model). */
data class ImportedModel(
    val id: String,
    val fileName: String,
    val displayName: String,
    val sizeBytes: Long,
    val sha256: String,
    val importedAtMs: Long,
)

sealed interface ImportResult {
    data class Success(val model: ImportedModel) : ImportResult
    data class Failure(val code: String) : ImportResult
    data object Cancelled : ImportResult
}

/**
 * Owns the on-device model files under filesDir/models. Model files are
 * non-sensitive binary weights; the manifest stores only file metadata.
 * AHuman never stores any prompt, message or reply here.
 */
class ModelStore(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dir: File = File(context.filesDir, MODELS_DIR).apply { mkdirs() }
    private val manifestFile: File = File(dir, MANIFEST_NAME)

    private val _imported = MutableStateFlow<List<ImportedModel>>(emptyList())
    val importedModels: StateFlow<List<ImportedModel>> = _imported.asStateFlow()

    init {
        _imported.value = loadManifest()
    }

    fun directory(): File = dir

    fun fileFor(fileName: String): File = File(dir, fileName)

    fun partFileFor(fileName: String): File = File(dir, "$fileName.part")

    fun isCatalogModelInstalled(spec: ModelSpec): Boolean {
        if (spec.fileName.isBlank() || spec.sizeBytes <= 0L) return false
        val f = fileFor(spec.fileName)
        return f.isFile && f.length() == spec.sizeBytes
    }

    fun isFileInstalled(fileName: String, expectedSize: Long? = null): Boolean {
        val f = fileFor(fileName)
        if (!f.isFile || f.length() <= 0L) return false
        return expectedSize == null || f.length() == expectedSize
    }

    fun downloadedBytes(fileName: String): Long {
        if (fileName.isBlank()) return 0L
        val finalFile = fileFor(fileName)
        if (finalFile.isFile) return finalFile.length()
        val part = partFileFor(fileName)
        return if (part.isFile) part.length() else 0L
    }

    fun freeBytes(): Long = try {
        dir.mkdirs()
        dir.usableSpace
    } catch (_: Throwable) {
        0L
    }

    fun hasSpaceFor(requiredBytes: Long): Boolean =
        requiredBytes <= 0L || freeBytes() >= requiredBytes + SPACE_MARGIN_BYTES

    fun sha256Of(file: File, onProgress: ((Float) -> Unit)? = null): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val total = file.length().coerceAtLeast(1L)
        var readSoFar = 0L
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                digest.update(buffer, 0, n)
                readSoFar += n
                onProgress?.invoke(readSoFar.toFloat() / total)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyInstalledFile(file: File, expectedSha256: String, onProgress: ((Float) -> Unit)? = null): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (expectedSha256.isBlank()) return true
        return runCatching { sha256Of(file, onProgress).equals(expectedSha256, ignoreCase = true) }.getOrDefault(false)
    }

    fun deleteCatalogModel(spec: ModelSpec): Boolean {
        if (spec.fileName.isBlank()) return false
        var removed = false
        val f = fileFor(spec.fileName)
        if (f.exists()) removed = f.delete() || removed
        val p = partFileFor(spec.fileName)
        if (p.exists()) removed = p.delete() || removed
        return removed
    }

    fun deleteImportedModel(id: String): Boolean {
        val model = _imported.value.firstOrNull { it.id == id } ?: return false
        val f = fileFor(model.fileName)
        if (f.exists()) f.delete()
        val p = partFileFor(model.fileName)
        if (p.exists()) p.delete()
        _imported.value = _imported.value.filterNot { it.id == id }
        saveManifest(_imported.value)
        return true
    }

    fun deleteAllModels() {
        dir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".gguf") || f.name.endsWith(".gguf.part"))) f.delete()
        }
        _imported.value = emptyList()
        saveManifest(emptyList())
    }

    /**
     * Streams an imported GGUF into the private models directory, computing its
     * SHA-256 as it goes. The source stream is never buffered into memory and
     * the raw file is only stored under filesDir/models.
     */
    fun importFromStream(
        displayName: String,
        input: InputStream,
        expectedSize: Long?,
        onProgress: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ): ImportResult {
        val id = "import-" + UUID.randomUUID().toString().replace("-", "").take(8)
        val fileName = "custom_$id.gguf"
        val part = partFileFor(fileName)
        val finalFile = fileFor(fileName)
        if (expectedSize != null && expectedSize > 0 && !hasSpaceFor(expectedSize)) {
            return ImportResult.Failure("insufficient_storage")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            FileOutputStream(part).use { out ->
                val buffer = ByteArray(64 * 1024)
                var sinceSpaceCheck = 0L
                while (true) {
                    if (isCancelled()) {
                        out.close()
                        part.delete()
                        return ImportResult.Cancelled
                    }
                    val n = input.read(buffer)
                    if (n <= 0) break
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    total += n
                    sinceSpaceCheck += n
                    onProgress(total)
                    if (sinceSpaceCheck >= 16L * 1024 * 1024) {
                        sinceSpaceCheck = 0
                        if (freeBytes() < MIN_FREE_AFTER_IMPORT) {
                            out.close()
                            part.delete()
                            return ImportResult.Failure("insufficient_storage")
                        }
                    }
                }
                out.flush()
            }
        } catch (_: Throwable) {
            part.delete()
            return ImportResult.Failure("read_failed")
        } finally {
            runCatching { input.close() }
        }
        if (total <= 0L) {
            part.delete()
            return ImportResult.Failure("empty_file")
        }
        // Basic GGUF magic check ("GGUF") so obviously wrong files are rejected.
        if (!hasGgufMagic(part)) {
            part.delete()
            return ImportResult.Failure("not_a_gguf_file")
        }
        if (!part.renameTo(finalFile)) {
            part.delete()
            return ImportResult.Failure("storage_error")
        }
        val model = ImportedModel(
            id = id,
            fileName = fileName,
            displayName = displayName.trim().ifEmpty { "Imported GGUF" },
            sizeBytes = total,
            sha256 = digest.digest().joinToString("") { "%02x".format(it) },
            importedAtMs = clock(),
        )
        _imported.value = _imported.value + model
        saveManifest(_imported.value)
        return ImportResult.Success(model)
    }

    private fun hasGgufMagic(file: File): Boolean = runCatching {
        FileInputStream(file).use { input ->
            val magic = ByteArray(4)
            input.read(magic) == 4 && magic[0] == 'G'.code.toByte() && magic[1] == 'G'.code.toByte() &&
                magic[2] == 'U'.code.toByte() && magic[3] == 'F'.code.toByte()
        }
    }.getOrDefault(false)

    private fun loadManifest(): List<ImportedModel> {
        if (!manifestFile.isFile) return emptyList()
        return runCatching {
            val json = JSONObject(manifestFile.readText())
            val arr = json.optJSONArray("imported") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val fileName = o.optString("fileName")
                    if (fileName.isBlank()) continue
                    if (!fileFor(fileName).isFile) continue
                    add(
                        ImportedModel(
                            id = o.optString("id"),
                            fileName = fileName,
                            displayName = o.optString("displayName", "Imported GGUF"),
                            sizeBytes = o.optLong("sizeBytes", 0),
                            sha256 = o.optString("sha256"),
                            importedAtMs = o.optLong("importedAtMs", 0),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveManifest(models: List<ImportedModel>) {
        runCatching {
            val arr = JSONArray()
            for (m in models) {
                arr.put(
                    JSONObject().apply {
                        put("id", m.id)
                        put("fileName", m.fileName)
                        put("displayName", m.displayName)
                        put("sizeBytes", m.sizeBytes)
                        put("sha256", m.sha256)
                        put("importedAtMs", m.importedAtMs)
                    },
                )
            }
            val json = JSONObject().apply { put("imported", arr) }
            manifestFile.writeText(json.toString())
        }
    }

    companion object {
        const val MODELS_DIR = "models"
        const val MANIFEST_NAME = "manifest.json"
        const val SPACE_MARGIN_BYTES = 64L * 1024 * 1024
        const val MIN_FREE_AFTER_IMPORT = 16L * 1024 * 1024
    }
}
