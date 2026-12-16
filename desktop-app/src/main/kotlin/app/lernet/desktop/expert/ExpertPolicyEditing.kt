package app.lernet.desktop.expert

import app.lernet.engine.text.SchemaWords
import app.lernet.routing.ConditionKind
import app.lernet.routing.MatchJoin
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteTree
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyBranchEditing
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyChannelLinks
import app.lernet.routing.policy.PolicyEditing
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyOtherwise
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree

/** Editing preserves unrelated scopes, portable conditions, and stable channel identities. */
object ExpertPolicyEditing {
    fun tree(policy: NetworkPolicy, scope: PolicyScope) = PolicyEditing.tree(policy, scope)

    fun replaceTree(policy: NetworkPolicy, original: PolicyTree) = PolicyEditing.replaceTree(policy, original)

    fun putNode(policy: NetworkPolicy, scope: PolicyScope, node: PolicyNode) = PolicyEditing.putNode(policy, scope, node)

    fun ensureTargetTree(policy: NetworkPolicy, target: PolicyTarget) = PolicyEditing.ensureTargetTree(policy, target)

    fun putChannel(policy: NetworkPolicy, channel: PolicyChannel) = PolicyEditing.putChannel(policy, channel)

    fun descendants(tree: PolicyTree, nodeId: String): Set<String> =
        setOf(nodeId) + RouteTree.descendants(tree.nodes, nodeId, PolicyNode::id, PolicyNode::parentId)

    fun graphProblem(tree: PolicyTree): String? {
        if (tree.nodes.size > 2000) return "В этом дереве больше 2000 правил. Для устойчивой работы используй список."
        val byId = tree.nodes.associateBy { it.id }
        if (byId.size != tree.nodes.size) {
            return "В черновике повторяются идентификаторы правил. Схему нельзя применить; отмени черновик или исправь архив."
        }
        return tree.nodes.firstNotNullOfOrNull { ancestryProblem(it, byId) }
    }

    private fun ancestryProblem(node: PolicyNode, byId: Map<String, PolicyNode>): String? {
        val visited = mutableSetOf<String>()
        var cursor: PolicyNode? = node
        while (cursor != null) {
            if (!visited.add(cursor.id)) return "В черновике замкнутая связь. Перенеси родителя правила, чтобы разомкнуть её."
            if (visited.size > RouteTree.MAX_DEPTH) {
                return "Дерево глубже ${RouteTree.MAX_DEPTH} уровней. Перенеси часть правил ближе к корню."
            }
            cursor = cursor.parentId?.let { byId[it] }
        }
        return null
    }

    fun deleteNode(policy: NetworkPolicy, scope: PolicyScope, nodeId: String): NetworkPolicy {
        val updatedTree = PolicyBranchEditing.removeNode(tree(policy, scope), nodeId)
        return replaceTree(policy, updatedTree)
    }

    fun deleteChannel(policy: NetworkPolicy, channelId: String) = PolicyEditing.deleteChannel(policy, channelId)

    fun moveNode(policy: NetworkPolicy, scope: PolicyScope, nodeId: String, delta: Int): NetworkPolicy {
        val updatedTree = PolicyBranchEditing.moveNode(tree(policy, scope), nodeId, delta)
        return replaceTree(policy, updatedTree)
    }

    fun validation(state: ExpertUiState): List<String> =
        PolicyProgramCompiler.compile(state.draft, state.inventory, RoutePlatform.WINDOWS).errors.map { it.message }.distinct()

    fun channelReferenceCount(policy: NetworkPolicy, channelId: String): Int =
        PolicyChannelLinks(policy, channelId).inputs.size

    fun inheritedProtection(tree: PolicyTree, parentId: String?): Boolean =
        PolicyBranchEditing.inheritedProtection(tree, parentId)

    fun inactiveReason(node: PolicyNode, tree: PolicyTree, state: ExpertUiState): String? {
        state.inactiveReasons[node.id]?.let { return it }
        val visited = mutableSetOf<String>()
        var cursor: PolicyNode? = node
        while (cursor != null && visited.add(cursor.id)) {
            inactiveNodeReason(cursor, inherited = cursor.id != node.id)?.let { return it }
            cursor = cursor.parentId?.let { id -> tree.nodes.firstOrNull { it.id == id } }
        }
        return null
    }

    private fun inactiveNodeReason(node: PolicyNode, inherited: Boolean): String? {
        if (!node.enabled) {
            return if (!inherited) {
                "Ветка выключена пользователем."
            } else {
                "Родительская ветка выключена. Условия ребёнка сохраняются, но сейчас не выполняются."
            }
        }
        if (node.detached) {
            return if (!inherited) {
                "Правило отсоединено от исполняемого дерева."
            } else {
                "Родительское правило отсоединено от дерева. Эта ветка хранится для редактирования."
            }
        }
        if (node.conditions.blocks.any { it.kind == ConditionKind.APP }) {
            return "Эта ветка зависит от пакета Android. В Windows она и её дочерние правила не выполняются; " +
                "данные сохраняются для Android. Добавь отдельную ветку с программой Windows."
        }
        return null
    }

    fun scopeName(scope: PolicyScope, state: ExpertUiState): String = when (scope) {
        PolicyScope.Device -> "Всё устройство"
        is PolicyScope.Profile -> state.profiles.firstOrNull { it.id == scope.id }?.name ?: "Удалённый конфиг"
        is PolicyScope.Folder -> state.folders.firstOrNull { it.id == scope.id }?.name ?: "Удалённая папка"
    }

    fun targetName(target: PolicyTarget, state: ExpertUiState): String = targetName(target, state, state.draft)

    fun targetName(target: PolicyTarget, state: ExpertUiState, policy: NetworkPolicy): String = when (target) {
        PolicyTarget.Direct -> "Напрямую"
        PolicyTarget.Block -> "Блокировать трафик"
        PolicyTarget.CurrentExit -> "Выход этой схемы"
        is PolicyTarget.Profile -> "Конфиг: ${state.profiles.firstOrNull { it.id == target.id }?.name ?: "недоступен"}"
        is PolicyTarget.Folder -> "Папка: ${state.folders.firstOrNull { it.id == target.id }?.name ?: "недоступна"}"
        is PolicyTarget.Channel -> "Канал: ${policy.channels.firstOrNull { it.id == target.id }?.name ?: "недоступен"}"
    }

    fun conditionSummary(node: PolicyNode): String {
        if (PolicyOtherwise.isOtherwise(node)) return SchemaWords.OTHERWISE_HINT
        if (node.conditions.blocks.isEmpty()) return "Весь трафик этой ветки"
        val join = if (node.conditions.join == MatchJoin.AND) " И " else " ИЛИ "
        return node.conditions.blocks.joinToString(join) { block ->
            "${kindName(block.kind)}: ${block.displayValues().joinToString(", ")}"
        }
    }

    fun kindName(kind: ConditionKind): String = when (kind) {
        ConditionKind.DOMAIN -> "Сайт"
        ConditionKind.GEOIP -> "Страна IP"
        ConditionKind.PRIVATE -> "Локальная сеть"
        ConditionKind.CIDR -> "IP / подсеть"
        ConditionKind.PORT -> "Порт назначения"
        ConditionKind.NETWORK -> "TCP, UDP или ICMP"
        ConditionKind.APP -> "Приложение Android"
        ConditionKind.PROCESS -> "Программа Windows"
        ConditionKind.CONNECTION_NETWORK -> "Сеть подключения"
    }
}
