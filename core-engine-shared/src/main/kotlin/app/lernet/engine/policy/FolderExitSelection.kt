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
        val choices = Choices(policy, samples, nowMs, history)
        val current = currentProfileId?.takeIf { it in order }
        val preferred = policy.preferredProfileId?.takeIf { it in order } ?: order.first()
        return choices.keepCurrent(current, recovering) ?: choices.choose(order, preferred, current.takeIf { recovering })
    }

    private class Choices(
        private val policy: FolderPolicy,
        private val samples: List<ExitHealthSample>,
        private val nowMs: Long,
        private val history: ((String) -> List<ExitHealthSample>)?,
    ) {
        private val byId = samples.groupBy { it.profileId }.mapValues { (_, rows) -> rows.maxBy { it.observedAtMs } }

        private fun fresh(id: String): Boolean {
            val sample = byId[id] ?: return false
            return sample.observedAtMs in 0..nowMs &&
                nowMs - sample.observedAtMs <= policy.freshnessMs &&
                sample.httpsLatencyMs?.let { it > 0 } == true &&
                nowMs >= sample.failedUntilMs
        }

        private fun retryable(id: String): Boolean = byId[id]?.let { nowMs >= it.failedUntilMs } ?: true

        // A missing recent observation is a reason to check again. It does not show the exit failed.
        fun keepCurrent(current: String?, recovering: Boolean): FolderExitDecision? = when {
            current == null -> null
            !recovering && fresh(current) -> FolderExitDecision.Selected(current)
            recovering && policy.autoSwap -> null
            retryable(current) -> FolderExitDecision.CheckRequired(listOf(current))
            !policy.autoSwap -> FolderExitDecision.Unavailable
            else -> null
        }

        fun choose(order: List<String>, preferred: String, recovering: String?): FolderExitDecision {
            if (!policy.autoSwap && policy.selection == FolderSelection.PREFERRED) return preferredOnly(preferred)
            // A confirmed recovery event invalidates the current exit even if its last successful sample is recent.
            val candidates = order.filter { it != recovering && fresh(it) }
            val selection = policy.selection.normalized()
            val selected = when (selection) {
                FolderSelection.PREFERRED -> candidates.firstOrNull { it == preferred } ?: candidates.firstOrNull()
                FolderSelection.LATENCY_AT_SELECTION -> candidates.minByOrNull { requireNotNull(byId.getValue(it).httpsLatencyMs) }
                FolderSelection.STABLE, FolderSelection.LOWEST_LATENCY -> ranked(candidates).firstOrNull()
            }
            if (selected != null) return FolderExitDecision.Selected(selected)
            val checks = order.filter(::retryable)
            if (checks.isEmpty()) return FolderExitDecision.Unavailable
            return FolderExitDecision.CheckRequired(if (selection == FolderSelection.STABLE) ranked(checks) else checks)
        }

        private fun preferredOnly(preferred: String): FolderExitDecision = when {
            fresh(preferred) -> FolderExitDecision.Selected(preferred)
            retryable(preferred) -> FolderExitDecision.CheckRequired(listOf(preferred))
            else -> FolderExitDecision.Unavailable
        }

        private fun ranked(ids: List<String>): List<String> = when {
            ids.size < 2 -> ids
            history == null -> StableRank.order(ids, samples, nowMs)
            else -> StableRank.order(ids, nowMs, history)
        }
    }
}
