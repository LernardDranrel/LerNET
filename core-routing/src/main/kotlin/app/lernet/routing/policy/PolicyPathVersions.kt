package app.lernet.routing.policy

import app.lernet.routing.RoutePlatform

enum class PolicyStage { RUNNING, SAVED, DRAFT }

/** A recorded flow is evidence, never one of the inputs recompiled for a new calculation. */
class PolicyPathVersions(
    val applied: NetworkPolicy?,
    val saved: NetworkPolicy,
    val draft: NetworkPolicy,
    private val acknowledged: PolicyProgram?,
    private val platform: RoutePlatform,
    private val inventory: () -> PolicyInventory,
) {
    val stages: List<PolicyStage> = buildList {
        if (applied != null) add(PolicyStage.RUNNING)
        if (applied != saved) add(PolicyStage.SAVED)
        if (draft != saved) add(PolicyStage.DRAFT)
    }
    val current get() = stages.first()
    private val library by lazy { inventory() }
    private val program by lazy {
        stages.associateWith { stage ->
            lazy {
                val policy = policy(stage)
                if (stage == PolicyStage.RUNNING && hasAcknowledgement) {
                    requireNotNull(acknowledged)
                } else {
                    PolicyProgramCompiler.compile(policy, library, platform)
                }
            }
        }
    }
    val hasAcknowledgement = applied != null && acknowledged?.revision == applied.revision && acknowledged.isValid

    fun policy(stage: PolicyStage): NetworkPolicy = when (stage) {
        PolicyStage.RUNNING -> requireNotNull(applied)
        PolicyStage.SAVED -> saved
        PolicyStage.DRAFT -> draft
    }

    fun calculate(stage: PolicyStage, input: PolicySimulationInput): PolicyRoutePreview {
        val candidate = program.getValue(stage).value
        return PolicyFlowMatcher.preview(candidate, input)
    }

    fun compare(input: PolicySimulationInput): List<Result> =
        stages.map { stage -> Result(stage, policy(stage).revision, calculate(stage, input)) }

    class Result(val stage: PolicyStage, val revision: Long, val preview: PolicyRoutePreview) {
        /** Compares the logical decision only. A folder may independently choose a different live member. */
        fun sameDecision(other: Result): Boolean? {
            val a = preview.selected?.rule ?: return null
            val b = other.preview.selected?.rule ?: return null
            return a.target == b.target && a.protected == b.protected && a.redirect == b.redirect
        }
    }
}
