package ai.universalarena.inference.llamacpp.internal

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.concurrent.Executors

/** GGUF adapter. Native handles and all llama.cpp calls are confined to one thread. */
internal class LlamaNative : Closeable {
    private val dispatcher: CoroutineDispatcher =
        Executors.newSingleThreadExecutor { r -> Thread(r, "arena-llama-native") }.asCoroutineDispatcher()
    private var model = 0L
    private var context = 0L
    private var batch = 0L
    private var sampler = 0L
    private var initialized = false
    private var outputLimit = 512

    private external fun log_to_android()
    private external fun load_model(filename: String): Long
    private external fun free_model(model: Long)
    private external fun new_context(model: Long): Long
    private external fun free_context(context: Long)
    private external fun backend_init(numa: Boolean)
    private external fun backend_free()
    private external fun new_batch(nTokens: Int, embd: Int, nSeqMax: Int): Long
    private external fun free_batch(batch: Long, nTokens: Int)
    private external fun new_sampler(topK: Int, topP: Float, temp: Float): Long
    private external fun free_sampler(sampler: Long)
    private external fun completion_init(context: Long, batch: Long, text: String, formatChat: Boolean, nLen: Int, promptTokenSize: IntArray): Int
    private external fun completion_loop(context: Long, batch: Long, sampler: Long, nLen: Int, ncur: IntVar): String?
    private external fun kv_cache_clear(context: Long)

    suspend fun load(path: String, maxTokens: Int = 512) = withContext(dispatcher) {
        require(path.endsWith(".gguf", ignoreCase = true)) { "llama.cpp accepts GGUF model files." }
        require(maxTokens in 1..1024) { "GGUF maxTokens must be between 1 and 1024." }
        check(model == 0L) { "A GGUF model is already loaded." }
        System.loadLibrary("universal-llama-android")
        if (!initialized) { log_to_android(); backend_init(false); initialized = true }
        try {
            model = load_model(path).also { check(it != 0L) { "llama.cpp model load failed." } }
            context = new_context(model).also { check(it != 0L) { "llama.cpp context creation failed." } }
            batch = new_batch(4096, 0, 1).also { check(it != 0L) { "llama.cpp batch allocation failed." } }
            sampler = new_sampler(40, 0.95f, 0.2f).also { check(it != 0L) { "llama.cpp sampler creation failed." } }
            outputLimit = maxTokens
        } catch (t: Throwable) { releaseHandles(); throw t }
    }

    fun generate(prompt: String): Flow<String> = flow {
        require(prompt.isNotBlank()) { "Prompt cannot be empty." }
        check(model != 0L && context != 0L && batch != 0L && sampler != 0L) { "No GGUF model is loaded." }
        val promptTokens = intArrayOf(0)
        val initial = completion_init(context, batch, prompt, false, 0, promptTokens)
        check(initial > 0) { "Prompt could not be evaluated by llama.cpp." }
        val generationLimit = (initial + outputLimit).coerceAtMost(2048)
        val cursor = IntVar(initial)
        try {
            while (cursor.value <= generationLimit) {
                val chunk = completion_loop(context, batch, sampler, generationLimit, cursor) ?: break
                if (chunk.isNotEmpty()) emit(chunk)
            }
        } finally { kv_cache_clear(context) }
    }.flowOn(dispatcher)

    suspend fun isLoaded(): Boolean = withContext(dispatcher) {
        model != 0L && context != 0L && batch != 0L && sampler != 0L
    }

    suspend fun unload() = withContext(dispatcher) { releaseHandles() }

    private fun releaseHandles() {
        if (sampler != 0L) { free_sampler(sampler); sampler = 0L }
        if (batch != 0L) { free_batch(batch, 4096); batch = 0L }
        if (context != 0L) { free_context(context); context = 0L }
        if (model != 0L) { free_model(model); model = 0L }
    }

    /**
     * LocalModelEngine calls this from its own serialized dispatcher, which is
     * distinct from this adapter's native dispatcher. Marshal every JNI handle
     * release and backend shutdown onto the same thread used for load/generate.
     */
    override fun close() {
        try {
            runBlocking(dispatcher) {
                releaseHandles()
                if (initialized) { backend_free(); initialized = false }
            }
        } finally {
            (dispatcher as? Closeable)?.close()
        }
    }

    private class IntVar(@Volatile var value: Int) { fun inc() { value += 1 } }
}