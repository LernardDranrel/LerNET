package app.lernet.engine.policy

import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.normalized

/** Only an HTTPS request through this exit can create a successful sample. TCP reachability is insufficient. */
data class ExitHealthSample(
    val profileId: String,
    val observedAtMs: Long,
    val httpsLatencyMs: Long?,
    val failedUntilMs: Long = 0,
)

sealed interface FolderExitDecision {
    data class Selected(val profileId: String) : FolderExitDecision

    /** Stale or sleeping exits need an explicit check; selection never pretends they are healthy. */
    data class CheckRequired(val profileIds: List<String>) : FolderExitDecision
    data object Unavailable : FolderExitDecision
}

object FolderExitSelection {
    fun select(
        policy: FolderPolicy,
        members: List<String>,
        samples: List<ExitHealthSample>,
        nowMs: Long,
        currentProfileId: String? = null,
        recovering: Boolean = false,
        history: ((String) -> List<ExitHealthSample>)? = null,
    ): FolderExitDecision {
        require(nowMs >= 0)
        val order = members.distinct()
        if (order.isEmpty()) return FolderExitDecision.Unavailable
        val byId = samples.groupBy { it.profileId }.mapValues { (_, history) -> history.maxBy { it.observedAtMs } }
        fun fresh(id: String): Boolean {
            val sample = byId[id] ?: return false
            return sample.observedAtMs in 0..nowMs &&
                nowMs - sample.observedAtMs <= policy.freshnessMs &&
                sample.httpsLatencyMs?.let { it > 0 } == true &&
                nowMs >= sample.failedUntilMs
        }
        fun retryable(id: String): Boolean = byId[id]?.let { nowMs >= it.failedUntilMs } ?: true
        val current = currentProfileId?.takeIf { it in order }
        val preferred = policy.preferredProfileId?.takeIf { it in order } ?: order.first()
        // Expiry, idle sleep and a handover remove proof. None of them proves the exit failed.
        if (current != null) {
            if (!recovering && fresh(current)) return FolderExitDecision.Selected(current)
            if (!recovering || !policy.autoSwap) {
                if (retryable(current)) return FolderExitDecision.CheckRequired(listOf(current))
                if (!policy.autoSwap) return FolderExitDecision.Unavailable
            }
        }
        if (!policy.autoSwap && policy.selection == FolderSelection.PREFERRED) {
            return if (fresh(preferred)) {
                FolderExitDecision.Selected(preferred)
            } else if (retryable(preferred)) {
                FolderExitDecision.CheckRequired(listOf(preferred))
            } else {
                FolderExitDecision.Unavailable
            }
        }
        // A recovery event invalidates the current exit even if its last successful sample is recent.
        val candidates = order.filter { fresh(it) && (!recovering || it != currentProfileId) }
        // LOWEST_LATENCY is normalized to STABLE at load; treat any leftover the same (no speed chase).
        val selection = policy.selection.normalized()
        fun ranked(ids: List<String>): List<String> = when {
            ids.size < 2 -> ids
            history == null -> StableRank.order(ids, samples, nowMs)
            else -> StableRank.order(ids, nowMs, history)
        }
        val selected = when (selection) {
            FolderSelection.PREFERRED -> candidates.firstOrNull { it == preferred } ?: candidates.firstOrNull()
            FolderSelection.LATENCY_AT_SELECTION -> candidates.minByOrNull { byId.getValue(it).httpsLatencyMs!! }
            FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY -> ranked(candidates).firstOrNull()
        }
        if (selected != null) return FolderExitDecision.Selected(selected)
        val checks = order.filter(::retryable)
        if (checks.isEmpty()) return FolderExitDecision.Unavailable
        return FolderExitDecision.CheckRequired(if (selection == FolderSelection.STABLE) ranked(checks) else checks)
    }
}
