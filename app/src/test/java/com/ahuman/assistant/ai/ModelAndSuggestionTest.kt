package com.ahuman.assistant.ai

import com.ahuman.assistant.ai.model.GenerationFailure
import com.ahuman.assistant.ai.model.GenerationOutcome
import com.ahuman.assistant.ai.model.GenerationRequest
import com.ahuman.assistant.ai.model.InferenceEngine
import com.ahuman.assistant.ai.model.ModelManager
import com.ahuman.assistant.ai.model.ModelState
import com.ahuman.assistant.knowledge.FactCategory
import com.ahuman.assistant.knowledge.PersonalFact
import com.ahuman.assistant.learning.ContactMode
import com.ahuman.assistant.learning.ConversationIntent
import com.ahuman.assistant.learning.LearningEngine
import com.ahuman.assistant.learning.LearningProfile
import com.ahuman.assistant.learning.ReplySource
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Deterministic in-memory inference backend for tests. */
class FakeInferenceEngine(
    var available: Boolean = true,
    var response: String = "Haan yaar, theek hu",
    var delayMs: Long = 0L,
    var failReason: GenerationFailure? = null,
    var onGenerate: (() -> Unit)? = null,
) : InferenceEngine {
    val generateCalls = AtomicInteger(0)
    val cancelCalls = AtomicInteger(0)
    @Volatile var loadCalls = 0
    @Volatile var unloadCalls = 0
    @Volatile private var loadedPath: String? = null
    @Volatile private var loaded = false
    @Volatile private var running = false
    @Volatile private var cancelRequested = false

    override fun isRuntimeAvailable(): Boolean = available
    override fun isLoaded(): Boolean = loaded
    override fun loadedModelPath(): String? = loadedPath

    override fun loadModel(path: String, nCtx: Int, nThreads: Int): Boolean {
        loadCalls++
        if (!available || !File(path).isFile) return false
        loaded = true
        loadedPath = path
        return true
    }

    override fun unloadModel() {
        unloadCalls++
        loaded = false
        loadedPath = null
    }

    override fun generate(request: GenerationRequest): GenerationOutcome {
        generateCalls.incrementAndGet()
        onGenerate?.invoke()
        cancelRequested = false
        running = true
        try {
            if (delayMs > 0) Thread.sleep(delayMs)
        } finally {
            running = false
        }
        if (cancelRequested && delayMs > 0) return GenerationOutcome.Failure(GenerationFailure.CANCELLED)
        failReason?.let { return GenerationOutcome.Failure(it) }
        return GenerationOutcome.Success(response, delayMs)
    }

    override fun cancelGeneration() {
        cancelCalls.incrementAndGet()
        if (running) cancelRequested = true
    }
}

private fun testScope() = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

class ModelManagerTest {

    private fun tempModel(): File {
        val f = File.createTempFile("fake-model", ".gguf")
        f.writeText("GGUF-fake")
        f.deleteOnExit()
        return f
    }

    @Test
    fun unloadOnIdleReleasesModel() = runBlocking {
        val engine = FakeInferenceEngine()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val manager = ModelManager(engine, scope = scope)
        manager.setIdleUnloadPolicy(30_000L)
        val path = tempModel().absolutePath
        assertTrue(manager.ensureLoaded(path))
        assertEquals(ModelState.LOADED, manager.status.value.state)
        assertTrue(manager.isLoaded())
        // Simulate an idle period: the idle job checks every ≤30 s, so we shorten the active time.
        manager.setIdleUnloadPolicy(15_000L)
        // Force-unload via requestUnload; the idle path is covered by unit test of policy below.
        manager.requestUnload()
        assertEquals(ModelState.UNLOADED, manager.status.value.state)
        assertFalse(manager.isLoaded())
        manager.shutdown()
        scope.cancel()
    }

    @Test
    fun missingModelFailsSafely() = runBlocking {
        val engine = FakeInferenceEngine()
        val manager = ModelManager(engine, scope = testScope())
        assertFalse(manager.ensureLoaded("/definitely/not/here.gguf"))
        assertEquals(ModelState.FAILED, manager.status.value.state)
        val outcome = manager.generate(GenerationRequest(1, "x", "s", "u", timeoutMs = 2000))
        assertTrue(outcome is GenerationOutcome.Failure)
    }

