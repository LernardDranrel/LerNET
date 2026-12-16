package app.lernet.desktop

import app.lernet.routing.ConditionCodec
import app.lernet.routing.MatchJoin
import app.lernet.routing.RouteAction
import app.lernet.routing.RouteElse
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RoutePlatformRules
import app.lernet.routing.RouteTree
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import java.util.UUID

/** One rule list backs both the tree and the diagram. Coordinates never affect routing order. */
object DesktopRouteTree {
    internal fun executableRules(rules: List<StoredRule>, fallbackId: String): List<RuleNode> {
        val nodes = rules.map { rule ->
            val match = RuleMatch(rule.apps, rule.domains, rule.domainSuffixes, rule.cidrs, rule.countries, rule.processes)
            val conditions = when {
                isElse(rule) -> null
                rule.blocksJson.isNotBlank() -> ConditionCodec.decode(rule.blocksJson, match)
                else -> ConditionCodec.fromMatch(match).copy(
                    join = MatchJoin.entries.firstOrNull { it.name == rule.join } ?: MatchJoin.AND,
                )
            }
            val action = RouteAction.entries.firstOrNull { it.name.equals(rule.action, ignoreCase = true) } ?: RouteAction.PROXY
            RuleNode(rule.id, rule.parentId, rule.enabled, rule.sortIndex, match, action, rule.pipeName, conditions)
        }
        return if (nodes.any { it.parentId == null && RouteElse.isElse(it) }) {
            nodes
        } else {
            nodes + RuleNode(fallbackId, null, true, Int.MAX_VALUE, RuleMatch(), RouteAction.PROXY)
        }
    }

    fun platformInactiveIds(rules: List<StoredRule>): Set<String> = RoutePlatformRules.inactiveNodeIds(
        rules.map { rule ->
            val match = RuleMatch(rule.apps, rule.domains, rule.domainSuffixes, rule.cidrs, rule.countries, rule.processes)
            RuleNode(
                rule.id, rule.parentId, rule.enabled, rule.sortIndex, match, RouteAction.PROXY,
                conditions = rule.blocksJson.takeIf(String::isNotBlank)?.let { ConditionCodec.decode(it, match) }
            )
        },
        RoutePlatform.WINDOWS,
    )

    fun platformNote(rule: StoredRule, rules: List<StoredRule>): String? {
        if (rule.id !in platformInactiveIds(rules)) return null
        return "Эта ветка зависит от условия Android-приложений и неактивна в Windows вместе с дочерними правилами. " +
            "Исходные условия и состояние включения сохранены для переноса. Для этого компьютера можно создать отдельную " +
            "ветку с Windows-процессами или изменить условия этой ветки."
    }

    data class Edit(val rules: List<StoredRule>, val error: String? = null)

    fun siblings(rules: List<StoredRule>, profileId: String, parentId: String?): List<StoredRule> =
        rules.filter { it.profileId == profileId && it.parentId == parentId }
            .sortedWith(compareBy<StoredRule> { it.sortIndex }.thenBy { it.id })

    fun isElse(rule: StoredRule): Boolean =
        rule.domains.isEmpty() && rule.domainSuffixes.isEmpty() && rule.cidrs.isEmpty() &&
            rule.countries.isEmpty() && rule.processes.isEmpty() && rule.apps.isEmpty() &&
            rule.blocksJson.isBlank()

