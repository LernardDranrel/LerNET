package app.lernet.routing.policy

import app.lernet.routing.FieldError
import app.lernet.routing.RouteCompiler
import app.lernet.routing.RouteTree

/** Validate before projection. A broken or unavailable reference must never become a direct route. */
object PolicyValidator {
    private const val MAX_NODES = 10_000
    private const val MAX_DEPTH = RouteTree.MAX_DEPTH

    fun validate(policy: NetworkPolicy, inventory: PolicyInventory): List<FieldError> =
        Review(policy, inventory).validate()

    private class Review(private val policy: NetworkPolicy, private val inventory: PolicyInventory) {
        private val errors = mutableListOf<FieldError>()
        private val trees = listOf(policy.device) + policy.trees
        private val scopes = trees.mapTo(mutableSetOf()) { it.scope }
        private val channels by lazy(LazyThreadSafetyMode.NONE) { policy.channels.associateBy { it.id } }
        private val channelsByScope by lazy(LazyThreadSafetyMode.NONE) { policy.channels.groupBy { it.owner } }

        fun validate(): List<FieldError> {
            checkSettings()
            if (oversized()) {
                issue(null, "size", "В схеме слишком много элементов")
                return errors
            }
            checkIdentifiers()
            checkInventory()
            trees.forEach(::checkTree)
            checkChannels()
            checkExits()
            if (errors.isEmpty()) errors += PolicyReferences.validate(policy)
            return errors.distinct()
        }

        private fun issue(id: String?, field: String, message: String) {
            errors += FieldError(id, field, message)
        }

        private fun checkSettings() {
            if (policy.schemaVersion != NetworkPolicy.VERSION) issue(null, "version", "Неподдерживаемая версия схемы")
            if (policy.revision < 0) issue(null, "revision", "Отрицательная версия правил")
            if (!policy.health.isValid()) {
                issue(
                    null, "health",
                    "Интервал проверки: 1–60 секунд, максимум не меньше минимума. " +
                        "Ожидание активного выхода: 1–15 секунд. Неудач перед восстановлением: 1–10."
                )
            }
            if (!policy.dns.isValid()) issue(null, "dns", "DNS: укажите корректный IPv4-адрес сервера")
            if (policy.device.scope != PolicyScope.Device) issue(null, "scope", "Основная схема должна принадлежать устройству")
            if (scopes.size != trees.size) issue(null, "scope", "Повторяющийся владелец схемы")
        }

        private fun oversized() = listOf(
            trees.size, policy.channels.size, policy.profilePolicies.size, policy.folderPolicies.size
        ).any { it > MAX_NODES } ||
            trees.sumOf { it.nodes.size.toLong() } > MAX_NODES

        private fun checkIdentifiers() {
            val nodeIds = trees.flatMap { it.nodes }.map { it.id }
            if (nodeIds.distinct().size != nodeIds.size) issue(null, "id", "Идентификатор правила повторяется в разных схемах")
            if (channels.size != policy.channels.size) {
                issue(null, "channel", "Повторяющийся идентификатор канала")
            }
            if (policy.folderPolicies.distinctBy { it.folderId }.size != policy.folderPolicies.size) {
                issue(null, "folder", "Повторяющаяся политика папки")
            }
            if (policy.profilePolicies.distinctBy { it.profileId }.size != policy.profilePolicies.size) {
                issue(null, "profile", "Повторяющаяся политика конфига")
            }
        }

        private fun validScope(scope: PolicyScope): Boolean = when (scope) {
            PolicyScope.Device -> true
            is PolicyScope.Profile -> scope.id in inventory.profileIds
            is PolicyScope.Folder -> scope.id in inventory.folderMembers
        }

        private fun checkInventory() {
            inventory.folderMembers.forEach { (_, members) ->
                if (members.distinct().size != members.size || members.any { it !in inventory.profileIds }) {
                    issue(null, "inventory", "Папка ссылается на отсутствующий или повторный конфиг")
                }
            }
            if (inventory.profileIds.any { it.isBlank() } || inventory.folderMembers.keys.any { it.isBlank() }) {
                issue(null, "inventory", "Конфиг или папка без идентификатора")
            }
            if (inventory.profilePlatformRequirements.keys.any { it !in inventory.profileIds }) {
                issue(null, "inventory", "Возможности платформы относятся к отсутствующему конфигу")
            }
        }

        private fun targetErrors(target: PolicyTarget, scope: PolicyScope, id: String?) {
            when (target) {
                PolicyTarget.Direct, PolicyTarget.Block -> Unit
                PolicyTarget.CurrentExit -> if (scope == PolicyScope.Device) {
                    issue(id, "target", "У схемы устройства нет текущего VPN-выхода")
                }
                is PolicyTarget.Channel -> {
                    val channel = channels[target.id]
                    if (channel == null) {
                        issue(id, "channel", "Канал отсутствует")
                    } else if (channel.owner != scope) {
                        issue(id, "channel", "Канал принадлежит другой схеме")
                    }
                }
                is PolicyTarget.Profile -> checkProfileTarget(target, id)
                is PolicyTarget.Folder -> checkFolderTarget(target, id)
            }
        }

        private fun checkProfileTarget(target: PolicyTarget.Profile, id: String?) {
            if (target.id !in inventory.profileIds) issue(id, "profile", "Конфиг отсутствует")
            target.routeScope?.let { if (it !in scopes) issue(id, "scope", "Дочерняя схема отсутствует") }
            val scopeFits = when (val routeScope = target.routeScope) {
                null -> true
                PolicyScope.Device -> false
                is PolicyScope.Profile -> routeScope.id == target.id
                is PolicyScope.Folder -> target.id in inventory.folderMembers[routeScope.id].orEmpty()
            }
            if (!scopeFits) issue(id, "scope", "Схема не принадлежит выбранному конфигу или его папке")
        }

