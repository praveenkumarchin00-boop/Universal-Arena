package ai.universalarena.inference

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import fi.iki.elonen.NanoHTTPD

/**
 * OpenAI-compatible localhost adapter backed by NanoHTTPD.
 * The listener is explicitly bound to IPv4 loopback only.
 */
class LoopbackApiServer(
    private val engine: LocalModelEngine,
    private val apiToken: String,
    private val onDiagnostic: (String) -> Unit = {}
) : NanoHTTPD("127.0.0.1", PORT), AutoCloseable {

    companion object {
        const val PORT = 8765
        private const val MAX_BODY_BYTES = 256 * 1024
    }

    @Volatile private var started = false

    @Synchronized
    fun startServer(): String {
        if (started) return "http://127.0.0.1:$PORT/v1"
        try {
            start(SOCKET_READ_TIMEOUT, false)
            started = true
            onDiagnostic("NanoHTTPD listening on 127.0.0.1:$PORT")
        } catch (error: Exception) {
            started = false
            onDiagnostic("NanoHTTPD start failed: ${error.javaClass.simpleName}: ${error.message}")
            throw error
        }
        return "http://127.0.0.1:$PORT/v1"
    }

    @Synchronized
    override fun stop() {
        started = false
        super.stop()
        onDiagnostic("NanoHTTPD stopped")
    }

    override fun serve(session: IHTTPSession): Response {
        val method = session.method
        val path = session.uri.substringBefore('?')
        onDiagnostic("Request accepted: $method $path")

        return try {
            if (path != "/health" && !hasValidToken(session.headers["authorization"])) {
                onDiagnostic("Authentication rejected for $method $path")
                return jsonResponse(Response.Status.UNAUTHORIZED,
                    JSONObject().put("error", "Missing or invalid local API token"))
            }

            when {
                method == Method.GET && path == "/health" -> {
                    onDiagnostic("Health request handled")
                    jsonResponse(Response.Status.OK,
                        JSONObject().put("status", "ok").put("bind", "127.0.0.1"))
                }
                method == Method.GET && path == "/v1/models" -> {
                    val name = runBlocking { engine.modelName() }
                    val data = JSONArray()
                    if (name != null) {
                        data.put(JSONObject()
                            .put("id", name)
                            .put("object", "model")
                            .put("owned_by", "local"))
                    }
                    onDiagnostic("Model catalogue request handled; modelLoaded=${name != null}")
                    jsonResponse(Response.Status.OK,
                        JSONObject().put("object", "list").put("data", data))
                }
                method == Method.POST && path == "/v1/chat/completions" -> {
                    val contentLength = session.headers["content-length"]?.toLongOrNull() ?: 0L
                    if (contentLength > MAX_BODY_BYTES) {
                        return jsonResponse(Response.Status.PAYLOAD_TOO_LARGE,
                            JSONObject().put("error", "Request body exceeds limit"))
                    }
                    val files = HashMap<String, String>()
                    session.parseBody(files)
                    val rawBody = files["postData"].orEmpty()
                    if (rawBody.toByteArray(StandardCharsets.UTF_8).size > MAX_BODY_BYTES) {
                        return jsonResponse(Response.Status.PAYLOAD_TOO_LARGE,
                            JSONObject().put("error", "Request body exceeds limit"))
                    }
                    val request = JSONObject(rawBody)
                    if (request.optBoolean("stream", false)) {
                        return jsonResponse(Response.Status.BAD_REQUEST,
                            JSONObject().put("error", "Streaming SSE is not available. Set stream=false."))
                    }
                    val messages = request.optJSONArray("messages") ?: JSONArray()
                    val prompt = (0 until messages.length()).mapNotNull { index ->
                        val item = messages.optJSONObject(index) ?: return@mapNotNull null
                        val role = item.optString("role", "user")
                        val content = item.opt("content")
                        if (content is String) "$role: $content" else null
                    }.joinToString("\n")
                    if (prompt.isBlank()) {
                        return jsonResponse(Response.Status.BAD_REQUEST,
                            JSONObject().put("error", "messages must contain at least one text message"))
                    }
                    val model = runBlocking { engine.modelName() }
                        ?: return jsonResponse(Response.Status.SERVICE_UNAVAILABLE,
                            JSONObject().put("error", "No model is loaded in Universal Inference"))
                    onDiagnostic("Starting local inference")
                    val answer = runBlocking { engine.generateIsolated(prompt) }
                    onDiagnostic("Local inference completed (${answer.length} response characters)")
                    val choice = JSONObject()
                        .put("index", 0)
                        .put("message", JSONObject().put("role", "assistant").put("content", answer))
                        .put("finish_reason", "stop")
                    jsonResponse(Response.Status.OK,
                        JSONObject()
                            .put("id", "chatcmpl-universal-local")
                            .put("object", "chat.completion")
                            .put("model", model)
                            .put("choices", JSONArray().put(choice)))
                }
                else -> jsonResponse(Response.Status.NOT_FOUND,
                    JSONObject().put("error", "Unknown endpoint"))
            }
        } catch (error: Throwable) {
            onDiagnostic("Request failed: ${error.javaClass.simpleName}: ${error.message}")
            jsonResponse(Response.Status.INTERNAL_ERROR,
                JSONObject().put("error", error.message ?: "Local API request failed"))
        }
    }

    private fun hasValidToken(header: String?): Boolean {
        val supplied = header.orEmpty().trim()
        if (!supplied.startsWith("Bearer ", ignoreCase = true)) return false
        val token = supplied.substring(7).trim()
        return MessageDigest.isEqual(
            token.toByteArray(StandardCharsets.UTF_8),
            apiToken.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun jsonResponse(status: Response.IStatus, json: JSONObject): Response {
        return newFixedLengthResponse(status, "application/json", json.toString()).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("Connection", "close")
        }
    }

    override fun close() = stop()
}
