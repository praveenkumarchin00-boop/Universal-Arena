package ai.universalarena.inference.llamacpp

import java.io.Closeable
import java.io.File
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import ai.universalarena.inference.llamacpp.internal.LlamaNative

/** Public adapter used by the Arena app; GGUF inference stays on-device. */
class LlamaCppEngine : Closeable {
    private val native = LlamaNative()
    suspend fun load(modelFile: File, maxTokens: Int = 512) {
        require(modelFile.isFile && modelFile.canRead()) { "Choose a readable GGUF file." }
        native.load(modelFile.absolutePath, maxTokens)
    }
    suspend fun isLoaded(): Boolean = native.isLoaded()
    fun generate(prompt: String): Flow<String> = native.generate(prompt)
    suspend fun unload() = native.unload()
    override fun close() = native.close()
}