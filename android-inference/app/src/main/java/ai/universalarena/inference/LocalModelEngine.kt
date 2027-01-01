package ai.universalarena.inference

import ai.universalarena.inference.llamacpp.LlamaCppEngine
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

/** Owns one local inference backend at a time. */
class LocalModelEngine(private val cacheDirectory: File) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "universal-inference").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var llamaEngine: LlamaCppEngine? = null
    private var loadedPath: String? = null

    suspend fun load(modelFile: File) = withContext(dispatcher) {
        require(modelFile.isFile && modelFile.canRead()) { "Choose a readable model file." }
        val isGguf = modelFile.extension.equals("gguf", ignoreCase = true)
        val isLiteRt = modelFile.extension.equals("litertlm", ignoreCase = true)
        require(isGguf || isLiteRt) { "Supported formats currently: .litertlm and .gguf." }
        if (loadedPath == modelFile.absolutePath &&
            ((isGguf && llamaEngine != null) || (isLiteRt && engine != null))) return@withContext
        releaseOnOwnerThread()

        if (isGguf) {
            val candidate = LlamaCppEngine()
            try {
                candidate.load(modelFile, 512)
                llamaEngine = candidate
                loadedPath = modelFile.absolutePath
            } catch (error: Throwable) {
                candidate.close()
                throw error
            }
            return@withContext
        }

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
            conversation?.let { active ->
                try { active.close() } catch (closeError: Throwable) { error.addSuppressed(closeError) }
            }
            conversation = null
            engine = null
            loadedPath = null
            try { candidate.close() } catch (closeError: Throwable) { error.addSuppressed(closeError) }
            throw error
        }
    }

    suspend fun isLoaded(): Boolean = withContext(dispatcher) {
        val gguf = llamaEngine
        if (gguf != null) gguf.isLoaded() else engine != null && conversation != null
    }

    suspend fun modelName(): String? = withContext(dispatcher) {
        loadedPath?.let { path -> File(path).nameWithoutExtension.let { name -> name.substringAfter("-", name) } }
    }

    suspend fun generate(prompt: String, onChunk: (String) -> Unit = {}): String =
        withContext(dispatcher) {
            require(prompt.isNotBlank()) { "Prompt cannot be empty." }
            val gguf = llamaEngine
            if (gguf != null) {
                val result = StringBuilder()
                gguf.generate(prompt).collect { chunk -> result.append(chunk); onChunk(chunk) }
                return@withContext result.toString()
            }
            val active = conversation ?: error("No model is loaded.")
            val result = StringBuilder()
            active.sendMessageAsync(prompt).collect { chunk ->
                val text = chunk.toString()
                result.append(text)
                onChunk(text)
            }
            result.toString()
        }

    /** Each API request gets a fresh LiteRT conversation; GGUF cache is cleared after each generation. */
    suspend fun generateIsolated(prompt: String): String = withContext(dispatcher) {
        require(prompt.isNotBlank()) { "Prompt cannot be empty." }
        val gguf = llamaEngine
        if (gguf != null) {
            val result = StringBuilder()
            gguf.generate(prompt).collect { result.append(it) }
            return@withContext result.toString()
        }
        val activeEngine = engine ?: error("No model is loaded.")
        val isolated = activeEngine.createConversation(newConversationConfig())
        try {
            val result = StringBuilder()
            isolated.sendMessageAsync(prompt).collect { chunk -> result.append(chunk.toString()) }
            result.toString()
        } finally { isolated.close() }
    }

    private fun newConversationConfig() = ConversationConfig(
        systemInstruction = Contents.of("You are a helpful assistant. Be accurate and explain uncertainty."),
        samplerConfig = SamplerConfig(topK = 10, topP = 0.95, temperature = 0.2),
        maxOutputToken = 1024
    )

    suspend fun unload() = withContext(dispatcher) { releaseOnOwnerThread() }

    private fun releaseOnOwnerThread() {
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
        llamaEngine?.close()
        llamaEngine = null
        loadedPath = null
    }

    override fun close() {
        try { runBlocking(dispatcher) { releaseOnOwnerThread() } }
        finally { dispatcher.close(); executor.shutdown() }
    }
}