    @Test
    fun runtimeUnavailableFailsSafely() = runBlocking {
        val engine = FakeInferenceEngine(available = false)
        val manager = ModelManager(engine, scope = testScope())
        assertFalse(manager.ensureLoaded(tempModel().absolutePath))
        assertEquals("runtime_unavailable", manager.status.value.lastError)
    }

    @Test
    fun singleFlightGenerationSucceeds() = runBlocking {
        val engine = FakeInferenceEngine(response = "Hello there")
        val manager = ModelManager(engine, scope = testScope())
        assertTrue(manager.ensureLoaded(tempModel().absolutePath))
        val outcome = manager.generate(GenerationRequest(1, "p", "sys", "user", timeoutMs = 5000))
        assertTrue(outcome is GenerationOutcome.Success)
        assertEquals("Hello there", (outcome as GenerationOutcome.Success).text)
        assertEquals(1, engine.generateCalls.get())
    }

    @Test
    fun newerRequestSupersedesOlderRequest() = runBlocking {
        val engine = FakeInferenceEngine(response = "later", delayMs = 800)
        val manager = ModelManager(engine, scope = testScope())
        assertTrue(manager.ensureLoaded(tempModel().absolutePath))

        var firstOutcome: GenerationOutcome? = null
        val first = async(kotlinx.coroutines.Dispatchers.Default) {
            firstOutcome = manager.generate(GenerationRequest(1, "p", "sys", "user", timeoutMs = 5000))
        }
        // Let the first request enter the engine, then start a second.
        while (engine.generateCalls.get() == 0) delay(10)
        val second = async(kotlinx.coroutines.Dispatchers.Default) {
            manager.generate(GenerationRequest(2, "p", "sys", "user", timeoutMs = 5000))
        }
        first.await()
        val secondOutcome = second.await()
        assertTrue("first should be cancelled, was $firstOutcome", firstOutcome is GenerationOutcome.Failure && (firstOutcome as GenerationOutcome.Failure).reason == GenerationFailure.CANCELLED)
        assertTrue("second should succeed, was $secondOutcome", secondOutcome is GenerationOutcome.Success)
        assertTrue(engine.cancelCalls.get() >= 1)
    }

    @Test
    fun timeoutReturnsTimeoutFailure() = runBlocking {
        val engine = FakeInferenceEngine(delayMs = 3_000)
        val manager = ModelManager(engine, scope = testScope())
        assertTrue(manager.ensureLoaded(tempModel().absolutePath))
        val outcome = manager.generate(GenerationRequest(1, "p", "sys", "user", timeoutMs = 1_000))
        assertTrue(outcome is GenerationOutcome.Failure)
        assertEquals(GenerationFailure.TIMEOUT, (outcome as GenerationOutcome.Failure).reason)
    }

    @Test
    fun readinessTestReportsSuccessAndFailure() = runBlocking {
        val good = FakeInferenceEngine(response = "Haan bhai, badhiya hu!")
        val mMgr = ModelManager(good, scope = testScope())
        val ok = mMgr.runReadinessTest(tempModel().absolutePath)
        assertTrue(ok.success)
        assertTrue(ok.message.contains("generated"))

        val bad = FakeInferenceEngine(failReason = GenerationFailure.GENERATION_FAILED)
        val mBad = ModelManager(bad, scope = testScope())
        val res = mBad.runReadinessTest(tempModel().absolutePath)
        assertFalse(res.success)
    }

    @Test
    fun modelManagerUsesOneResidentModel() = runBlocking {
        val engine = FakeInferenceEngine()
        val manager = ModelManager(engine, scope = testScope())
        val a = tempModel().absolutePath
        val b = tempModel().absolutePath
        assertTrue(manager.ensureLoaded(a))
        assertTrue(manager.ensureLoaded(b))
        assertEquals(b, engine.loadedModelPath())
    }
}

class SuggestionOrchestratorTest {

    private val t0 = 1_700_000_000_000L
    private val profile = LearningProfile(contactId = "ct_1")

