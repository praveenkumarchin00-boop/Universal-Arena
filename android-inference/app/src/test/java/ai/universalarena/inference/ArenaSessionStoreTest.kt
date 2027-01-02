package ai.universalarena.inference

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArenaSessionStoreTest {
    @Test
    fun persistsAndReloadsCompletedStageCheckpoints() {
        val directory = createTempDir(prefix = "arena-session-test-")
        try {
            val store = ArenaSessionStore(directory)
            store.begin("Investigate local inference")
            store.checkpoint(
                "Investigate local inference",
                mapOf("PLANNER" to "plan", "SOLVER" to "candidate")
            )

            val restored = ArenaSessionStore(directory).latest()

            assertNotNull(restored)
            assertEquals("Investigate local inference", restored?.task)
            assertEquals("plan", restored?.completedStages?.get("PLANNER"))
            assertEquals("candidate", restored?.completedStages?.get("SOLVER"))
            assertTrue(restored?.resumable == true)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun completedSessionIsNotResumable() {
        val directory = createTempDir(prefix = "arena-session-test-")
        try {
            val store = ArenaSessionStore(directory)
            store.complete("Done", ArenaSessionStore.STAGES.associateWith { "saved" })
            val restored = store.latest()
            assertNotNull(restored)
            assertTrue(restored?.completed == true)
            assertFalse(restored?.resumable == true)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun corruptedCheckpointIsIgnoredSafely() {
        val directory = createTempDir(prefix = "arena-session-test-")
        try {
            directory.mkdirs()
            File(directory, "latest.json").writeText("{not-json")
            assertEquals(null, ArenaSessionStore(directory).latest())
        } finally {
            directory.deleteRecursively()
        }
    }
}
