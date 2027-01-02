package ai.universalarena.inference

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArenaCoordinatorTest {
    @Test
    fun runsFiveRolesSequentiallyAndReturnsFinalAnswer() = runBlocking {
        val prompts = mutableListOf<String>()
        val coordinator = ArenaCoordinator(generate = { prompt ->
            prompts += prompt
            "stage-" + prompts.size
        })

        val result = coordinator.run("Explain local inference")

        assertEquals(5, prompts.size)
        assertTrue(prompts[0].contains("PLANNER"))
        assertTrue(prompts[1].contains("SOLVER"))
        assertTrue(prompts[2].contains("RED-TEAM REVIEWER"))
        assertTrue(prompts[3].contains("JUDGE"))
        assertTrue(prompts[4].contains("FINAL SYNTHESIS"))
        assertEquals("stage-5", result.answer)
        assertEquals("stage-1", result.plan)
    }

    @Test
    fun rejectsBlankTaskBeforeCallingModel() = runBlocking {
        var calls = 0
        val coordinator = ArenaCoordinator(generate = {
            calls += 1
            "unexpected"
        })

        try {
            coordinator.run("  ")
            throw AssertionError("Expected blank task to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertEquals(0, calls)
        }
    }

    @Test
    fun rejectsEmptyStageOutput() = runBlocking {
        var calls = 0
        val coordinator = ArenaCoordinator(generate = {
            calls += 1
            if (calls == 1) " " else "unexpected"
        })

        try {
            coordinator.run("Test failure handling")
            throw AssertionError("Expected empty stage output to fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("PLANNER"))
            assertEquals(1, calls)
        }
    }
}