    fun save(all: List<StoredRule>, rule: StoredRule): Edit {
        if (all.any { it.id == rule.id && it.profileId != rule.profileId }) {
            return Edit(all, "Это правило принадлежит другому источнику")
        }
        val profile = all.filter { it.profileId == rule.profileId }
        val old = profile.firstOrNull { it.id == rule.id }
        if (rule.parentId == RouteTree.ORPHAN) return saveDetached(all, rule, old, profile)

        val parent = rule.parentId?.let { id -> profile.firstOrNull { it.id == id } }
        attachmentProblem(profile, rule, parent, old != null)?.let { return Edit(all, it) }
        val formerLeaf = parent?.takeIf { candidate -> profile.none { it.parentId == candidate.id && it.id != rule.id } }
        val updated = insert(all, rule, formerLeaf)
        val proposed = updated.filter { it.profileId == rule.profileId }
        val issue = RouteTree.hierarchyError(proposed, StoredRule::id, StoredRule::parentId)
        return if (issue == null) Edit(normalize(updated)) else Edit(all, issue.message)
    }

    private fun saveDetached(
        all: List<StoredRule>,
        rule: StoredRule,
        old: StoredRule?,
        profile: List<StoredRule>,
    ): Edit {
        if (old?.parentId != RouteTree.ORPHAN) return Edit(all, "Сначала отсоедините ветку от схемы")
        if (rule.pipeName.isNotBlank() && profile.any { it.parentId == rule.id }) {
            return Edit(all, "У развилки нет отдельного соединения")
        }
        return Edit(all.map { if (it.id == rule.id) rule.copy(sortIndex = old.sortIndex) else it })
    }

    private fun attachmentProblem(
        profile: List<StoredRule>,
        rule: StoredRule,
        parent: StoredRule?,
        existing: Boolean,
    ): String? = when {
        rule.parentId != null && parent == null -> "Родительское правило не найдено"
        RouteTree.wouldCycle(profile.associate { it.id to it.parentId }, rule.id, rule.parentId) ->
            "Нельзя перенести правило внутрь самого себя"
        isElse(rule) && siblings(profile, rule.profileId, rule.parentId).any { it.id != rule.id && isElse(it) } ->
            "На одном уровне может быть только одно правило «Иначе»"
        existing && rule.pipeName.isNotBlank() && profile.any { it.parentId == rule.id } ->
            "У развилки нельзя указать отдельное соединение"
        else -> null
    }

    private fun insert(all: List<StoredRule>, rule: StoredRule, formerLeaf: StoredRule?): List<StoredRule> {
        // Converting a terminal rule into a fork preserves its former outcome in
        // the mandatory child-level Else. The parent itself no longer emits an action.
        val base = if (formerLeaf != null && formerLeaf.pipeName.isNotBlank()) {
            all.map { if (it.id == formerLeaf.id) it.copy(pipeName = "") else it }
        } else {
            all
        }
        val withoutRule = base.filterNot { it.id == rule.id }
        val siblingsAtDestination = siblings(withoutRule, rule.profileId, rule.parentId).filterNot(::isElse).toMutableList()
        siblingsAtDestination.add(rule.sortIndex.coerceIn(0, siblingsAtDestination.size), rule)
        val siblingOrder = siblingsAtDestination.mapIndexed { index, item -> item.id to index }.toMap()
        val updated = (withoutRule + rule).map { item ->
            siblingOrder[item.id]?.let { item.copy(sortIndex = it) } ?: item
        }
        return if (!isElse(rule) && siblings(updated, rule.profileId, rule.parentId).none(::isElse)) {
            updated + StoredRule(
                UUID.randomUUID().toString(), rule.profileId, rule.parentId, Int.MAX_VALUE,
                title = "Иначе", action = formerLeaf?.action ?: "PROXY",
                pipeName = formerLeaf?.pipeName.orEmpty()
            )
        } else {
            updated
        }
    }

