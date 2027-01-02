package ai.universalarena.inference

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.RejectedExecutionException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * MVP OpenAI-style HTTP adapter. It binds only to IPv4 loopback.
 * Chat completions currently support stream=false.
 */
class LoopbackApiServer(private val engine: LocalModelEngine, private val apiToken: String, private val onDiagnostic: (String) -> Unit = {}) : AutoCloseable {
    companion object {
        const val PORT = 8765
        private const val MAX_BODY_BYTES = 256 * 1024
        private const val MAX_HEADER_BYTES = 16 * 1024
    }

    @Volatile private var running = false
    private var server: ServerSocket? = null
    @Volatile private var clientExecutor = newClientExecutor()

    @Synchronized
    fun start(): String {
        if (running) return "http://127.0.0.1:" + PORT + "/v1"
        if (clientExecutor.isShutdown) clientExecutor = newClientExecutor()
        val socket = ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"))
        check(socket.inetAddress.isLoopbackAddress) { "Refusing a non-loopback bind." }
        server = socket
        running = true
        onDiagnostic("Socket bound; starting accept loop on 127.0.0.1:$PORT")
        Thread({
            onDiagnostic("Accept loop active; waiting for a client")
            while (running) {
                try {
                    val client = socket.accept()
                    onDiagnostic("Client accepted; queued for bounded handling")
                    try { clientExecutor.execute { handle(client) } }
                    catch (_: RejectedExecutionException) { try { client.close() } catch (_: Exception) {} }
                } catch (error: Exception) {
                    if (running) {
                        onDiagnostic("Accept loop error: ${error.javaClass.simpleName}: ${error.message}")
                        stop()
                    }
                }
            }
        }, "universal-loopback-api").apply { isDaemon = true }.start()
        return "http://127.0.0.1:" + PORT + "/v1"
    }

