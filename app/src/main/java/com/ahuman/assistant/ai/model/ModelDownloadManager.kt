package com.ahuman.assistant.ai.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

enum class DownloadPhase { IDLE, DOWNLOADING, PAUSED, VERIFYING, INSTALLED, FAILED }

data class DownloadStatus(
    val modelId: String,
    val phase: DownloadPhase = DownloadPhase.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSec: Long = 0L,
    val errorCode: String? = null,
) {
    val progress: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/** Minimal HTTP abstraction so download logic is unit-testable without a network. */
interface ModelHttpConnection {
    val responseCode: Int
    val contentLength: Long
    fun openStream(): InputStream
    fun close()
}

interface ModelHttpSource {
    fun open(url: String, rangeStart: Long): ModelHttpConnection
}

class UrlConnectionModelSource : ModelHttpSource {
    override fun open(url: String, rangeStart: Long): ModelHttpConnection {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 45_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "AHuman-Android/1.0 (on-device model download)")
            setRequestProperty("Accept", "*/*")
            if (rangeStart > 0L) setRequestProperty("Range", "bytes=$rangeStart-")
        }
        val code = connection.responseCode
        val length = if (code == HttpURLConnection.HTTP_PARTIAL) {
            // Content-Range: bytes start-end/total
            connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
        } else {
            connection.contentLengthLong
        }
        return object : ModelHttpConnection {
            override val responseCode: Int = code
            override val contentLength: Long = length
            override fun openStream(): InputStream =
                if (code in 200..299) connection.inputStream else connection.errorStream ?: connection.inputStream
            override fun close() = connection.disconnect()
        }
    }
}

/**
 * Resumable HTTPS downloader for catalogue models.
 *
 * - Writes to `<file>.part` and resumes with an HTTP Range request.
 * - Pause keeps the partial file; cancel deletes it; retry resumes or restarts.
 * - The complete file is verified against the catalogue SHA-256 before it is
 *   renamed into place, so a corrupt or tampered download is never loaded.
 * - Checks free storage before starting and while streaming.
 */
