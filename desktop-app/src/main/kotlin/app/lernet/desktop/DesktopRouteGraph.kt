package app.lernet.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.lernet.desktop.expert.DesktopRuleBranches
import app.lernet.engine.text.RouteWords
import app.lernet.routing.ConditionCodec
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleConditions
import app.lernet.routing.RuleMatch
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.vpnBranchTarget
import app.lernet.routing.policy.vpnOwnerScope
import java.util.UUID

/** A single revision feeds the list, the circuit, the inspector and packet previews. */
@Composable
internal fun rememberRouteGraph(activeOwner: String, draft: DesktopRouteDraft): DesktopRouteGraph {
    val rules = draft.rules
    val nodes = remember(rules) {
        RouteTree.keepAttached(rules, StoredRule::id, StoredRule::parentId).map { it.asBranch() }
    }
    val tree = remember(activeOwner, nodes, draft.layout) { PolicyTree(vpnOwnerScope(activeOwner), nodes, positions = draft.layout) }
    val branches = remember(nodes) { DesktopRuleBranches(tree) }
    return remember(activeOwner, draft) { DesktopRouteGraph(activeOwner, draft, tree, branches) }
}

internal class DesktopRouteGraph(
    activeOwner: String,
    draft: DesktopRouteDraft,
    val tree: PolicyTree,
    val branches: DesktopRuleBranches,
) {
    val rules = draft.rules
    val dirty = draft.dirty
    val byId = rules.associateBy { it.id }
    val waiting = rules.count { it.parentId == RouteTree.ORPHAN }
    val sockets = VpnRuleLayout.channels(draft)
    val named = namedChannelSources(rules, activeOwner).toMutableMap().apply {
        sockets.forEach { name -> putIfAbsent(name, emptyList()) }
    }
    val inactive = DesktopRouteTree.platformInactiveIds(rules)

    fun inactiveReason(node: PolicyNode): String? {
        if (node.id in inactive) return "Неактивно в Windows"
        val ancestor = branches.path(node.id).firstOrNull { it.detached || !it.enabled } ?: return null
        return when {
            ancestor.detached -> "Ветка отсоединена"
            ancestor.id == node.id -> "Ветка выключена"
            else -> "Родительская ветка выключена"
        }
    }
}

internal fun StoredRule.shownConditions(): RuleConditions {
    val decoded = ConditionCodec.decode(blocksJson, RuleMatch(apps, domains, domainSuffixes, cidrs, countries, processes))
    return if (blocksJson.isBlank()) {
        decoded.copy(join = MatchJoin.entries.firstOrNull { it.name.equals(join, true) } ?: decoded.join)
    } else {
        decoded
    }
}

internal fun StoredRule.asBranch() = PolicyNode(
    id = id, parentId = parentId, sortIndex = sortIndex, title = displayTitle(this), enabled = enabled,
    conditions = shownConditions(), otherwise = DesktopRouteTree.isElse(this), detached = parentId == RouteTree.ORPHAN,
    target = vpnBranchTarget(action, pipeName),
)

internal fun newRule(profileId: String, parentId: String?, rules: List<StoredRule>): StoredRule = StoredRule(
    id = UUID.randomUUID().toString(), profileId = profileId, parentId = parentId,
    sortIndex = DesktopRouteTree.siblings(rules, profileId, parentId).count { !DesktopRouteTree.isElse(it) },
)

internal fun descendants(rules: List<StoredRule>, id: String) =
    RouteTree.descendants(rules, id, StoredRule::id, StoredRule::parentId)

private fun orderedTree(rules: List<StoredRule>, profileId: String): List<Pair<StoredRule, Int>> {
    val children = rules.filter { it.profileId == profileId }
        .sortedWith(compareBy<StoredRule> { it.sortIndex }.thenBy { it.id }).groupBy { it.parentId }
    val out = mutableListOf<Pair<StoredRule, Int>>()
    val visited = mutableSetOf<String>()
    val pending = ArrayDeque<Pair<StoredRule, Int>>()
    children[null].orEmpty().asReversed().forEach { pending.addLast(it to 0) }
    while (pending.isNotEmpty()) {
        val entry = pending.removeLast()
        if (!visited.add(entry.first.id)) continue
        out += entry
        children[entry.first.id].orEmpty().asReversed().forEach { pending.addLast(it to entry.second + 1) }
    }
    return out
}

internal fun namedChannelSources(rules: List<StoredRule>, profileId: String): Map<String, List<StoredRule>> {
    val attached = orderedTree(rules, profileId).map { it.first }
    val parents = attached.mapNotNull { it.parentId }.toSet()
    return attached.filter { it.action.equals("PROXY", true) && it.pipeName.isNotBlank() && it.id !in parents }
        .groupBy { it.pipeName }
}

internal fun actionLabelDesktop(action: String) = when (action.uppercase()) {
    "DIRECT" -> RouteWords.DIRECT
    "BLOCK" -> RouteWords.BLOCK
    else -> RouteWords.VIA
}
internal fun actionLabelDesktop(rule: StoredRule): String =
    if (rule.action.equals("PROXY", true) && rule.pipeName.isNotBlank()) "Канал · ${rule.pipeName}" else actionLabelDesktop(rule.action)
internal fun displayTitle(rule: StoredRule): String = rule.title.ifBlank {
    if (DesktopRouteTree.isElse(rule)) "Иначе" else "Правило ${rule.sortIndex + 1}"
}

internal const val BASIC_BLOCK_EXPERT_ONLY =
    "Это правило запрета создано в прошлой версии и продолжает действовать: эти адреса закрыты. Новые запреты можно добавить только " +
        "в режиме Эксперт."

/** Basic-mode actions; «Запретить» is listed only for an old ban rule being edited. */
internal fun basicDesktopActions(legacyBlock: Boolean): List<String> =
    if (legacyBlock) listOf("PROXY", "DIRECT", "BLOCK") else listOf("PROXY", "DIRECT")
