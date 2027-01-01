package ai.universalarena.inference

import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.provider.OpenableColumns
import android.os.Bundle
import android.os.StatFs
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var engine: LocalModelEngine
    private var apiServer: LoopbackApiServer? = null
    private var selectedModel: File? = null
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var prompt: EditText
    private lateinit var loadButton: Button
    private lateinit var unloadButton: Button
    private lateinit var sendButton: Button
    private lateinit var apiButton: Button
    private lateinit var copyTokenButton: Button
    private lateinit var regenerateTokenButton: Button
    private lateinit var apiTestButton: Button
    private lateinit var apiToken: String

    private val openModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = LocalModelEngine(cacheDir)
        apiToken = getOrCreateApiToken()
        buildUi()
        status.text = "No model loaded. Import a .litertlm model to begin."
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 20)
        }
        val title = TextView(this).apply {
            text = "Universal Inference"
            textSize = 24f
        }
        status = TextView(this).apply {
            textSize = 14f
            setPadding(0, 12, 0, 12)
        }
        val importButton = Button(this).apply {
            text = "Import .litertlm model"
            setOnClickListener { openModel.launch(arrayOf("*/*")) }
        }
        loadButton = Button(this).apply {
            text = "Load model (CPU)"
            isEnabled = false
            setOnClickListener { loadSelectedModel() }
        }
        unloadButton = Button(this).apply {
            text = "Unload model"
            isEnabled = false
            setOnClickListener { unloadModel() }
        }
        transcript = TextView(this).apply {
            textSize = 15f
            setTextIsSelectable(true)
            text = "Local chat output will appear here."
        }
        val scroll = ScrollView(this).apply { addView(transcript) }
        prompt = EditText(this).apply {
            hint = "Ask your local model..."
            minLines = 2
            gravity = Gravity.TOP
        }
        sendButton = Button(this).apply {
            text = "Send"
            isEnabled = false
            setOnClickListener { sendPrompt() }
        }
        apiButton = Button(this).apply {
            text = "Start localhost API"
            setOnClickListener { toggleApi() }
        }
        copyTokenButton = Button(this).apply {
            text = "Copy API token"
            isEnabled = false
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Universal Inference API token", apiToken))
                status.text = "API token copied (${apiToken.length} characters). Keep it private."
            }
        }
        root.addView(title)
        root.addView(status)
        root.addView(importButton)
        root.addView(loadButton)
        root.addView(unloadButton)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(prompt)
        root.addView(sendButton)
        root.addView(apiButton)
        root.addView(copyTokenButton)
        apiTestButton = Button(this).apply {
            text = "Test local API (no token copying)"
            isEnabled = false
            setOnClickListener { runApiSelfTest() }
        }
        root.addView(apiTestButton)
        regenerateTokenButton = Button(this).apply {
            text = "Regenerate API token"
            setOnClickListener { regenerateApiToken() }
        }
        root.addView(regenerateTokenButton)
        setContentView(root)
    }

    private fun importModel(uri: Uri) {
        lifecycleScope.launch {
            status.text = "Importing model..."
            loadButton.isEnabled = false
            try {
                val file = withContext(Dispatchers.IO) {
                    val metadata = contentResolver.query(
                        uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            Pair(cursor.getString(0), if (cursor.isNull(1)) -1L else cursor.getLong(1))
                        } else null
                    }
                    val displayName = metadata?.first ?: "model.litertlm"
                    val declaredSize = metadata?.second ?: -1L
                    val safeName = displayName.substringAfterLast('/')
                    require(safeName.endsWith(".litertlm", ignoreCase = true)) {
                        "Selected file is not a .litertlm model. GGUF files need the llama.cpp runtime."
                    }
                    val availableBytes = StatFs(filesDir.absolutePath).availableBytes
                    if (declaredSize > 0L) {
                        require(availableBytes > declaredSize + 100L * 1024L * 1024L) {
                            "Not enough free storage to import this model safely. Free up space and retry."
                        }
                    }
                    val destination = File(filesDir, System.currentTimeMillis().toString() + "-" + safeName)
                    val temporary = File(filesDir, destination.name + ".importing")
                    contentResolver.openInputStream(uri).use { input ->
                        requireNotNull(input) { "Could not open selected file." }
                        temporary.outputStream().use { output -> input.copyTo(output) }
                    }
                    require(temporary.length() > 0L) { "The selected file is empty." }
                    check(temporary.renameTo(destination)) { "Could not finalize imported model file." }
                    destination
                }
                selectedModel = file
                status.text = "Imported model (" + (file.length() / (1024 * 1024)) + " MB). Tap Load model."
                loadButton.isEnabled = true
            } catch (error: Throwable) {
                status.text = "Import failed: " + (error.message ?: "unknown error")
            }
        }
    }

    private fun loadSelectedModel() {
        val file = selectedModel ?: return
        loadButton.isEnabled = false
        status.text = "Loading model on CPU. First load may take a while..."
        lifecycleScope.launch {
            try {
                engine.load(file)
                status.text = "Model ready: " + file.nameWithoutExtension + ". Runs locally on this device."
                sendButton.isEnabled = true
                unloadButton.isEnabled = true
            } catch (error: Throwable) {
                status.text = "Model load failed: " + (error.message ?: "unknown error")
                loadButton.isEnabled = true
            }
        }
    }

    private fun unloadModel() {
        sendButton.isEnabled = false
        unloadButton.isEnabled = false
        status.text = "Unloading model and releasing memory..."
        lifecycleScope.launch {
            try {
                engine.unload()
                status.text = "Model unloaded. Model memory has been released."
                loadButton.isEnabled = selectedModel?.exists() == true
            } catch (error: Throwable) {
                status.text = "Unload failed: " + (error.message ?: "unknown error")
                unloadButton.isEnabled = true
            }
        }
    }

    private fun sendPrompt() {
        val text = prompt.text.toString().trim()
        if (text.isEmpty()) return
        sendButton.isEnabled = false
        transcript.append("\n\nYou: " + text + "\nAssistant: ")
        prompt.text.clear()
        lifecycleScope.launch {
            try {
                engine.generate(text) { chunk ->
                    runOnUiThread { transcript.append(chunk) }
                }
                runOnUiThread { transcript.append("\n") }
            } catch (error: Throwable) {
                runOnUiThread { transcript.append("\n[Error: " + (error.message ?: "unknown error") + "]\n") }
            } finally {
                sendButton.isEnabled = true
            }
        }
    }

    private fun createApiToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { value ->
            (value.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }

    private fun getOrCreateApiToken(): String {
        val preferences = getSharedPreferences("local_api", MODE_PRIVATE)
        preferences.getString("token", null)?.let { return it }
        val token = createApiToken()
        preferences.edit().putString("token", token).apply()
        return token
    }

    private fun regenerateApiToken() {
        apiServer?.close()
        apiServer = null
        apiButton.text = "Start localhost API"
        copyTokenButton.isEnabled = false
        apiTestButton.isEnabled = false
        apiToken = createApiToken()
        getSharedPreferences("local_api", MODE_PRIVATE).edit().putString("token", apiToken).apply()
        status.text = "API token regenerated (" + apiToken.length + " characters). Start the localhost API and copy the new token."
    }

    private fun toggleApi() {
        if (apiServer == null) {
            try {
                apiServer = LoopbackApiServer(engine, apiToken) { message ->
                    runOnUiThread {
                        val lines = (status.text.toString() + "\nAPI diagnostic: " + message)
                            .lines()
                            .takeLast(12)
                        status.text = lines.joinToString("\n")
                    }
                }
                val address = apiServer!!.startServer()
                apiButton.text = "Stop localhost API"
                copyTokenButton.isEnabled = true
                apiTestButton.isEnabled = true
                status.text = "Private API listening on " + address + ". Token length: " + apiToken.length + " characters. Copy the bearer token for your local client."
            } catch (error: Throwable) {
                apiServer?.close()
                apiServer = null
                status.text = "Could not start API: " + (error.message ?: "unknown error")
            }
        } else {
            apiServer?.close()
            apiServer = null
            apiButton.text = "Start localhost API"
            copyTokenButton.isEnabled = false
            apiTestButton.isEnabled = false
            status.text = "Local API stopped."
        }
    }


    /**
     * Exercises the same localhost HTTP endpoint as an external client, but
     * keeps the bearer token inside the app. No clipboard or Termux needed.
     */
    private fun runApiSelfTest() {
        apiTestButton.isEnabled = false
        status.text = "Running staged API diagnostics..."
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    fun request(
                        path: String,
                        method: String = "GET",
                        body: String? = null,
                        authenticated: Boolean = false
                    ): Pair<Int, String> {
                        val connection = URL("http://127.0.0.1:8765$path")
                            .openConnection() as HttpURLConnection
                        try {
                            connection.requestMethod = method
                            connection.connectTimeout = 5_000
                            connection.readTimeout = if (path == "/v1/chat/completions") 120_000 else 5_000
                            connection.setRequestProperty("Accept", "application/json")
                            if (authenticated) {
                                connection.setRequestProperty("Authorization", "Bearer $apiToken")
                            }
                            if (body != null) {
                                connection.doOutput = true
                                connection.setRequestProperty("Content-Type", "application/json")
                                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                            }
                            val code = connection.responseCode
                            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                            return code to response
                        } finally {
                            connection.disconnect()
                        }
                    }

                    val report = StringBuilder()
                    val health = request("/health")
                    report.append("1. HTTP health: ").append(health.first).append(" ").append(health.second).append("\n")
                    if (health.first != 200) {
                        report.append("STOP: HTTP transport/health endpoint failed. Model inference was not attempted.")
                        return@withContext report.toString()
                    }

                    val models = request("/v1/models", authenticated = true)
                    report.append("2. Authenticated model catalogue: HTTP ").append(models.first).append("\n")
                    if (models.first != 200) {
                        report.append(models.second.take(800))
                        return@withContext report.toString()
                    }
                    val modelData = JSONObject(models.second).optJSONArray("data")
                    if (modelData == null || modelData.length() == 0) {
                        report.append("Transport and authentication passed, but no model is loaded. Inference was skipped.")
                        return@withContext report.toString()
                    }
                    report.append("Loaded model: ")
                        .append(modelData.optJSONObject(0)?.optString("id", "unknown"))
                        .append("\n")

                    val body = """{"model":"Qwen3-0.6B","messages":[{"role":"user","content":"Reply with exactly: local inference works"}],"stream":false}"""
                    val completion = request(
                        "/v1/chat/completions",
                        method = "POST",
                        body = body,
                        authenticated = true
                    )
                    report.append("3. Authenticated inference: HTTP ").append(completion.first).append("\n")
                    report.append(completion.second.take(1200))
                    report.toString()
                }
                status.text = "API diagnostic results:\n$result"
            } catch (error: Throwable) {
                status.text = "API diagnostic failed: " + (error.message ?: error.javaClass.simpleName)
            } finally {
                apiTestButton.isEnabled = apiServer != null
            }
        }
    }

    override fun onDestroy() {
        apiServer?.close()
        engine.close()
        super.onDestroy()
    }
}