        private fun checkFolderTarget(target: PolicyTarget.Folder, id: String?) {
            if (target.id !in inventory.folderMembers) issue(id, "folder", "Папка отсутствует")
            target.routeScope?.let { if (it !in scopes) issue(id, "scope", "Дочерняя схема отсутствует") }
            if (target.routeScope != null && target.routeScope != PolicyScope.Folder(target.id)) {
                issue(id, "scope", "Папка может использовать только собственную схему")
            }
        }

        private fun checkTree(tree: PolicyTree) {
            errors += PolicyOtherwise.errors(tree)
            if (!validScope(tree.scope)) issue(null, "scope", "Владелец схемы отсутствует")
            if (tree.nodes.map { it.id }.distinct().size != tree.nodes.size) issue(null, "id", "Повторяющийся идентификатор правила")
            val byId = tree.nodes.associateBy { it.id }
            checkPositions(tree, byId.keys)
            val structuralIds = tree.nodes.filter { it.enabled && !it.detached }.mapNotNull { it.parentId }.toSet()
            tree.nodes.forEach { node ->
                if (node.id.isBlank()) issue(node.id, "id", "Правило без идентификатора")
                checkAncestors(node, byId)
                if (node.conditions.blocks.isNotEmpty()) {
                    errors += RouteCompiler.validateConditions(node.id, node.conditions)
                }
                targetErrors(node.target, tree.scope, node.id)
                if (node.id in structuralIds) checkBranchTarget(node)
                node.redirect?.let { checkRedirect(node.id, it) }
            }
            targetErrors(tree.defaultTarget, tree.scope, null)
        }

        private fun checkPositions(tree: PolicyTree, ids: Set<String>) {
            val positionKeys = buildSet {
                add(PolicyCanvasKeys.ROOT)
                ids.mapTo(this, PolicyCanvasKeys::node)
                channelsByScope[tree.scope].orEmpty().mapTo(this) { PolicyCanvasKeys.channel(it.id) }
            }
            tree.positions.forEach { (key, point) ->
                if (key !in positionKeys) issue(key, "position", "Позиция относится к отсутствующему элементу схемы")
                if (!point.isValid()) issue(key, "position", "Координаты элемента схемы выходят за допустимые границы")
            }
        }

        private fun checkAncestors(node: PolicyNode, byId: Map<String, PolicyNode>) {
            val ancestors = mutableSetOf<String>()
            var cursor = node
            while (ancestors.add(cursor.id) && ancestors.size <= MAX_DEPTH) {
                val parent = cursor.parentId ?: return
                cursor = byId[parent] ?: return issue(node.id, "parent", "Родительское правило отсутствует")
            }
            issue(node.id, "tree", "Цикл или слишком большая глубина дерева")
        }

        private fun checkBranchTarget(node: PolicyNode) {
            val physicalTarget = node.target is PolicyTarget.Profile ||
                node.target is PolicyTarget.Folder ||
                node.target is PolicyTarget.Channel
            if (physicalTarget) {
                val reason = "Конфиг, папка и канал должны быть конечной целью. " +
                    "Добавьте ветви в схему самой цели."
                issue(node.id, "target", reason)
            }
        }

        private fun checkRedirect(id: String, redirect: DestinationRedirect) {
            if (redirect.address == null && redirect.port == null) issue(id, "redirect", "Задайте адрес или порт назначения")
            if (redirect.port != null && redirect.port !in 1..65535) issue(id, "redirect", "Порт должен быть от 1 до 65535")
            if (redirect.address != null && PolicyDestinationAddress.normalize(redirect.address) == null) {
                issue(id, "redirect", "Некорректный адрес назначения")
            }
        }

        private fun lifecycleErrors(id: String, life: ExitLifecyclePolicy) {
            if (life.idleTimeoutMs !in 1_000..86_400_000 ||
                life.firstFlowTimeoutMs !in 1_000..45_000 ||
                life.startupTimeoutMs !in 1_000..45_000 ||
                life.maxPendingFlows !in 1..1_000
            ) {
                issue(id, "lifecycle", "Недопустимые ограничения ожидания или простоя")
            }
        }

        private fun checkChannels() {
            policy.channels.forEach { channel ->
                if (channel.id.isBlank() || channel.name.isBlank()) issue(channel.id, "channel", "Канал без идентификатора или названия")
                if (channel.owner !in scopes) issue(channel.id, "scope", "Схема канала отсутствует")
                targetErrors(channel.target, channel.owner, channel.id)
                lifecycleErrors(channel.id, channel.lifecycle)
            }
        }

        private fun checkExits() {
            policy.profilePolicies.forEach { profile ->
                if (profile.profileId !in inventory.profileIds) issue(profile.profileId, "profile", "Конфиг отсутствует")
                lifecycleErrors(profile.profileId, profile.lifecycle)
            }
            policy.folderPolicies.forEach { folder ->
                if (folder.folderId !in inventory.folderMembers) issue(folder.folderId, "folder", "Папка отсутствует")
                if (folder.preferredProfileId != null && folder.preferredProfileId !in inventory.folderMembers[folder.folderId].orEmpty()) {
                    issue(folder.folderId, "preferred", "Предпочтительный конфиг не принадлежит папке")
                }
                if (folder.freshnessMs !in 1_000..300_000 ||
                    folder.cooldownMs !in 0..300_000
                ) {
                    issue(folder.folderId, "health", "Недопустимые сроки проверки")
                }
                lifecycleErrors(folder.folderId, folder.lifecycle)
            }
        }
    }
}
