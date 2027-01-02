package ai.universalarena.inference

/**
 * Conservative pre-load fit check. File size is only a proxy for resident memory;
 * a successful estimate never guarantees that a native runtime can load a model.
 */
object DeviceModelFitPolicy {
    private const val MIB = 1024L * 1024L
    private const val FIXED_OVERHEAD_BYTES = 384L * MIB
    private const val SAFETY_RESERVE_BYTES = 512L * MIB
    private const val MODEL_MEMORY_MULTIPLIER = 1.5

    data class Candidate(val id: String, val sizeBytes: Long, val supported: Boolean)
    data class Assessment(
        val candidateId: String,
        val estimatedResidentBytes: Long,
        val requiredAvailableBytes: Long,
        val fits: Boolean,
        val reason: String,
    )

    fun assess(candidate: Candidate, availableBytes: Long): Assessment {
        require(candidate.sizeBytes >= 0L) { "Model size cannot be negative." }
        require(availableBytes >= 0L) { "Available memory cannot be negative." }
        val estimate = (candidate.sizeBytes.toDouble() * MODEL_MEMORY_MULTIPLIER)
            .toLong().coerceAtLeast(0L) + FIXED_OVERHEAD_BYTES
        val required = estimate + SAFETY_RESERVE_BYTES
        val reason = when {
            !candidate.supported -> "No enabled runtime supports this model format."
            candidate.sizeBytes == 0L -> "Model file is empty or its size is unknown."
            availableBytes < required -> "Estimated memory requirement exceeds the safe available-memory budget."
            else -> "Estimated to fit; native load remains the definitive compatibility check."
        }
        return Assessment(candidate.id, estimate, required, candidate.supported &&
            candidate.sizeBytes > 0L && availableBytes >= required, reason)
    }

    /** Keeps explicitly assigned preference when safe; otherwise chooses the smallest safe model. */
    fun choose(
        candidates: List<Candidate>,
        preferredId: String?,
        availableBytes: Long,
    ): Assessment? {
        val assessments = candidates.map { assess(it, availableBytes) }
        if (preferredId != null) {
            assessments.firstOrNull { it.candidateId == preferredId && it.fits }?.let { return it }
        }
        return assessments.filter { it.fits }.minByOrNull { it.estimatedResidentBytes }
    }
}