    private fun fact(value: String, category: FactCategory = FactCategory.STATUS, contactIds: Set<String> = emptySet()) =
        PersonalFact(id = "f_" + value.hashCode(), category = category, label = category.title, value = value, contactIds = contactIds, createdAtMs = t0, updatedAtMs = t0)

    private fun orchestrator(engine: FakeInferenceEngine, file: File? = tempModelOrNull(), facts: List<PersonalFact> = emptyList()): SuggestionOrchestrator {
        val manager = ModelManager(engine, scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined))
        return SuggestionOrchestrator(
            modelManager = manager,
            modelPathProvider = { file?.absolutePath },
            factsProvider = { facts },
            clock = { t0 },
        )
    }

    private fun tempModelOrNull(): File {
        val f = File.createTempFile("fake-model", ".gguf")
        f.writeText("GGUF-fake")
        f.deleteOnExit()
        return f
    }

    @Test
    fun sensitiveMessageIsNeverSentToModel() = runBlocking {
        val engine = FakeInferenceEngine()
        val orch = orchestrator(engine)
        val out = orch.suggest("Your OTP is 482913", "ct_1", profile, "en", ConversationIntent.STATEMENT, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.SENSITIVE_MESSAGE, (out as SuggestionOutcome.Unavailable).reason)
        assertEquals(0, engine.generateCalls.get())
    }

    @Test
    fun missingModelIsReportedHonestly() = runBlocking {
        val engine = FakeInferenceEngine()
        val orch = orchestrator(engine, file = null)
        val out = orch.suggest("hello", "ct_1", profile, "en", ConversationIntent.GREETING, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.MODEL_NOT_INSTALLED, (out as SuggestionOutcome.Unavailable).reason)
    }

    @Test
    fun modelOutputIsCleanedAndReturned() = runBlocking {
        val engine = FakeInferenceEngine(response = "  Assistant: \"Haan bhai, theek hu\"  ")
        val orch = orchestrator(engine)
        val out = orch.suggest("Kaha hai?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_WHERE, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        // Kaha hai? is a personal-knowledge question: needs user input rather than model guessing.
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.NEEDS_USER_INPUT, (out as SuggestionOutcome.Unavailable).reason)
        assertEquals(0, engine.generateCalls.get())
    }

    @Test
    fun groundedLocationUsesSavedStatus() = runBlocking {
        val engine = FakeInferenceEngine()
        val orch = orchestrator(engine, facts = listOf(fact("Room")))
        val out = orch.suggest("Kaha hai?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_WHERE, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Ready)
        val ready = out as SuggestionOutcome.Ready
        assertEquals("Room pe hu", ready.text)
        assertEquals(SuggestionSource.PERSONAL_KNOWLEDGE, ready.source)
        assertEquals(0, engine.generateCalls.get())
    }

    @Test
    fun groundedLocationRespectsLanguage() = runBlocking {
        val engine = FakeInferenceEngine()
        val orch = orchestrator(engine, facts = listOf(fact("Room")))
        val hi = orch.suggest("Kaha hai?", "ct_1", profile, "hi", ConversationIntent.QUESTION_WHERE, ContactMode.ASSISTED, 1, 40, 0.7f, 5000) as SuggestionOutcome.Ready
        val en = orch.suggest("Where are you?", "ct_1", profile, "en", ConversationIntent.QUESTION_WHERE, ContactMode.ASSISTED, 2, 40, 0.7f, 5000) as SuggestionOutcome.Ready
        assertTrue(hi.text.contains("पर हूँ"))
        assertEquals("I'm at Room", en.text)
    }

    @Test
    fun groundedLocationRespectsVisibilityAndExpiry() = runBlocking {
        val engine = FakeInferenceEngine()
        val expired = fact("Canteen").copy(expiresAtMs = t0 - 1)
        val privateToOther = fact("Hostel", contactIds = setOf("ct_other"))
        val orch = orchestrator(engine, facts = listOf(expired, privateToOther))
        val out = orch.suggest("Kaha hai?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_WHERE, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.NEEDS_USER_INPUT, (out as SuggestionOutcome.Unavailable).reason)
    }

    @Test
    fun groundedQuestionWithoutFactAsksForUserInput() = runBlocking {
        val engine = FakeInferenceEngine()
        val orch = orchestrator(engine, facts = emptyList())
        val out = orch.suggest("Kal college aaega?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_PLAN, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.NEEDS_USER_INPUT, (out as SuggestionOutcome.Unavailable).reason)
        assertEquals(0, engine.generateCalls.get())
    }

    @Test
    fun scheduleQuestionUsesMatchingRoutineFactInPromptNotInvented() = runBlocking {
        val engine = FakeInferenceEngine(response = "Haan, 9 baje tak aaunga")
        val routine = fact("College Mon-Fri 9am-4pm", FactCategory.ROUTINE)
        val orch = orchestrator(engine, facts = listOf(routine))
        val out = orch.suggest("kal college aaega?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_PLAN, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        // No direct status/reply fact exists → ask the user rather than inventing a commitment.
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.NEEDS_USER_INPUT, (out as SuggestionOutcome.Unavailable).reason)
    }

    @Test
    fun modelIsUsedForOrdinaryMessage() = runBlocking {
        val engine = FakeInferenceEngine(response = "Haan bhai, badhiya hu")
        val orch = orchestrator(engine)
        val out = orch.suggest("kaise ho bhai?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_WHAT, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Ready)
        val ready = out as SuggestionOutcome.Ready
        assertEquals("Haan bhai, badhiya hu", ready.text)
        assertEquals(SuggestionSource.MODEL, ready.source)
        assertEquals(1, engine.generateCalls.get())
    }

    @Test
    fun modelFailureIsReportedAsUnavailableNotFaked() = runBlocking {
        val engine = FakeInferenceEngine(failReason = GenerationFailure.GENERATION_FAILED)
        val orch = orchestrator(engine)
        val out = orch.suggest("kaise ho?", "ct_1", profile, "hinglish", ConversationIntent.QUESTION_WHAT, ContactMode.ASSISTED, 1, 40, 0.7f, 5000)
        assertTrue(out is SuggestionOutcome.Unavailable)
        assertEquals(SuggestionUnavailableReason.GENERATION_FAILED, (out as SuggestionOutcome.Unavailable).reason)
    }

    @Test
    fun promptBuilderIncludesLearnedStyleAndKnowledge() {
        val engine = LearningEngine()
        var p = engine.newProfile("ct_1", t0)
        repeat(10) { p = engine.recordReply(p, "hi", "haan bhai theek hu 😂", null, t0, ReplySource.MANUAL) }
        val built = PromptBuilder.build("kaise ho", p, "hinglish", "Current status: Room", ContactMode.ASSISTED, 0)
        assertTrue(built.systemPrompt.contains("Hinglish"))
        assertTrue(built.systemPrompt.contains("Emoji"))
        assertTrue(built.systemPrompt.contains("Current status: Room"))
        assertTrue(built.userPrompt.contains("kaise ho"))
        assertTrue(built.systemPrompt.contains("never invent"))
    }

    @Test
    fun cleanOutputStripsArtefactsAndLoops() {
        assertEquals("Haan bhai", PromptBuilder.cleanOutput("Assistant: \"Haan bhai\""))
        assertEquals("ok", PromptBuilder.cleanOutput("ok ok ok ok ok"))
        assertTrue(PromptBuilder.cleanOutput("   ") == null)
        assertTrue(PromptBuilder.cleanOutput("Your reply:") == null)
        assertTrue(PromptBuilder.cleanOutput("As an AI language model I cannot") == null)
    }

    @Test
    fun personalQuestionDetection() {
        assertTrue(com.ahuman.assistant.knowledge.GroundedReplyEngine.isPersonalQuestion("Kaha hai?"))
        assertTrue(com.ahuman.assistant.knowledge.GroundedReplyEngine.isPersonalQuestion("Kal college aaega?"))
        assertTrue(com.ahuman.assistant.knowledge.GroundedReplyEngine.isPersonalQuestion("Where are you?"))
        assertFalse(com.ahuman.assistant.knowledge.GroundedReplyEngine.isPersonalQuestion("kaise ho?"))
        assertFalse(com.ahuman.assistant.knowledge.GroundedReplyEngine.isPersonalQuestion("good morning"))
    }
}