    /** Convert a fork in one edit. A parked copy remains a complete subtree, including Else. */
    fun replaceFork(all: List<StoredRule>, reviewed: StoredRule, terminal: StoredRule, keepBranch: Boolean): Edit {
        if (all.singleOrNull { it.id == reviewed.id } != reviewed ||
            terminal.id != reviewed.id || terminal.profileId != reviewed.profileId
        ) {
            return Edit(all, "Ветка изменилась. Откройте правило заново.")
        }
        val nested = RouteTree.descendants(all, reviewed.id, StoredRule::id, StoredRule::parentId)
        val invalidParent = terminal.parentId == reviewed.id || terminal.parentId in nested
        if (nested.isEmpty() || invalidParent || all.any { it.id in nested && it.profileId != reviewed.profileId }) {
            return Edit(all, "Проверьте место ветки и вложенные правила.")
        }
        val base = if (keepBranch) {
            val spare = reviewed.copy(
                id = UUID.randomUUID().toString(), parentId = RouteTree.ORPHAN,
                sortIndex = all.count { it.profileId == reviewed.profileId && it.parentId == RouteTree.ORPHAN }
            )
            all.map { if (it.parentId == reviewed.id) it.copy(parentId = spare.id) else it } + spare
        } else {
            all.filterNot { it.id in nested }
        }
        val result = save(base, terminal)
        return if (result.error != null) Edit(all, result.error) else result
    }

    /** Untouched until the root is accepted. Copied descendants keep their order and new identities. */
    data class Copy(val root: StoredRule, val children: List<StoredRule>)
    fun duplicate(all: List<StoredRule>, ruleId: String): Copy? {
        val root = all.firstOrNull { it.id == ruleId } ?: return null
        if (isElse(root)) return null
        val rows = all.filter { it.profileId == root.profileId }
        val nested = RouteTree.descendants(rows, root.id, StoredRule::id, StoredRule::parentId)
        val ids = (nested + ruleId).associateWith { UUID.randomUUID().toString() }
        val rank = rows.count { it.parentId == root.parentId && !isElse(it) }
        return Copy(
            root.copy(
                id = ids.getValue(ruleId), sortIndex = rank,
                title = root.title.takeIf(String::isNotBlank)?.let { "$it · копия" }.orEmpty()
            ),
            rows.filter { it.id in nested }.map { child ->
                child.copy(id = ids.getValue(child.id), parentId = ids.getValue(checkNotNull(child.parentId)))
            },
        )
    }

    fun detach(all: List<StoredRule>, id: String, replaceOtherwise: Boolean = false): Edit {
        val node = all.firstOrNull { it.id == id }?.takeUnless { it.parentId == RouteTree.ORPHAN } ?: return Edit(all)
        val rank = all.count { it.profileId == node.profileId && it.parentId == RouteTree.ORPHAN }
        val removed = all.map { if (it.id == id) it.copy(parentId = RouteTree.ORPHAN, sortIndex = rank) else it }
        if (!isElse(node)) return Edit(normalize(removed))
        if (!replaceOtherwise) return Edit(all, "Для переноса «Иначе» выберите замену")
        // A fork must retain one real fallback, including when its last child is disconnected.
        val parent = all.firstOrNull { it.profileId == node.profileId && it.id == node.parentId }
        val fallback = StoredRule(
            UUID.randomUUID().toString(), node.profileId, node.parentId, Int.MAX_VALUE,
            title = "Иначе", action = parent?.action ?: "PROXY"
        )
        val kept = removed + fallback
        return if (siblings(kept, node.profileId, node.parentId).count(::isElse) == 1) {
            Edit(normalize(kept))
        } else {
            Edit(all, "На этом уровне уже несколько правил «Иначе». Проверьте ветку.")
        }
    }

