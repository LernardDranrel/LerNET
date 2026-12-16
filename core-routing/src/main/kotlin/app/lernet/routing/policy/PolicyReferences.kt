package app.lernet.routing.policy

import app.lernet.routing.FieldError
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RouteTree

/** References, protected inheritance and cycles are checked across trees and shared channels. */
internal object PolicyReferences {
    private const val LIMIT = 50_000

    fun validate(policy: NetworkPolicy): List<FieldError> = Inspector(policy).validate()

    private data class Visit(
        val path: Set<Any>,
        val id: String?,
        val location: String,
        val protected: Boolean = false,
    )

    private class Inspector(policy: NetworkPolicy) {
        private val trees = (listOf(policy.device) + policy.trees).associateBy { it.scope }
        private val channels = policy.channels.associateBy { it.id }
        private val nodes = trees.values.flatMap { it.nodes }.associateBy { it.id }
        private val errors = linkedSetOf<FieldError>()
        private val projections = mutableMapOf<PolicyScope, List<PolicyPath>>()
        private var inspected = 0

        /** Platform filtering only removes paths. Follow each portable branch once, including foreign-only leaves. */
        private fun paths(tree: PolicyTree): List<PolicyPath> = projections.getOrPut(tree.scope) {
            RoutePlatform.entries.flatMap { PolicyPaths.project(tree, it).paths }.distinctBy { it.nodeIds.last() }
        }

        fun validate(): List<FieldError> {
            for (tree in trees.values) {
                val root = Visit(setOf(tree.scope), null, treeLabel(tree.scope))
                inspectTree(tree, root)
                if (inspected > LIMIT) break
            }
            for (channel in channels.values) {
                if (inspected > LIMIT) break
                val root = Visit(setOf(PolicyTarget.Channel(channel.id)), channel.id, "Канал «${channel.name}»")
                inspect(channel.target, root)
            }
            return errors.toList()
        }

        private fun inspectTree(tree: PolicyTree, visit: Visit) {
            for (branch in paths(tree)) {
                if (inspected > LIMIT) return
                val id = branch.nodeIds.last()
                val child = visit.copy(
                    id = id, protected = visit.protected || branch.protected,
                    location = "${visit.location} → ${branchLabel(id)}"
                )
                inspect(branch.target, child)
            }
            inspect(tree.defaultTarget, visit.copy(location = "${visit.location} → путь по умолчанию"))
        }

        private fun inspect(target: PolicyTarget, visit: Visit) {
            if (++inspected > LIMIT) {
                errors += FieldError(null, "size", "Слишком сложная сеть ссылок между схемами")
                return
            }
            if (visit.path.size - 1 > RouteTree.MAX_DEPTH) {
                errors += FieldError(visit.id, "reference", "Слишком длинная цепочка схем и каналов")
                return
            }
            when (target) {
                PolicyTarget.Direct -> if (visit.protected) {
                    errors += FieldError(
                        visit.id, "protection", "${visit.location}: выбран путь «Напрямую», но для всей ветки запрещён прямой выход."
                    )
                }
                PolicyTarget.Block, PolicyTarget.CurrentExit -> Unit
                is PolicyTarget.Channel -> inspectChannel(target, visit)
                is PolicyTarget.Profile -> inspectExit(target.routeScope, target.fallback, visit)
                is PolicyTarget.Folder -> inspectExit(target.routeScope, target.fallback, visit)
            }
        }

        private fun inspectChannel(target: PolicyTarget.Channel, visit: Visit) {
            if (target in visit.path) {
                errors += FieldError(visit.id, "reference", "Цикл ссылок на канал")
                return
            }
            val channel = channels.getValue(target.id)
            val location = "${visit.location} → канал «${channel.name}»"
            inspect(channel.target, visit.copy(path = visit.path + target, location = location))
        }

        private fun inspectExit(scope: PolicyScope?, fallback: UnavailableFallback, visit: Visit) {
            if (visit.protected && fallback == UnavailableFallback.DIRECT) {
                errors += FieldError(visit.id, "protection", "${visit.location}: прямой запасной путь противоречит запрету для всей ветки.")
            }
            if (scope == null) return
            if (scope in visit.path) {
                errors += FieldError(visit.id, "reference", "Цикл ссылок на схему")
                return
            }
            val location = "${visit.location} → ${treeLabel(scope)}"
            inspectTree(trees.getValue(scope), visit.copy(path = visit.path + scope, location = location))
        }

        private fun branchLabel(id: String): String {
            val node = nodes.getValue(id)
            return if (PolicyOtherwise.isOtherwise(node)) "ИНАЧЕ" else "правило «${node.title.ifBlank { node.id }}»"
        }

        private fun treeLabel(scope: PolicyScope): String = when (scope) {
            PolicyScope.Device -> "Схема устройства"
            is PolicyScope.Profile -> "Дерево конфига"
            is PolicyScope.Folder -> "Дерево папки"
        }
    }
}
