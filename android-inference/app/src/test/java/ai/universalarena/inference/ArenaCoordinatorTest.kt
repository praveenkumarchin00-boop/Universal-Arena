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

    @Test
    fun keepsEveryStagePromptWithinConfiguredLimit() = runBlocking {
        val prompts = mutableListOf<String>()
        val coordinator = ArenaCoordinator(
            generate = { prompt ->
                prompts += prompt
                "ok"
            },
            maxPromptChars = 1_024,
        )

        coordinator.run("x".repeat(20_000))

        assertEquals(5, prompts.size)
        assertTrue(prompts.all { it.length <= 1_024 })
    }

    @Test
    fun routesEachArenaStageThroughRoleAwareGenerator() = runBlocking {
        val roles = mutableListOf<String>()
        val coordinator = ArenaCoordinator(
            generate = { "fallback" },
            generateForRole = { role, _ -> roles += role; "output-" + role },
        )
        val result = coordinator.run("Role routing test")
        assertEquals(listOf("PLANNER", "SOLVER", "RED-TEAM REVIEWER", "JUDGE", "FINAL SYNTHESIS"), roles)
        assertTrue(result.answer.contains("FINAL SYNTHESIS"))
    }
    @Test
    fun reportsStageStartOrder() = runBlocking {
        val started = mutableListOf<String>()
        ArenaCoordinator(generate = { "ok" }).run(
            "Progress test",
            onStageStarted = { role -> started += role },
        )
        assertEquals(listOf("PLANNER", "SOLVER", "RED-TEAM REVIEWER", "JUDGE", "FINAL SYNTHESIS"), started)
    }
    @Test
    fun resumesFromSavedStagesWithoutRepeatingThem() = runBlocking {
        val prompts = mutableListOf<String>()
        val saved = mapOf("PLANNER" to "saved-plan", "SOLVER" to "saved-candidate")
        val coordinator = ArenaCoordinator(generate = { prompt -> prompts += prompt; "new-stage" })
        val result = coordinator.run("Resume this task", saved)
        assertEquals(3, prompts.size)
        assertTrue(prompts[0].contains("RED-TEAM REVIEWER"))
        assertEquals("saved-plan", result.plan)
        assertEquals("saved-candidate", result.candidate)
    }
    @Test
    fun reportsStageTimeoutAsAnErrorRatherThanUserCancellation() = runBlocking {
        val coordinator = ArenaCoordinator(
            generate = {
                delay(100)
                "too late"
            },
            stageTimeoutMs = 5,
        )

        try {
            coordinator.run("Test timeout")
            throw AssertionError("Expected stage timeout")
        } catch (expected: ArenaStageTimeoutException) {
            assertTrue(expected.message.orEmpty().contains("PLANNER"))
        }
    }
}
