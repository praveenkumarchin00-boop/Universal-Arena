package ai.universalarena.inference

import android.content.Context
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject

/** Atomic app-private checkpoint store for the most recent Arena run. */
class ArenaSessionStore(private val directory: File) {
    constructor(context: Context) : this(File(context.filesDir, "arena-sessions"))
    data class Session(
        val task: String,
        val completedStages: Map<String, String>,
        val completed: Boolean,
        val updatedAt: Long,
    ) {
        val resumable: Boolean
            get() = !completed
    }

    private val file = File(directory, "latest.json")
    private val temporary = File(directory, "latest.json.tmp")

    @Synchronized
    fun begin(task: String) {
        require(task.isNotBlank())
        save(Session(task.trim(), emptyMap(), false, System.currentTimeMillis()))
    }

    @Synchronized
    fun checkpoint(task: String, stages: Map<String, String>) {
        save(Session(task, stages.toMap(), false, System.currentTimeMillis()))
    }

    @Synchronized
    fun complete(task: String, stages: Map<String, String>) {
        save(Session(task, stages.toMap(), true, System.currentTimeMillis()))
    }

    @Synchronized
    fun latest(): Session? = runCatching {
        if (!file.isFile) return null
        val json = JSONObject(file.readText())
        val saved = json.optJSONObject("stages") ?: JSONObject()
        val stages = STAGES.mapNotNull { role ->
            saved.optString(role).takeIf { it.isNotBlank() }?.let { role to it }
        }.toMap()
        Session(json.getString("task"), stages, json.optBoolean("completed"), json.optLong("updatedAt"))
    }.getOrNull()

    @Synchronized
    private fun save(session: Session) {
        check(directory.exists() || directory.mkdirs()) { "Could not create Arena session directory." }
        val stages = JSONObject()
        session.completedStages.forEach { (role, output) -> stages.put(role, output) }
        val json = JSONObject()
            .put("version", 1)
            .put("task", session.task)
            .put("stages", stages)
            .put("completed", session.completed)
            .put("updatedAt", session.updatedAt)
        temporary.writeText(json.toString())
        try {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        val STAGES = listOf("PLANNER", "SOLVER", "RED-TEAM REVIEWER", "JUDGE", "FINAL SYNTHESIS")
    }
}