    @Synchronized
    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        server = null
        clientExecutor.shutdownNow()
    }

    private fun newClientExecutor() = ThreadPoolExecutor(
        4, 4, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(8),
        { task -> Thread(task, "universal-api-client").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 120_000
                val input = BufferedInputStream(client.getInputStream())
                client.tcpNoDelay = true
                val output = client.getOutputStream()
                val headerBytes = readHeaders(input) ?: run { onDiagnostic("Client closed before sending headers"); return }
                onDiagnostic("HTTP headers received (${headerBytes.size} bytes)")
                val headers = String(headerBytes, StandardCharsets.US_ASCII)
                val requestLine = headers.lineSequence().firstOrNull().orEmpty().split(' ')
                if (requestLine.size < 2) {
                    respond(output, 400, "Bad Request", JSONObject().put("error", "Invalid request line"))
                    return
                }
                val method = requestLine[0]
                val path = requestLine[1].substringBefore('?')
                if (path != "/health") {
                    val suppliedToken = Regex("(?im)^authorization:\\s*Bearer\\s+([^\\r\\n]+)")
                        .find(headers)?.groupValues?.get(1)?.trim().orEmpty()
                    val validToken = MessageDigest.isEqual(
                        suppliedToken.toByteArray(StandardCharsets.UTF_8),
                        apiToken.toByteArray(StandardCharsets.UTF_8)
                    )
                    onDiagnostic(if (validToken) "Bearer authentication passed for $method $path" else "Bearer authentication failed for $method $path")
                    if (!validToken) {
                        respond(output, 401, "Unauthorized", JSONObject().put("error", "Missing or invalid local API token"))
                        return
                    }
                }
                val transferEncoding = Regex("(?im)^transfer-encoding:\\s*([^\\r\\n]+)")
                    .find(headers)?.groupValues?.get(1)?.trim()
                if (!transferEncoding.isNullOrBlank()) {
                    respond(output, 400, "Bad Request", JSONObject().put("error", "Transfer-Encoding is not supported; send Content-Length."))
                    return
                }
                val contentLengthMatches = Regex("(?im)^content-length:\\s*([^\\r\\n]+)").findAll(headers).toList()
                if (contentLengthMatches.size > 1) {
                    respond(output, 400, "Bad Request", JSONObject().put("error", "Duplicate Content-Length headers are not allowed."))
                    return
                }
                val contentLengthHeader = contentLengthMatches.firstOrNull()?.groupValues?.get(1)?.trim()
                if (method == "POST" && contentLengthHeader == null) {
                    respond(output, 411, "Length Required", JSONObject().put("error", "Content-Length is required."))
                    return
                }
                val contentLength = contentLengthHeader?.toIntOrNull()
                if (contentLengthHeader != null && (contentLength == null || contentLength < 0)) {
                    respond(output, 400, "Bad Request", JSONObject().put("error", "Invalid Content-Length."))
                    return
                }
                val bodyLength = contentLength ?: 0
                if (bodyLength > MAX_BODY_BYTES) {
                    respond(output, 413, "Payload Too Large", JSONObject().put("error", "Request body exceeds limit"))
                    return
                }
                val body = ByteArray(bodyLength)
                var read = 0
                while (read < bodyLength) {
                    val count = input.read(body, read, bodyLength - read)
                    if (count < 0) break
                    read += count
                }
                onDiagnostic("HTTP request body received ($read/$bodyLength bytes)")
                if (read != bodyLength) {
                    respond(output, 400, "Bad Request", JSONObject().put("error", "Incomplete request body"))
                    return
                }

                when {
                    method == "GET" && path == "/health" -> {
                        onDiagnostic("Health request parsed; sending HTTP 200")
                        respond(output, 200, "OK",
                            JSONObject().put("status", "ok").put("bind", "127.0.0.1"))
                    }
                    method == "GET" && path == "/v1/models" -> {
                        val name = runBlocking { engine.modelName() }
                        val data = JSONArray()
                        if (name != null) {
                            data.put(JSONObject().put("id", name).put("object", "model").put("owned_by", "local"))
                        }
                        respond(output, 200, "OK", JSONObject().put("object", "list").put("data", data))
                    }
                    method == "POST" && path == "/v1/chat/completions" -> {
                        onDiagnostic("Chat completion request body parsed; validating options")
                        val request = JSONObject(String(body, StandardCharsets.UTF_8))
                        if (request.optBoolean("stream", false)) {
                            respond(output, 400, "Bad Request",
                                JSONObject().put("error", "Streaming SSE is not available in this MVP. Set stream=false."))
                            return
                        }
                        val messages = request.optJSONArray("messages") ?: JSONArray()
                        val prompt = (0 until messages.length()).mapNotNull { index ->
                            val item = messages.optJSONObject(index) ?: return@mapNotNull null
                            val role = item.optString("role", "user")
                            val text = item.opt("content")
                            if (text is String) role + ": " + text else null
                        }.joinToString("\n")
                        if (prompt.isBlank()) {
                            respond(output, 400, "Bad Request",
                                JSONObject().put("error", "messages must contain at least one text message"))
                            return
                        }
                        onDiagnostic("Checking loaded model for chat completion")
                        val model = runBlocking { engine.modelName() }
                        if (model == null) {
                            respond(output, 503, "Service Unavailable",
                                JSONObject().put("error", "No model is loaded in Universal Inference"))
                            return
                        }
                        onDiagnostic("Starting LiteRT-LM inference; waiting for model output")
                        val answer = runBlocking { engine.generateIsolated(prompt) }
                        onDiagnostic("LiteRT-LM inference completed (${answer.length} response characters)")
                        val choice = JSONObject()
                            .put("index", 0)
                            .put("message", JSONObject().put("role", "assistant").put("content", answer))
                            .put("finish_reason", "stop")
                        val response = JSONObject()
                            .put("id", "chatcmpl-universal-local")
                            .put("object", "chat.completion")
                            .put("model", model)
                            .put("choices", JSONArray().put(choice))
                        respond(output, 200, "OK", response)
                    }
                    else -> respond(output, 404, "Not Found", JSONObject().put("error", "Unknown endpoint"))
                }
            } catch (error: Throwable) {
                onDiagnostic("Client handler failed (${error.javaClass.simpleName})")
                try {
                    val output = BufferedOutputStream(client.getOutputStream())
                    respond(output, 500, "Internal Server Error",
                        JSONObject().put("error", "Local inference request failed."))
                } catch (_: Exception) {}
            }
        }
    }

    private fun readHeaders(input: BufferedInputStream): ByteArray? {
        // Read until the exact HTTP header terminator. A rolling four-byte
        // check avoids state-machine edge cases across arbitrary TCP reads.
        val bytes = ByteArrayOutputStream()
        var b0 = -1
        var b1 = -1
        var b2 = -1
        var b3 = -1
        while (bytes.size() < MAX_HEADER_BYTES) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else
                throw IllegalArgumentException("Connection closed before HTTP headers were complete")
            bytes.write(value)
            b0 = b1
            b1 = b2
            b2 = b3
            b3 = value
            if (b0 == 13 && b1 == 10 && b2 == 13 && b3 == 10) {
                return bytes.toByteArray()
            }
        }
        throw IllegalArgumentException("HTTP headers exceed size limit")
    }

    private fun respond(output: java.io.OutputStream, status: Int, reason: String, json: JSONObject) {
        val body = json.toString().toByteArray(StandardCharsets.UTF_8)
        val header = ("HTTP/1.1 " + status + " " + reason +
            "\r\nContent-Type: application/json; charset=utf-8" +
            "\r\nContent-Length: " + body.size +
            "\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n")
            .toByteArray(StandardCharsets.US_ASCII)
        // Write the complete HTTP response in one contiguous operation.
        val packet = ByteArray(header.size + body.size)
        System.arraycopy(header, 0, packet, 0, header.size)
        System.arraycopy(body, 0, packet, header.size, body.size)
        onDiagnostic("HTTP " + status + " response ready (" + packet.size + " bytes); attempting socket write")
        output.write(packet)
        onDiagnostic("HTTP " + status + " socket write returned; flushing response")
        output.flush()
        onDiagnostic("HTTP " + status + " response flush completed (" + packet.size + " bytes)")
    }
    override fun close() {
        stop()
    }
}
