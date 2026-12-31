package ai.universalarena.inference

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Owns one LiteRT-LM Engine and Conversation on one dedicated thread. */
class LocalModelEngine(private val cacheDirectory: File) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "universal-inference").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    // All fields below are accessed only on dispatcher.
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var loadedPath: String? = null

    suspend fun load(modelFile: File) = withContext(dispatcher) {
        require(modelFile.isFile && modelFile.canRead()) { "Choose a readable model file." }
        require(modelFile.extension.equals("litertlm", ignoreCase = true)) {
            "This runtime accepts .litertlm files only. GGUF requires the separate llama.cpp adapter."
        }
        if (loadedPath == modelFile.absolutePath && engine != null) return@withContext
        releaseOnOwnerThread()
        val candidate = Engine(
            EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(),
                cacheDir = cacheDirectory.absolutePath
            )
        )
        try {
            candidate.initialize()
            engine = candidate
            conversation = candidate.createConversation(newConversationConfig())
            loadedPath = modelFile.absolutePath
        } catch (error: Throwable) {
            // LiteRT-LM requires that an Engine whose initialize() failed is not closed.
            engine = null
            conversation = null
            loadedPath = null
            throw error
        }
    }

    suspend fun isLoaded(): Boolean = withContext(dispatcher) {
        engine != null && conversation != null
    }

    suspend fun modelName(): String? = withContext(dispatcher) {
        loadedPath?.let { path -> File(path).nameWithoutExtension.let { name -> name.substringAfter("-", name) } }
    }

    suspend fun generate(prompt: String, onChunk: (String) -> Unit = {}): String =
        withContext(dispatcher) {
            require(prompt.isNotBlank()) { "Prompt cannot be empty." }
            val active = conversation
                ?: error("No model is loaded. Import a .litertlm model and load it first.")
            val result = StringBuilder()
            active.sendMessageAsync(prompt).collect { chunk ->
                val text = chunk.toString()
                result.append(text)
                onChunk(text)
            }
            result.toString()
        }

    /**
     * Stateless request path for OpenAI-compatible clients such as Universal-Arena.
     * Each request gets a fresh conversation so competitors cannot see earlier prompts.
     */
    suspend fun generateIsolated(prompt: String): String = withContext(dispatcher) {
        require(prompt.isNotBlank()) { "Prompt cannot be empty." }
        val activeEngine = engine ?: error("No model is loaded.")
        val isolated = activeEngine.createConversation(newConversationConfig())
        try {
            val result = StringBuilder()
            isolated.sendMessageAsync(prompt).collect { chunk -> result.append(chunk.toString()) }
            result.toString()
        } finally {
            isolated.close()
        }
    }

    private fun newConversationConfig() = ConversationConfig(
        systemInstruction = Contents.of(
            "You are a helpful assistant. Be accurate and explain uncertainty."
        ),
        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
        maxOutputToken = 1024
    )

    suspend fun unload() = withContext(dispatcher) { releaseOnOwnerThread() }

    private fun releaseOnOwnerThread() {
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
        loadedPath = null
    }

    override fun close() {
        try {
            runBlocking(dispatcher) { releaseOnOwnerThread() }
        } finally {
            dispatcher.close()
            executor.shutdown()
        }
    }
}
