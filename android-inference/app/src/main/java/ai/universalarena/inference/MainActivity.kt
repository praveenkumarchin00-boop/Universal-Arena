package ai.universalarena.inference

import android.net.Uri
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.provider.OpenableColumns
import android.os.Bundle
import android.os.StatFs
import android.view.Gravity
import android.view.ViewGroup
import android.app.AlertDialog
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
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
    private lateinit var arenaButton: Button
    private lateinit var cancelArenaButton: Button
    private var arenaJob: Job? = null
    private lateinit var modelRegistry: ArenaModelRegistry
    private lateinit var roleModelsButton: Button
    private lateinit var arenaStore: ArenaSessionStore
    private lateinit var resumeArenaButton: Button
    private lateinit var apiToken: String

    private val openModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) importModel(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = LocalModelEngine(cacheDir)
        arenaStore = ArenaSessionStore(this)
        modelRegistry = ArenaModelRegistry(this)
        apiToken = getOrCreateApiToken()
        buildUi()
        status.text = "No model loaded. Import a .litertlm or .gguf model to begin."
        resumeArenaButton.isEnabled = arenaStore.latest()?.resumable == true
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
            text = "Import .litertlm / .gguf model"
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
        roleModelsButton = Button(this).apply {
            text = "Configure Arena role models"
            setOnClickListener { showRoleModelManager() }
        }
        root.addView(roleModelsButton)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(prompt)
        root.addView(sendButton)
        arenaButton = Button(this).apply {
            text = "Run Arena multi-pass review"
            isEnabled = false
            setOnClickListener { runArenaReview() }
        }
        root.addView(arenaButton)
        resumeArenaButton = Button(this).apply {
            text = "Resume last Arena run"
            isEnabled = false
            setOnClickListener { resumeArenaRun() }
        }
        root.addView(resumeArenaButton)
        cancelArenaButton = Button(this).apply {
            text = "Cancel Arena run"
            isEnabled = false
            setOnClickListener {
                arenaJob?.cancel(CancellationException("Cancelled by user"))
                status.text = "Cancelling Arena after the active inference call stops..."
            }
        }
        root.addView(cancelArenaButton)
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
                    val safeName = displayName.substringAfterLast('/').substringAfterLast(92.toChar())
                        .map { if (it.isISOControl()) '_' else it }.joinToString("").trim().take(120)
                    require(safeName.isNotBlank() && safeName != "." && safeName != "..") {
                        "Selected model has an invalid filename."
                    }
                    require(safeName.endsWith(".litertlm", ignoreCase = true) || safeName.endsWith(".gguf", ignoreCase = true)) {
                        "Unsupported model file. Choose a .litertlm or .gguf file."
                    }
                    val reserveBytes = 100L * 1024L * 1024L
                    val maxCopyBytes = (StatFs(filesDir.absolutePath).availableBytes - reserveBytes).coerceAtLeast(0L)
                    require(maxCopyBytes > 0L && (declaredSize < 0L || declaredSize <= maxCopyBytes)) {
                        "Not enough free storage to import this model safely. Free up space and retry."
                    }
                    val destination = File(filesDir, System.currentTimeMillis().toString() + "-" + safeName)
                    val temporary = File(filesDir, destination.name + ".importing")
                    try {
                        contentResolver.openInputStream(uri).use { input ->
                            requireNotNull(input) { "Could not open selected file." }
                            temporary.outputStream().buffered().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var copied = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    copied += count
                                    require(copied <= maxCopyBytes) {
                                        "Model exceeded available safe storage during import."
                                    }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        require(temporary.length() > 0L) { "The selected file is empty." }
                        check(temporary.renameTo(destination)) { "Could not finalize imported model file." }
                        destination
                    } finally {
                        if (temporary.exists()) temporary.delete()
                    }
                }
                selectedModel = file
                val registered = modelRegistry.register(file)
                if (modelRegistry.roleAssignments().isEmpty()) modelRegistry.assignAll(registered.id)
                status.text = "Imported model (" + (file.length() / (1024 * 1024)) + " MB). Tap Load model."
                loadButton.isEnabled = true
            } catch (error: CancellationException) {
                throw error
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
                arenaButton.isEnabled = true
            } catch (error: CancellationException) {
                throw error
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
                arenaButton.isEnabled = false
                loadButton.isEnabled = selectedModel?.exists() == true
            } catch (error: CancellationException) {
                throw error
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
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                runOnUiThread { transcript.append("\n[Error: " + (error.message ?: "unknown error") + "]\n") }
            } finally {
                sendButton.isEnabled = true
            }
        }
    }

    private fun runArenaReview() {
        val task = prompt.text.toString().trim()
        if (task.isEmpty()) { status.text = "Enter a task in the prompt box before starting Arena."; return }
        arenaStore.begin(task)
        startArena(task, emptyMap())
    }

    private fun resumeArenaRun() {
        val saved = arenaStore.latest() ?: return
        if (!saved.resumable) { resumeArenaButton.isEnabled = false; return }
        lifecycleScope.launch {
            val hasUsableModel = modelRegistry.models().any { it.supportedByCurrentRuntime } ||
                selectedModel?.exists() == true
            if (!hasUsableModel) {
                status.text = "Import a supported .litertlm or .gguf model before resuming."
            } else {
                startArena(saved.task, saved.completedStages)
            }
        }
    }
    private fun startArena(task: String, completedStages: Map<String, String>) {
        arenaButton.isEnabled = false
        resumeArenaButton.isEnabled = false
        sendButton.isEnabled = false
        cancelArenaButton.isEnabled = true
        arenaJob = lifecycleScope.launch {
            val stages = completedStages.toMutableMap()
            try {
                val result = ArenaCoordinator(
                    generate = { stagePrompt -> engine.generateIsolated(stagePrompt) },
                    generateForRole = { roleName, stagePrompt ->
                        val role = ArenaModelRegistry.Role.valueOf(roleName.replace(" ", "_").replace("-", "_").uppercase())
                        val configured = modelRegistry.modelFor(role)
                        val inventory = modelRegistry.models()
                        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        val memoryInfo = ActivityManager.MemoryInfo()
                        activityManager.getMemoryInfo(memoryInfo)
                        val preferredId = configured?.id ?: selectedModel?.let { selected ->
                            inventory.firstOrNull { it.path == selected.absolutePath }?.id
                        }
                        val fit = DeviceModelFitPolicy.choose(
                            inventory.map { model ->
                                DeviceModelFitPolicy.Candidate(
                                    model.id, model.sizeBytes, model.supportedByCurrentRuntime
                                )
                            },
                            preferredId,
                            memoryInfo.availMem
                        ) ?: error(
                            "No registered model passes the conservative memory-fit check. " +
                                "Close other apps or import a smaller supported model."
                        )
                        val selected = inventory.firstOrNull { it.id == fit.candidateId }
                            ?: error("The selected model disappeared from the local registry.")
                        val file = File(selected.path)
                        require(file.extension.equals("litertlm", ignoreCase = true) || file.extension.equals("gguf", ignoreCase = true)) {
                            "No enabled runtime can load " + file.name + "."
                        }
                        engine.load(file)
                        engine.generateIsolated(stagePrompt)
                    }
                )
                    .run(task, completedStages, onStageCompleted = { role, output ->
                        stages[role] = output
                        arenaStore.checkpoint(task, stages)
                    }, onStageStarted = { role ->
                        status.text = "Arena stage: " + role + " (" + stages.size + "/5 completed)"
                    })
                arenaStore.complete(task, stages)
                transcript.append("\n\n=== UNIVERSAL-ARENA FINAL ===\n" + result.answer + "\n")
                status.text = "Arena completed successfully. Checkpoints saved locally."
            } catch (error: CancellationException) {
                status.text = "Arena paused/cancelled. Completed stages are saved."
                throw error
            } catch (error: Throwable) {
                status.text = "Arena stopped: " + (error.message ?: error.javaClass.simpleName)
            } finally {
                arenaJob = null
                cancelArenaButton.isEnabled = false
                arenaButton.isEnabled = engine.isLoaded()
                resumeArenaButton.isEnabled = arenaStore.latest()?.resumable == true
                sendButton.isEnabled = engine.isLoaded()
            }
        }
    }
    private fun showRoleModelManager() {
        val models = modelRegistry.models()
        if (models.isEmpty()) {
            status.text = "Import a local .litertlm or .gguf model first."
            return
        }
        val roles = ArenaModelRegistry.Role.values()
        val roleChoices = listOf("ALL ROLES (same model)") + roles.map { role ->
            val assigned = modelRegistry.modelFor(role)?.name ?: "unassigned"
            role.name.replace('_', ' ') + " - " + assigned
        }
        AlertDialog.Builder(this)
            .setTitle("Configure Arena model routing")
            .setItems(roleChoices.toTypedArray()) { _, choiceIndex ->
                val selectedRole = if (choiceIndex == 0) null else roles[choiceIndex - 1]
                val options = models.map { model ->
                    model.name + " - " + model.format.name +
                        if (model.supportedByCurrentRuntime) " (supported)" else " (not supported yet)"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(if (selectedRole == null) "Model for all Arena roles" else "Model for " + selectedRole.name.replace('_', ' '))
                    .setItems(options) { _, modelIndex ->
                        val model = models[modelIndex]
                        if (!model.supportedByCurrentRuntime) {
                            status.text = model.format.name + " is registered but not executable in this build."
                        } else {
                            if (selectedRole == null) modelRegistry.assignAll(model.id)
                            else modelRegistry.assign(selectedRole, model.id)
                            status.text = "Assigned " + model.name + ". Models load sequentially to limit RAM use."
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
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
                val address = apiServer!!.start()
                apiButton.text = "Stop localhost API"
                copyTokenButton.isEnabled = true
                apiTestButton.isEnabled = true
                status.text = "Private API listening on " + address + ". Token length: " + apiToken.length + " characters. Copy the bearer token for your local client."
            } catch (error: CancellationException) {
                throw error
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
        status.text = "Running in-app API test. This may take up to two minutes..."
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val connection = (URL("http://127.0.0.1:8765/v1/chat/completions").openConnection() as HttpURLConnection)
                    try {
                        connection.requestMethod = "POST"
                        connection.connectTimeout = 10_000
                        connection.readTimeout = 120_000
                        connection.doOutput = true
                        connection.setRequestProperty("Authorization", "Bearer " + apiToken)
                        connection.setRequestProperty("Content-Type", "application/json")
                        val body = """{"model":"Qwen3-0.6B","messages":[{"role":"user","content":"Reply with exactly: local inference works"}],"stream":false}"""
                        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                        val code = connection.responseCode
                        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                        "HTTP $code\\n$response"
                    } finally {
                        connection.disconnect()
                    }
                }
                status.text = "In-app API test finished:\\n" + result
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                status.text = "In-app API test failed: " + (error.message ?: error.javaClass.simpleName)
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
