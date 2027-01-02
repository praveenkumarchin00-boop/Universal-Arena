package ai.universalarena.inference

import android.content.Context
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** App-private inventory of imported local models and per-role preferences. */
class ArenaModelRegistry(private val storageRoot: File, private val registryFile: File) {
    constructor(context: Context) : this(
        context.filesDir,
        File(context.filesDir, "arena-model-registry.json")
    )

    enum class Format { LITERTLM, GGUF, PTE, ONNX, UNKNOWN }
    enum class Role { PLANNER, SOLVER, RED_TEAM_REVIEWER, JUDGE, FINAL_SYNTHESIS }

    data class Model(
        val id: String,
        val name: String,
        val path: String,
        val format: Format,
        val sizeBytes: Long,
        val lastModified: Long,
    ) {
        val supportedByCurrentRuntime: Boolean
            get() = format == Format.LITERTLM || format == Format.GGUF
    }

    @Synchronized
    fun register(file: File): Model {
        val canonicalRoot = storageRoot.canonicalFile
        val canonical = file.canonicalFile
        require(canonical.isFile && canonical.canRead()) { "Model file must be readable." }
        require(canonical.parentFile == canonicalRoot) { "Model must be inside the app-private model storage." }
        val format = when (canonical.extension.lowercase()) {
            "litertlm" -> Format.LITERTLM
            "gguf" -> Format.GGUF
            "pte" -> Format.PTE
            "onnx" -> Format.ONNX
            else -> Format.UNKNOWN
        }
        val model = Model(
            id = sha256(canonical.absolutePath),
            name = canonical.nameWithoutExtension,
            path = canonical.absolutePath,
            format = format,
            sizeBytes = canonical.length(),
            lastModified = canonical.lastModified(),
        )
        val current = models().filterNot { it.id == model.id } + model
        write(current, assignments())
        return model
    }

    @Synchronized
    fun models(): List<Model> {
        if (!registryFile.isFile) return emptyList()
        return runCatching {
            val root = JSONObject(registryFile.readText())
            val array = root.optJSONArray("models") ?: JSONArray()
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val path = item.optString("path")
                val file = File(path)
                if (!file.isFile || file.canonicalFile.parentFile != storageRoot.canonicalFile) {
                    return@mapNotNull null
                }
                val format = runCatching { Format.valueOf(item.optString("format")) }.getOrDefault(Format.UNKNOWN)
                Model(
                    item.optString("id"), item.optString("name"), file.canonicalPath, format,
                    file.length(), file.lastModified()
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun assign(role: Role, modelId: String) {
        val selected = models().firstOrNull { it.id == modelId }
            ?: throw IllegalArgumentException("Selected model is not in the local registry.")
        require(selected.supportedByCurrentRuntime) {
            "Selected model format is not supported by an enabled runtime."
        }
        val updated = assignments().toMutableMap()
        updated[role] = modelId
        write(models(), updated)
    }

    @Synchronized
    fun assignAll(modelId: String) {
        val selected = models().firstOrNull { it.id == modelId }
            ?: throw IllegalArgumentException("Selected model is not in the local registry.")
        require(selected.supportedByCurrentRuntime) {
            "Selected model format is not supported by an enabled runtime."
        }
        write(models(), Role.values().associateWith { modelId })
    }

    @Synchronized
    fun modelFor(role: Role): Model? {
        val id = assignments()[role] ?: return null
        return models().firstOrNull { it.id == id }
    }

    @Synchronized
    fun roleAssignments(): Map<Role, String> = assignments()

    private fun assignments(): Map<Role, String> {
        if (!registryFile.isFile) return emptyMap()
        return runCatching {
            val objectValue = JSONObject(registryFile.readText()).optJSONObject("roles") ?: JSONObject()
            Role.values().mapNotNull { role ->
                objectValue.optString(role.name).takeIf { it.isNotBlank() }?.let { role to it }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun write(models: List<Model>, assignments: Map<Role, String>) {
        check(registryFile.parentFile?.exists() == true || registryFile.parentFile?.mkdirs() == true) {
            "Could not create model registry directory."
        }
        val modelArray = JSONArray()
        models.forEach { model ->
            modelArray.put(JSONObject()
                .put("id", model.id)
                .put("name", model.name)
                .put("path", model.path)
                .put("format", model.format.name))
        }
        val roles = JSONObject()
        assignments.forEach { (role, id) -> roles.put(role.name, id) }
        val temporary = File(registryFile.parentFile, registryFile.name + ".tmp")
        temporary.writeText(JSONObject().put("version", 1).put("models", modelArray).put("roles", roles).toString())
        try {
            Files.move(temporary.toPath(), registryFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), registryFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
