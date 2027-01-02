package ai.universalarena.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceModelFitPolicyTest {
    @Test
    fun rejectsUnsupportedAndEmptyModels() {
        val unsupported = DeviceModelFitPolicy.assess(
            DeviceModelFitPolicy.Candidate("gguf", 100L, false), Long.MAX_VALUE
        )
        val empty = DeviceModelFitPolicy.assess(
            DeviceModelFitPolicy.Candidate("empty", 0L, true), Long.MAX_VALUE
        )
        assertFalse(unsupported.fits)
        assertFalse(empty.fits)
    }

    @Test
    fun refusesModelWhenSafetyReserveWouldBeBreached() {
        val candidate = DeviceModelFitPolicy.Candidate("large", 2L * 1024L * 1024L * 1024L, true)
        val assessment = DeviceModelFitPolicy.assess(candidate, 1024L * 1024L * 1024L)
        assertFalse(assessment.fits)
        assertTrue(assessment.reason.contains("safe available-memory"))
    }

    @Test
    fun preservesSafePreferredModel() {
        val candidates = listOf(
            DeviceModelFitPolicy.Candidate("small", 100L * 1024L * 1024L, true),
            DeviceModelFitPolicy.Candidate("preferred", 200L * 1024L * 1024L, true)
        )
        val chosen = DeviceModelFitPolicy.choose(candidates, "preferred", 4L * 1024L * 1024L * 1024L)
        assertEquals("preferred", chosen?.candidateId)
    }

    @Test
    fun choosesSmallestSafeModelWhenPreferenceDoesNotFit() {
        val candidates = listOf(
            DeviceModelFitPolicy.Candidate("large", 900L * 1024L * 1024L, true),
            DeviceModelFitPolicy.Candidate("small", 100L * 1024L * 1024L, true)
        )
        val chosen = DeviceModelFitPolicy.choose(candidates, "large", 2L * 1024L * 1024L * 1024L)
        assertEquals("small", chosen?.candidateId)
    }

    @Test
    fun returnsNoSelectionWhenNothingFits() {
        val candidates = listOf(DeviceModelFitPolicy.Candidate("model", 3L * 1024L * 1024L * 1024L, true))
        assertNull(DeviceModelFitPolicy.choose(candidates, null, 512L * 1024L * 1024L))
    }
}
