package app.lernet.routing.policy

import app.lernet.routing.RouteAction
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleNode
import kotlinx.serialization.json.JsonObject

/** Entry points for the routing board's dry run. The same compiler determines priority and platform exclusions. */
object BoardPacketPreview {
    fun vpn(nodes: List<RuleNode>, scope: PolicyScope, platform: RoutePlatform): PolicyProgram {
        val compiled = RouteCompiler.compile(nodes, platform)
        if (!compiled.isValid) return PolicyProgram(0, emptyList(), compiled.errors)
        val idIndex = nodes.associateBy { it.id }
        fun path(id: String): List<String> {
            val ordered = linkedSetOf<String>()
            var next: String? = id
            while (next != null && ordered.add(next)) next = idIndex[next]?.parentId
            return ordered.toList().asReversed()
        }
        fun exit(action: RouteAction, channel: String = "") = when (action) {
            RouteAction.DIRECT -> PolicyExit(PolicyTarget.Direct)
            RouteAction.BLOCK -> PolicyExit(PolicyTarget.Block)
            RouteAction.PROXY -> PolicyExit(PolicyTarget.CurrentExit, channel.takeIf(String::isNotBlank))
        }
        val rules = compiled.rules.map { rule ->
            ProgramRule(RouteCompiler.condition(rule), exit(rule.action, rule.pipeName), path(rule.nodeId), listOf(scope), false)
        }
        val fallback = ProgramRule(
            JsonObject(emptyMap()), exit(compiled.finalAction),
            compiled.finalNodeId?.let(::path).orEmpty(), listOf(scope), false
        )
        return PolicyProgram(0, rules + fallback, inactiveNodeIds = compiled.inactiveNodeIds)
    }

    fun expert(policy: NetworkPolicy, scope: PolicyScope, inventory: PolicyInventory, platform: RoutePlatform): PolicyProgram {
        val board = when (scope) {
            PolicyScope.Device -> policy
            is PolicyScope.Profile ->
                policy.copy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Profile(scope.id, scope)))
            is PolicyScope.Folder ->
                policy.copy(device = PolicyTree(PolicyScope.Device, defaultTarget = PolicyTarget.Folder(scope.id, scope)))
        }
        return PolicyProgramCompiler.compile(board, inventory, platform)
    }
}
