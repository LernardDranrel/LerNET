package app.lernet.routing.policy

import app.lernet.routing.ConditionJson
import app.lernet.routing.FieldError
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteTree
import kotlinx.serialization.json.JsonObject

data class PolicyExit(
    val target: PolicyTarget,
    val channelId: String? = null,
    /** Logical traversal trace. Only its final stable channel identifies the physical resource. */
    val channelPath: List<String> = channelId?.let(::listOf).orEmpty(),
) {
    val physicalChannelPath: List<String> get() = canonicalChannelPath(channelPath.ifEmpty { listOfNotNull(channelId) })
}

/** Channel IDs are globally unique and already carry their owner; incoming ancestors do not create another exit. */
fun canonicalChannelPath(path: List<String>): List<String> = path.takeLast(1)

data class ProgramRule(
    val condition: JsonObject,
    val target: PolicyExit,
    val nodeIds: List<String>,
    val scopes: List<PolicyScope>,
    val protected: Boolean,
    val redirect: DestinationRedirect? = null,
)

data class PolicyProgram(
    val revision: Long,
    val rules: List<ProgramRule>,
    val errors: List<FieldError> = emptyList(),
    val inactiveNodeIds: Set<String> = emptySet(),
    val inactiveProtections: List<InactivePolicyProtection> = emptyList(),
    val unavailableExitProfileIds: Set<String> = emptySet(),
) {
    val isValid: Boolean get() = errors.isEmpty()
}

/** Portable protection exists in the archive but its owner predicate belongs to another platform. */
data class InactivePolicyProtection(
    val nodeId: String,
    val scope: PolicyScope,
    val requiredPlatform: RoutePlatform,
)

/** Expands referenced trees while retaining their conditions and a single selected exit context. */
object PolicyProgramCompiler {
    private const val MAX_RULES = 20_000

    fun compile(policy: NetworkPolicy, inventory: PolicyInventory, platform: RoutePlatform): PolicyProgram {
        val errors = PolicyValidator.validate(policy, inventory)
        if (errors.isNotEmpty()) return PolicyProgram(policy.revision, emptyList(), errors)
        return Expansion(policy, inventory, platform).compile()
    }

    /** Immutable traversal state. Sibling branches never share changes to an exit or redirect. */
    private data class Step(
        val condition: JsonObject = JsonObject(emptyMap()),
        val nodeIds: List<String> = emptyList(),
        val scopes: List<PolicyScope> = listOf(PolicyScope.Device),
        val protected: Boolean = false,
        val redirect: DestinationRedirect? = null,
        val exit: PolicyTarget? = null,
        val channelPath: List<String> = emptyList(),
    ) {
        val depth: Int get() = scopes.size - 1 + channelPath.size

        fun branch(path: PolicyPath): Step = copy(
            condition = ConditionJson.andAll(listOf(condition, path.condition).filter { it.isNotEmpty() }),
            nodeIds = nodeIds + path.nodeIds,
            protected = protected || path.protected,
            redirect = path.redirect?.over(redirect) ?: redirect,
        )

        fun physical(target: PolicyTarget): PolicyExit = PolicyExit(target, channelPath.lastOrNull(), channelPath)

        fun current(): PolicyExit {
            val current = requireNotNull(exit) { "Validated tree must have an exit context" }
            val resolved = when (current) {
                is PolicyTarget.Profile -> current.copy(
                    routeScope = null, fallback = if (protected) UnavailableFallback.BLOCK else current.fallback,
                )
                is PolicyTarget.Folder -> current.copy(
                    routeScope = null, fallback = if (protected) UnavailableFallback.BLOCK else current.fallback,
                )
                else -> error("Invalid exit context")
            }
            return physical(resolved)
        }
    }

    private class Expansion(
        private val policy: NetworkPolicy,
        private val inventory: PolicyInventory,
        private val platform: RoutePlatform,
    ) {
        private val trees = (listOf(policy.device) + policy.trees).associateBy { it.scope }
        private val channels = policy.channels.associateBy { it.id }
        private val projections = trees.mapValues { (_, tree) -> PolicyPaths.project(tree, platform) }
        private val inactive = projections.values.flatMap { it.inactiveNodeIds }.toMutableSet()
        private val reachedScopes = mutableSetOf<PolicyScope>()
        private val output = mutableListOf<ProgramRule>()
        private val unavailableProfiles = mutableSetOf<String>()
        private var limitExceeded = false

        fun compile(): PolicyProgram {
            visit(PolicyScope.Device, Step())
            val errors = if (limitExceeded) {
                listOf(FieldError(null, "size", "Слишком много путей после раскрытия схем"))
            } else {
                emptyList()
            }
            return PolicyProgram(
                policy.revision, if (limitExceeded) emptyList() else output, errors, inactive,
                inactiveProtections(), unavailableProfiles
            )
        }

        private fun visit(scope: PolicyScope, step: Step) {
            reachedScopes += scope
            for (path in projections.getValue(scope).paths) {
                if (limitExceeded) return
                expand(path.target, step.branch(path))
            }
            expand(trees.getValue(scope).defaultTarget, step)
        }

        private fun expand(target: PolicyTarget, step: Step) {
            if (limitExceeded || step.depth > RouteTree.MAX_DEPTH) {
                limitExceeded = true
                return
            }
            when (target) {
                PolicyTarget.Direct, PolicyTarget.Block -> emit(step, PolicyExit(target))
                PolicyTarget.CurrentExit -> emit(step, step.current())
                is PolicyTarget.Channel -> expand(
                    channels.getValue(target.id).target, step.copy(channelPath = step.channelPath + target.id)
                )
                is PolicyTarget.Profile -> {
                    val required = inventory.profilePlatformRequirements[target.id]
                    if (required != null && required != platform) {
                        unavailable(target, step)
                    } else {
                        resolve(target, target.routeScope, step)
                    }
                }
                is PolicyTarget.Folder -> resolve(target, target.routeScope, step)
            }
        }

        private fun resolve(target: PolicyTarget, scope: PolicyScope?, step: Step) {
            if (scope == null) {
                emit(step, step.physical(target))
            } else {
                visit(scope, step.copy(scopes = step.scopes + scope, exit = target))
            }
        }

        private fun unavailable(target: PolicyTarget.Profile, step: Step) {
            inactive += step.nodeIds
            unavailableProfiles += target.id
            target.routeScope?.let { scope -> inactive += trees.getValue(scope).nodes.map { it.id } }
            // Unsupported transports cannot fall through to the device's direct default.
            emit(step.copy(redirect = null), PolicyExit(PolicyTarget.Block))
        }

        private fun emit(step: Step, exit: PolicyExit) {
            if (output.size < MAX_RULES) {
                output += ProgramRule(step.condition, exit, step.nodeIds, step.scopes, step.protected, step.redirect)
            } else {
                limitExceeded = true
            }
        }

        private fun inactiveProtections(): List<InactivePolicyProtection> {
            val required = if (platform == RoutePlatform.WINDOWS) RoutePlatform.ANDROID else RoutePlatform.WINDOWS
            return trees.values.filter { it.scope in reachedScopes }.flatMap { tree ->
                val foreign = projections.getValue(tree.scope).foreignOwnerInactiveNodeIds
                tree.nodes.filter { it.protected && it.id in foreign }.map { InactivePolicyProtection(it.id, tree.scope, required) }
            }
        }
    }
}