    /** Exchange complete subtrees. Another fallback cannot be displaced by a stale picker. */
    fun place(all: List<StoredRule>, id: String, parent: String?, replace: String? = null): Edit {
        val moving = all.firstOrNull { it.id == id && it.parentId == RouteTree.ORPHAN }
            ?: return Edit(all, "Ветка уже перемещена")
        val profile = all.filter { it.profileId == moving.profileId }
        val attached = RouteTree.keepAttached(profile, StoredRule::id, StoredRule::parentId)
        if (parent != null && attached.none { it.id == parent }) return Edit(all, "Родитель вне схемы")
        val level = attached.filter { it.parentId == parent }
        val fallback = if (isElse(moving)) level.singleOrNull(::isElse) else null
        if (fallback?.id != replace || isElse(moving) && parent != null && fallback == null) {
            return Edit(all, "Ветка изменилась. Выберите место ещё раз.")
        }
        val base = if (fallback == null) {
            all
        } else {
            all.map {
                if (it.id == fallback.id) it.copy(parentId = RouteTree.ORPHAN, sortIndex = moving.sortIndex) else it
            }
        }
        val result = save(base, moving.copy(parentId = parent, sortIndex = level.count { !isElse(it) }))
        return if (result.error == null) result else Edit(all, result.error)
    }

    fun delete(all: List<StoredRule>, ruleId: String): Edit {
        val rule = all.firstOrNull { it.id == ruleId } ?: return Edit(all)
        if (rule.parentId != RouteTree.ORPHAN && isElse(rule) && siblings(all, rule.profileId, rule.parentId).size > 1) {
            return Edit(all, "Правило «Иначе» нужно для завершения ветки")
        }
        val removed = RouteTree.descendants(all, ruleId, StoredRule::id, StoredRule::parentId) + ruleId
        val collapse = isElse(rule) && rule.parentId != null && rule.parentId != RouteTree.ORPHAN && removed.size == 1
        val kept = all.filterNot { it.id in removed }.map { parent ->
            if (collapse && parent.id == rule.parentId && parent.profileId == rule.profileId) {
                parent.copy(action = rule.action, pipeName = rule.pipeName)
            } else {
                parent
            }
        }
        return Edit(normalize(kept))
    }

    fun move(all: List<StoredRule>, ruleId: String, delta: Int): Edit {
        val rule = all.firstOrNull { it.id == ruleId } ?: return Edit(all)
        if (isElse(rule)) return Edit(all, "«Иначе» всегда остаётся последним")
        val siblings = siblings(all, rule.profileId, rule.parentId).filterNot(::isElse).toMutableList()
        val from = siblings.indexOfFirst { it.id == ruleId }
        val to = from + delta
        if (from < 0 || to !in siblings.indices) return Edit(all)
        val moved = siblings.removeAt(from)
        siblings.add(to, moved)
        val order = siblings.mapIndexed { index, node -> node.id to index }.toMap()
        return Edit(
            normalize(
                all.map { node ->
                    if (node.id in order) node.copy(sortIndex = order.getValue(node.id)) else node
                }
            )
        )
    }

    fun reorder(all: List<StoredRule>, ruleId: String, targetId: String, after: Boolean): Edit {
        val source = all.firstOrNull { it.id == ruleId } ?: return Edit(all)
        val target = all.firstOrNull { it.id == targetId } ?: return Edit(all)
        val sameLevel = source.profileId == target.profileId && source.parentId == target.parentId
        if (!sameLevel || source.id == target.id || isElse(source) || isElse(target)) return Edit(all)
        val siblings = siblings(all, source.profileId, source.parentId).filterNot(::isElse).toMutableList()
        siblings.removeAll { it.id == ruleId }
        val index = siblings.indexOfFirst { it.id == targetId }
        siblings.add((index + if (after) 1 else 0).coerceIn(0, siblings.size), source)
        val order = siblings.mapIndexed { position, node -> node.id to position }.toMap()
        return Edit(normalize(all.map { node -> order[node.id]?.let { node.copy(sortIndex = it) } ?: node }))
    }

    private fun normalize(all: List<StoredRule>): List<StoredRule> {
        val order = all.groupBy { it.profileId to it.parentId }.values.flatMap { group ->
            group.sortedWith(compareBy<StoredRule> { isElse(it) }.thenBy { it.sortIndex }.thenBy { it.id })
                .mapIndexed { index, node -> node.id to index }
        }.toMap()
        return all.map { it.copy(sortIndex = order.getValue(it.id)) }
    }
}
