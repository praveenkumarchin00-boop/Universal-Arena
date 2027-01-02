package ai.universalarena.inference

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArenaModelRegistryTest {
    @Test
    fun registersMultipleModelsAndPersistsDifferentRoleAssignments() {
        val root = createTempDirectory(prefix = "arena-models-").toFile()
        try {
            val plannerFile = File(root, "planner.litertlm").apply { writeText("planner") }
            val solverFile = File(root, "solver.litertlm").apply { writeText("solver") }
            val registryFile = File(root, "registry.json")
            val registry = ArenaModelRegistry(root, registryFile)
            val planner = registry.register(plannerFile)
            val solver = registry.register(solverFile)
            registry.assign(ArenaModelRegistry.Role.PLANNER, planner.id)
            registry.assign(ArenaModelRegistry.Role.SOLVER, solver.id)

            val restored = ArenaModelRegistry(root, registryFile)
            assertEquals(2, restored.models().size)
            assertEquals(planner.id, restored.modelFor(ArenaModelRegistry.Role.PLANNER)?.id)
            assertEquals(solver.id, restored.modelFor(ArenaModelRegistry.Role.SOLVER)?.id)
            assertTrue(restored.models().all { it.supportedByCurrentRuntime })
        } finally { root.deleteRecursively() }
    }
    @Test
    fun recordsUnsupportedFormatsWithoutClaimingRuntimeSupport() {
        val root = createTempDirectory(prefix = "arena-models-").toFile()
        try {
            val model = File(root, "candidate.gguf").apply { writeText("model") }
            val registered = ArenaModelRegistry(root, File(root, "registry.json")).register(model)
            assertEquals(ArenaModelRegistry.Format.GGUF, registered.format)
            assertFalse(registered.supportedByCurrentRuntime)
        } finally { root.deleteRecursively() }
    }

    @Test
    fun preventsAssigningModelWithoutRuntimeSupport() {
        val root = createTempDirectory(prefix = "arena-models-").toFile()
        try {
            val model = File(root, "candidate.gguf").apply { writeText("model") }
            val registry = ArenaModelRegistry(root, File(root, "registry.json"))
            val registered = registry.register(model)
            try {
                registry.assign(ArenaModelRegistry.Role.SOLVER, registered.id)
                throw AssertionError("Expected unsupported model assignment to fail")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("not supported"))
            }
        } finally { root.deleteRecursively() }
    }
    @Test
    fun rejectsFilesOutsidePrivateStorage() {
        val root = createTempDirectory(prefix = "arena-models-").toFile()
        val outside = createTempDirectory(prefix = "outside-").toFile()
        try {
            val model = File(outside, "escape.litertlm").apply { writeText("model") }
            val registry = ArenaModelRegistry(root, File(root, "registry.json"))
            try {
                registry.register(model)
                throw AssertionError("Expected path validation to fail")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message.orEmpty().contains("app-private"))
            }
        } finally { root.deleteRecursively(); outside.deleteRecursively() }
    }
}