class ModelDownloadManager(
    private val store: ModelStore,
    private val http: ModelHttpSource = UrlConnectionModelSource(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val onEvent: (event: String, detail: String?) -> Unit = { _, _ -> },
) {
    private val _states = MutableStateFlow<Map<String, DownloadStatus>>(emptyMap())
    val states: StateFlow<Map<String, DownloadStatus>> = _states.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    private val pauseRequested = ConcurrentHashMap<String, Boolean>()
    private val cancelRequested = ConcurrentHashMap<String, Boolean>()
    /** Specs currently being downloaded / downloaded in this process, keyed by model id. */
    private val activeSpecs = ConcurrentHashMap<String, ModelSpec>()

    private fun specFor(modelId: String): ModelSpec? = activeSpecs[modelId] ?: ModelCatalog.byId(modelId)

    init {
        refreshInstalledStates()
    }

    fun status(modelId: String): DownloadStatus = _states.value[modelId] ?: DownloadStatus(modelId)

    fun refreshInstalledStates() {
        val updated = LinkedHashMap(_states.value)
        for (spec in ModelCatalog.models) {
            val existing = updated[spec.id]
            if (store.isCatalogModelInstalled(spec)) {
                updated[spec.id] = DownloadStatus(spec.id, DownloadPhase.INSTALLED, spec.sizeBytes, spec.sizeBytes)
            } else if (existing == null) {
                updated[spec.id] = DownloadStatus(spec.id, DownloadPhase.IDLE, store.downloadedBytes(spec.fileName), spec.sizeBytes)
            } else if (existing.phase == DownloadPhase.DOWNLOADING) {
                updated[spec.id] = existing.copy(
                    downloadedBytes = store.downloadedBytes(spec.fileName),
                    phase = DownloadPhase.PAUSED,
                )
            }
        }
        _states.value = updated
    }

    fun start(spec: ModelSpec) {
        val url = spec.downloadUrl ?: return
        if (store.isCatalogModelInstalled(spec)) {
            setState(DownloadStatus(spec.id, DownloadPhase.INSTALLED, spec.sizeBytes, spec.sizeBytes))
            return
        }
        if (jobs[spec.id]?.isActive == true) return
        val existingPart = store.partFileFor(spec.fileName)
        val startBytes = if (existingPart.isFile) existingPart.length() else 0L
        val remaining = (spec.sizeBytes - startBytes).coerceAtLeast(0L)
        if (!store.hasSpaceFor(remaining)) {
            setState(
                DownloadStatus(
                    spec.id, DownloadPhase.FAILED, startBytes, spec.sizeBytes, errorCode = "insufficient_storage",
                ),
            )
            onEvent("MODEL_DOWNLOAD_FAILED", "insufficient_storage")
            return
        }
        activeSpecs[spec.id] = spec
        pauseRequested[spec.id] = false
        cancelRequested[spec.id] = false
        setState(DownloadStatus(spec.id, DownloadPhase.DOWNLOADING, startBytes, spec.sizeBytes))
        onEvent("MODEL_DOWNLOAD_STARTED", spec.id)
        jobs[spec.id] = scope.launch { runDownload(spec, url) }
    }

    fun pause(modelId: String) {
        val spec = specFor(modelId) ?: return
        if (jobs[modelId]?.isActive == true) {
            pauseRequested[modelId] = true
            jobs[modelId]?.cancel()
        }
        val bytes = store.downloadedBytes(spec.fileName)
        setState(DownloadStatus(modelId, DownloadPhase.PAUSED, bytes, spec.sizeBytes))
        activeSpecs[modelId] = spec
        onEvent("MODEL_DOWNLOAD_PAUSED", modelId)
    }

    fun cancel(modelId: String) {
        val spec = specFor(modelId) ?: return
        cancelRequested[modelId] = true
        pauseRequested[modelId] = false
        jobs[modelId]?.cancel()
        jobs.remove(modelId)
        store.partFileFor(spec.fileName).delete()
        setState(DownloadStatus(modelId, DownloadPhase.IDLE, 0L, spec.sizeBytes))
        onEvent("MODEL_DOWNLOAD_CANCELLED", modelId)
    }

    fun retry(spec: ModelSpec) {
        jobs.remove(spec.id)
        start(spec)
    }

    fun dismissError(modelId: String) {
        val spec = specFor(modelId) ?: return
        if (status(modelId).phase == DownloadPhase.FAILED) {
            val part = store.partFileFor(spec.fileName)
            // A checksum failure means the partial/final bytes are untrustworthy: drop them.
            if (status(modelId).errorCode == "checksum_mismatch") {
                part.delete()
                store.fileFor(spec.fileName).delete()
            }
            setState(DownloadStatus(modelId, DownloadPhase.IDLE, store.downloadedBytes(spec.fileName), spec.sizeBytes))
        }
    }

    /** Re-hashes an installed catalogue model and reports the result. */
    fun verifyInstalled(spec: ModelSpec) {
        if (!store.isCatalogModelInstalled(spec)) {
            setState(DownloadStatus(spec.id, DownloadPhase.IDLE, 0L, spec.sizeBytes))
            return
        }
        setState(DownloadStatus(spec.id, DownloadPhase.VERIFYING, spec.sizeBytes, spec.sizeBytes))
        scope.launch {
            val ok = store.verifyInstalledFile(store.fileFor(spec.fileName), spec.sha256)
            if (ok) {
                setState(DownloadStatus(spec.id, DownloadPhase.INSTALLED, spec.sizeBytes, spec.sizeBytes))
                onEvent("MODEL_VERIFIED", spec.id)
            } else {
                store.fileFor(spec.fileName).delete()
                setState(DownloadStatus(spec.id, DownloadPhase.FAILED, 0L, spec.sizeBytes, errorCode = "checksum_mismatch"))
                onEvent("MODEL_DOWNLOAD_FAILED", "checksum_mismatch")
            }
        }
    }

    /** Verifies an imported model's file against the hash recorded at import time. */
    fun verifyImported(model: ImportedModel, onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            val ok = store.verifyInstalledFile(store.fileFor(model.fileName), model.sha256)
            onDone(ok)
        }
    }

    fun delete(spec: ModelSpec) {
        cancel(spec.id)
        store.deleteCatalogModel(spec)
        setState(DownloadStatus(spec.id, DownloadPhase.IDLE, 0L, spec.sizeBytes))
        onEvent("MODEL_DELETED", spec.id)
    }

    fun deleteAll() {
        for (spec in ModelCatalog.models) {
            cancelRequested[spec.id] = true
            pauseRequested[spec.id] = false
            jobs[spec.id]?.cancel()
            jobs.remove(spec.id)
        }
        store.deleteAllModels()
        _states.value = emptyMap()
    }

    private suspend fun runDownload(spec: ModelSpec, url: String) {
        val part = store.partFileFor(spec.fileName)
        val finalFile = store.fileFor(spec.fileName)
        var connection: ModelHttpConnection? = null
        try {
            val existing = if (part.isFile) part.length() else 0L
            connection = http.open(url, existing)
            val code = connection.responseCode
            var total = spec.sizeBytes
            if (connection.contentLength > 0) total = connection.contentLength
            val append = when {
                existing > 0L && code == 206 -> true
                code == 200 -> {
                    part.delete()
                    false
                }
                code == 416 && existing >= spec.sizeBytes && spec.sizeBytes > 0 -> {
                    // Already fully downloaded; go straight to verification.
                    connection.close()
                    connection = null
                    verifyAndInstall(spec, part, finalFile)
                    return
                }
                code !in 200..299 -> {
                    setState(DownloadStatus(spec.id, DownloadPhase.FAILED, existing, total, errorCode = "http_$code"))
                    onEvent("MODEL_DOWNLOAD_FAILED", "http_$code")
                    return
                }
                else -> false
            }
            var downloaded = if (append) existing else 0L
            var windowStart = clock()
            var windowBytes = 0L
            var lastUiUpdate = 0L
            FileOutputStream(part, append).use { out ->
                connection.openStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (!currentCoroutineContext().isActive || cancelRequested[spec.id] == true || pauseRequested[spec.id] == true) {
                            throw CancellationException("cancelled")
                        }
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        // A blocking read may return after pause/cancel was requested.
                        if (cancelRequested[spec.id] == true || pauseRequested[spec.id] == true) {
                            throw CancellationException("cancelled")
                        }
                        out.write(buffer, 0, n)
                        downloaded += n
                        windowBytes += n
                        val now = clock()
                        if (now - lastUiUpdate >= 250L || downloaded >= total) {
                            lastUiUpdate = now
                            val elapsed = (now - windowStart).coerceAtLeast(1L)
                            val speed = if (elapsed >= 1000L) {
                                val s = (windowBytes * 1000L) / elapsed
                                windowStart = now
                                windowBytes = 0L
                                s
                            } else {
                                (windowBytes * 1000L) / elapsed
                            }
                            setState(
                                DownloadStatus(
                                    spec.id, DownloadPhase.DOWNLOADING, downloaded,
                                    if (total > 0) total else spec.sizeBytes, bytesPerSec = speed,
                                ),
                            )
                        }
                        if (store.freeBytes() < ModelStore.MIN_FREE_AFTER_IMPORT) {
                            throw IOException("insufficient_storage")
                        }
                    }
                    out.flush()
                }
            }
            connection.close()
            connection = null
            // A pause/cancel requested while the stream was blocked takes effect here.
            if (cancelRequested[spec.id] == true || pauseRequested[spec.id] == true || !currentCoroutineContext().isActive) {
                throw CancellationException("cancelled")
            }
            if (cancelRequested[spec.id] == true || pauseRequested[spec.id] == true) {
                // The stream ended early because the user paused/cancelled. Never treat
                // that as a corrupt download, and do not delete the partial file here.
                throw CancellationException("cancelled")
            }
            if (spec.sizeBytes > 0L && part.length() != spec.sizeBytes) {
                part.delete()
                setState(DownloadStatus(spec.id, DownloadPhase.FAILED, 0L, spec.sizeBytes, errorCode = "size_mismatch"))
                onEvent("MODEL_DOWNLOAD_FAILED", "size_mismatch")
                return
            }
            verifyAndInstall(spec, part, finalFile)
        } catch (e: CancellationException) {
            if (pauseRequested[spec.id] == true) {
                val bytes = if (part.isFile) part.length() else 0L
                setState(DownloadStatus(spec.id, DownloadPhase.PAUSED, bytes, spec.sizeBytes))
            } else {
                // Cancelled (or scope shut down): keep partial only if user paused; otherwise clean up.
                if (cancelRequested[spec.id] == true) {
                    part.delete()
                    setState(DownloadStatus(spec.id, DownloadPhase.IDLE, 0L, spec.sizeBytes))
                } else {
                    val bytes = if (part.isFile) part.length() else 0L
                    setState(DownloadStatus(spec.id, DownloadPhase.PAUSED, bytes, spec.sizeBytes))
                }
            }
        } catch (e: IOException) {
            val bytes = if (part.isFile) part.length() else 0L
            val code = if (e.message == "insufficient_storage") "insufficient_storage" else "network_error"
            setState(DownloadStatus(spec.id, DownloadPhase.FAILED, bytes, spec.sizeBytes, errorCode = code))
            onEvent("MODEL_DOWNLOAD_FAILED", code)
        } catch (e: Throwable) {
            val bytes = if (part.isFile) part.length() else 0L
            setState(DownloadStatus(spec.id, DownloadPhase.FAILED, bytes, spec.sizeBytes, errorCode = "download_failed"))
            onEvent("MODEL_DOWNLOAD_FAILED", "download_failed")
        } finally {
            runCatching { connection?.close() }
            jobs.remove(spec.id)
        }
    }

    private suspend fun verifyAndInstall(spec: ModelSpec, part: File, finalFile: File) {
        setState(DownloadStatus(spec.id, DownloadPhase.VERIFYING, part.length(), spec.sizeBytes))
        val ok = store.verifyInstalledFile(part, spec.sha256)
        if (!ok) {
            part.delete()
            setState(DownloadStatus(spec.id, DownloadPhase.FAILED, 0L, spec.sizeBytes, errorCode = "checksum_mismatch"))
            onEvent("MODEL_DOWNLOAD_FAILED", "checksum_mismatch")
            return
        }
        if (finalFile.exists()) finalFile.delete()
        if (!part.renameTo(finalFile)) {
            part.delete()
            setState(DownloadStatus(spec.id, DownloadPhase.FAILED, 0L, spec.sizeBytes, errorCode = "storage_error"))
            onEvent("MODEL_DOWNLOAD_FAILED", "storage_error")
            return
        }
        setState(DownloadStatus(spec.id, DownloadPhase.INSTALLED, spec.sizeBytes, spec.sizeBytes))
        onEvent("MODEL_DOWNLOAD_COMPLETED", spec.id)
    }

    private fun setState(status: DownloadStatus) {
        val current = _states.value[status.modelId]?.phase
        // Once the user paused or cancelled, a late progress update from the old
        // worker must never flip the visible state back to DOWNLOADING/VERIFYING.
        if ((current == DownloadPhase.PAUSED || current == DownloadPhase.IDLE) &&
            (status.phase == DownloadPhase.DOWNLOADING || status.phase == DownloadPhase.VERIFYING)
        ) {
            return
        }
        _states.value = _states.value + (status.modelId to status)
    }
}
