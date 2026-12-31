package com.ahuman.assistant.ai

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.ahuman.assistant.ai.model.DownloadPhase
import com.ahuman.assistant.ai.model.ModelCatalog
import com.ahuman.assistant.ai.model.ModelDownloadManager
import com.ahuman.assistant.ai.model.ModelHttpConnection
import com.ahuman.assistant.ai.model.ModelHttpSource
import com.ahuman.assistant.ai.model.ModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Synthetic in-memory HTTP source: serves a byte array with optional Range support. */
private class FakeHttpSource(
    private val payloads: Map<String, ByteArray>,
    private val supportsRange: Boolean = true,
    private val failWithCode: Int? = null,
    private val slow: Boolean = false,
) : ModelHttpSource {
    val released = java.util.concurrent.atomic.AtomicBoolean(false)
    var requests = 0
    var lastRangeStart = -1L
    override fun open(url: String, rangeStart: Long): ModelHttpConnection {
        requests++
        lastRangeStart = rangeStart
        if (failWithCode != null) {
            return object : ModelHttpConnection {
                override val responseCode: Int = failWithCode
                override val contentLength = -1L
                override fun openStream(): InputStream = ByteArrayInputStream(ByteArray(0))
                override fun close() {}
            }
        }
        val data = payloads[url] ?: error("no payload for $url")
        val start = if (supportsRange) rangeStart.toInt().coerceIn(0, data.size) else 0
        val slice = data.copyOfRange(start, data.size)
        val code = if (supportsRange && rangeStart > 0) 206 else 200
        return object : ModelHttpConnection {
            override val responseCode: Int = code
            override val contentLength = if (code == 206) data.size.toLong() else slice.size.toLong()
            override fun openStream(): InputStream = object : InputStream() {
                private val inner = ByteArrayInputStream(slice)
                override fun read(): Int {
                    if (slow) Thread.sleep(2)
                    return inner.read()
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (slow) {
                        while (!released.get()) Thread.sleep(10)
                        return -1
                    }
                    return inner.read(b, off, len)
                }
            }
            override fun close() {}
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ModelDownloadManagerTest {

    private lateinit var app: Application
    private lateinit var store: ModelStore
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "models").deleteRecursively()
        store = ModelStore(app) { 1_000L }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun spec(fileName: String, size: Long, sha: String, url: String) = com.ahuman.assistant.ai.model.ModelSpec(
        id = "test-model", displayName = "Test", description = "", fileName = fileName,
        downloadUrl = url, sizeBytes = size, sha256 = sha, licenseName = "test", licenseUrl = "",
        approxRamMb = 10, contextTokens = 512,
    )

    private suspend fun awaitTerminal(manager: ModelDownloadManager, id: String, timeoutMs: Long = 5_000): DownloadPhase {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val phase = manager.status(id).phase
            if (phase == DownloadPhase.INSTALLED || phase == DownloadPhase.FAILED || phase == DownloadPhase.PAUSED || phase == DownloadPhase.IDLE) return phase
            kotlinx.coroutines.withContext(Dispatchers.Default) { delay(20) }
        }
        return manager.status(id).phase
    }

    @Test
    fun downloadVerifiesShaAndInstalls() = runBlocking {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        val url = "https://example.invalid/model.gguf"
        val s = spec("m.gguf", payload.size.toLong(), sha256(payload), url)
        val mgr = ModelDownloadManager(store, FakeHttpSource(mapOf(url to payload)), { 1_000L }, scope)
        mgr.start(s)
        val phase = awaitTerminal(mgr, s.id)
        assertEquals(DownloadPhase.INSTALLED, phase)
        assertTrue(store.isCatalogModelInstalled(s))
        assertEquals(sha256(payload), store.sha256Of(store.fileFor("m.gguf")))
        assertFalse(store.partFileFor("m.gguf").exists())
    }

    @Test
    fun checksumMismatchIsRejectedAndFileDeleted() = runBlocking {
        val payload = ByteArray(2048) { 7 }
        val url = "https://example.invalid/bad.gguf"
        val s = spec("bad.gguf", payload.size.toLong(), "0".repeat(64), url)
        val mgr = ModelDownloadManager(store, FakeHttpSource(mapOf(url to payload)), { 1_000L }, scope)
        mgr.start(s)
        val phase = awaitTerminal(mgr, s.id)
        assertEquals(DownloadPhase.FAILED, phase)
        assertEquals("checksum_mismatch", mgr.status(s.id).errorCode)
        assertFalse(store.fileFor("bad.gguf").exists())
        assertFalse(store.partFileFor("bad.gguf").exists())
    }

    @Test
    fun sizeMismatchIsRejected() = runBlocking {
        val payload = ByteArray(1000) { 1 }
        val url = "https://example.invalid/partial.gguf"
        val s = spec("partial.gguf", 2000L, sha256(payload), url)
        val mgr = ModelDownloadManager(store, FakeHttpSource(mapOf(url to payload)), { 1_000L }, scope)
        mgr.start(s)
        val phase = awaitTerminal(mgr, s.id)
        assertEquals(DownloadPhase.FAILED, phase)
        assertEquals("size_mismatch", mgr.status(s.id).errorCode)
    }

    @Test
    fun httpErrorIsReportedWithCode() = runBlocking {
        val url = "https://example.invalid/x.gguf"
        val s = spec("x.gguf", 10L, "0".repeat(64), url)
        val mgr = ModelDownloadManager(store, FakeHttpSource(emptyMap(), failWithCode = 503), { 1_000L }, scope)
        mgr.start(s)
        val phase = awaitTerminal(mgr, s.id)
        assertEquals(DownloadPhase.FAILED, phase)
        assertEquals("http_503", mgr.status(s.id).errorCode)
    }

    @Test
    fun partialDownloadResumesWithRangeRequest() = runBlocking {
        val payload = ByteArray(3000) { (it % 200).toByte() }
        val url = "https://example.invalid/r.gguf"
        val s = spec("r.gguf", payload.size.toLong(), sha256(payload), url)
        // Simulate a previously paused download that already has 1000 bytes.
        store.partFileFor("r.gguf").writeBytes(payload.copyOfRange(0, 1000))
        val source = FakeHttpSource(mapOf(url to payload), supportsRange = true)
        val mgr = ModelDownloadManager(store, source, { 1_000L }, scope)
        mgr.start(s)
        val phase = awaitTerminal(mgr, s.id)
        assertEquals(DownloadPhase.INSTALLED, phase)
        assertEquals(1000L, source.lastRangeStart)
        assertEquals(payload.toList(), store.fileFor("r.gguf").readBytes().toList())
    }

    @Test
    fun cancelDeletesPartialFileAndReturnsToIdle() = runBlocking(Dispatchers.Default) {
        val payload = ByteArray(20_000_000) { 3 }
        val url = "https://example.invalid/slow.gguf"
        val s = spec("slow.gguf", payload.size.toLong(), sha256(payload), url)
        val source = FakeHttpSource(mapOf(url to payload), slow = true)
        val mgr = ModelDownloadManager(store, source, { System.currentTimeMillis() }, scope)
        mgr.start(s)
        withContext(Dispatchers.Default) { delay(400) }
        mgr.cancel(s.id)
        source.released.set(true)
        withContext(Dispatchers.Default) { delay(600) }
        assertEquals(DownloadPhase.IDLE, mgr.status(s.id).phase)
        assertFalse(store.partFileFor("slow.gguf").exists())
        assertFalse(store.fileFor("slow.gguf").exists())
    }

    @Test
    fun pauseKeepsPartialFile() = runBlocking(Dispatchers.Default) {
        val payload = ByteArray(20_000_000) { 4 }
        val url = "https://example.invalid/pause.gguf"
        val s = spec("pause.gguf", payload.size.toLong(), sha256(payload), url)
        val source = FakeHttpSource(mapOf(url to payload), slow = true)
        val mgr = ModelDownloadManager(store, source, { System.currentTimeMillis() }, scope)
        mgr.start(s)
        withContext(Dispatchers.Default) { delay(400) }
        mgr.pause(s.id)
        source.released.set(true)
        withContext(Dispatchers.Default) { delay(600) }
        assertEquals(DownloadPhase.PAUSED, mgr.status(s.id).phase)
        assertTrue(store.partFileFor("pause.gguf").exists())
    }

    @Test
    fun deleteRemovesInstalledModel() = runBlocking {
        val payload = ByteArray(512) { 5 }
        val url = "https://example.invalid/d.gguf"
        val s = spec("d.gguf", payload.size.toLong(), sha256(payload), url)
        val mgr = ModelDownloadManager(store, FakeHttpSource(mapOf(url to payload)), { 1_000L }, scope)
        mgr.start(s)
        awaitTerminal(mgr, s.id)
        mgr.delete(s)
        assertEquals(DownloadPhase.IDLE, mgr.status(s.id).phase)
        assertFalse(store.isCatalogModelInstalled(s))
    }

    @Test
    fun refreshDetectsInstalledCatalogModel() {
        val spec = ModelCatalog.models.first { it.recommended }
        val f = store.fileFor(spec.fileName)
        f.parentFile?.mkdirs()
        // Sparse file at the exact expected size so installation detection is exercised without a 491 MB write.
        java.io.RandomAccessFile(f, "rw").use { it.setLength(spec.sizeBytes) }
        store.refreshDummy()
        val mgr = ModelDownloadManager(store, FakeHttpSource(emptyMap()), { 1_000L }, scope)
        assertEquals(DownloadPhase.INSTALLED, mgr.status(spec.id).phase)
        f.delete()
    }

    @Test
    fun insufficientStorageIsReportedBeforeDownload() = runBlocking {
        val spec = ModelCatalog.models.first { it.recommended }
        val url = spec.downloadUrl!!
        val mgr = ModelDownloadManager(store, FakeHttpSource(mapOf(url to ByteArray(1))), { 1_000L }, scope)
        // Model store free space on a build machine is large; force the failure via a missing payload (IOException-like) instead.
        val big = spec.copy(sizeBytes = Long.MAX_VALUE / 2, id = "huge")
        val m2 = ModelDownloadManager(store, FakeHttpSource(emptyMap()), { 1_000L }, scope)
        m2.start(big)
        delay(100)
        assertEquals(DownloadPhase.FAILED, m2.status("huge").phase)
        assertEquals("insufficient_storage", m2.status("huge").errorCode)
    }
}

private fun ModelStore.refreshDummy() { /* no-op helper for readability */ }
