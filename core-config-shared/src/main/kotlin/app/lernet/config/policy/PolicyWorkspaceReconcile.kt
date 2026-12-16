package app.lernet.config.policy

import app.lernet.config.transfer.TransferBundle
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree

data class PolicyReconcileResult(val workspace: PolicyWorkspace, val notes: List<String>)

/** Inventory deletion becomes a visible block, never an implicit direct fallback. */
object PolicyWorkspaceReconcile {
    fun reconcile(before: PolicyWorkspace, bundle: TransferBundle): PolicyReconcileResult {
        val canonical = bundle.copy(scope = "all")
        if (before.legacy.copy(scope = "all").withSelection(null, null) == canonical.withSelection(null, null)) {
            return PolicyReconcileResult(before.copy(legacy = canonical), emptyList())
        }
        val change = InventoryChange(
            PolicyMigration.migrate(before.legacy).saved,
            PolicyMigration.migrate(bundle).saved,
            PolicyMigration.inventory(bundle),
            nextRevision(before.saved.revision, before.draft.revision),
        )
        val saved = change.reconcile(before.saved)
        val draft = if (before.draft == before.saved) saved else change.reconcile(before.draft)
        val others = before.otherTemplates.map { template ->
            val updated = change.reconcile(template.saved)
            template.copy(saved = updated, draft = if (template.draft == template.saved) updated else change.reconcile(template.draft))
        }
        val workspace = before.copy(legacy = bundle, saved = saved, draft = draft, otherTemplates = others)
        return PolicyReconcileResult(workspace, change.notes.toList())
    }

    private class InventoryChange(
        oldMigration: NetworkPolicy,
        private val newMigration: NetworkPolicy,
        private val inventory: PolicyInventory,
        private val revision: Long,
    ) {
        val notes = linkedSetOf<String>()
        private val oldTrees = oldMigration.trees.associateBy { it.scope }
        private val migratedTrees = newMigration.trees.associateBy { it.scope }
        private val oldChannels = oldMigration.channels.associateBy { it.id }
        private val oldFolderPolicies = oldMigration.folderPolicies.associateBy { it.folderId }
        private val newFolderPolicies = newMigration.folderPolicies.associateBy { it.folderId }

        fun reconcile(policy: NetworkPolicy): NetworkPolicy {
            val retained = policy.trees.filter { exists(it.scope, inventory) }.map(::refreshTree)
            val added = newMigration.trees.filter { tree -> retained.none { it.scope == tree.scope } }
            val channels = mergeChannels(policy, retained, added)
            val trees = retained + added
            val targets = AvailableTargets(trees.map { it.scope }.toSet() + PolicyScope.Device, channels)
            return policy.copy(
                revision = revision,
                device = targets.tree(policy.device),
                trees = trees.map(targets::tree),
                channels = channels.map { it.copy(target = targets.target(it.target, it.name)) },
                folderPolicies = mergeFolders(policy),
                profilePolicies = policy.profilePolicies.filter { it.profileId in inventory.profileIds },
            )
        }

        private fun refreshTree(tree: PolicyTree): PolicyTree {
            val previous = oldTrees[tree.scope]
            if (!sameRoutes(tree, previous)) return tree
            val refreshed = migratedTrees.getValue(tree.scope)
            if (tree.positions == previous?.positions) return refreshed
            return refreshed.copy(positions = refreshed.positions + tree.positions)
        }

        private fun mergeChannels(policy: NetworkPolicy, retained: List<PolicyTree>, added: List<PolicyTree>): List<PolicyChannel> {
            val addedScopes = added.mapTo(hashSetOf()) { it.scope }
            val refreshedScopes = retained.filter { tree -> sameRoutes(tree, migratedTrees[tree.scope]) }.map { it.scope }.toSet()
            val retainedChannels = policy.channels.filter { exists(it.owner, inventory) }.filterNot { channel ->
                channel.owner in refreshedScopes && channel == oldChannels[channel.id]
            }
            return retainedChannels + newMigration.channels.filter { channel ->
                (channel.owner in refreshedScopes || channel.owner in addedScopes) &&
                    retainedChannels.none { it.id == channel.id }
            }
        }

        private fun mergeFolders(policy: NetworkPolicy): List<FolderPolicy> {
            val policies = policy.folderPolicies.filter { it.folderId in inventory.folderMembers }.map { folder ->
                val refreshed = if (folder == oldFolderPolicies[folder.folderId]) newFolderPolicies.getValue(folder.folderId) else folder
                val members = inventory.folderMembers.getValue(folder.folderId)
                refreshed.copy(preferredProfileId = refreshed.preferredProfileId?.takeIf { it in members })
            }
            return policies + newMigration.folderPolicies.filter { fresh -> policies.none { it.folderId == fresh.folderId } }
        }

        private inner class AvailableTargets(
            private val scopes: Set<PolicyScope>,
            private val channels: List<PolicyChannel>,
        ) {
            private val channelIds = channels.mapTo(hashSetOf()) { it.id }

            fun target(target: PolicyTarget, label: String): PolicyTarget {
                val valid = when (target) {
                    PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> true
                    is PolicyTarget.Channel -> target.id in channelIds
                    is PolicyTarget.Profile ->
                        target.id in inventory.profileIds &&
                            (target.routeScope?.let { it in scopes && owns(target.id, it, inventory) } ?: true)
                    is PolicyTarget.Folder ->
                        target.id in inventory.folderMembers &&
                            (target.routeScope == null || target.routeScope in scopes)
                }
                if (valid) return target
                notes += "Ветка «$label» блокируется: её конфиг, папка или канал удалены либо перенесены. Выберите новый выход."
                return PolicyTarget.Block
            }

            fun tree(tree: PolicyTree) = tree.copy(
                defaultTarget = target(tree.defaultTarget, scopeLabel(tree.scope)),
                nodes = tree.nodes.map { node -> node.copy(target = target(node.target, node.title.ifBlank { node.id })) },
                positions = tree.positions.filterKeys { key ->
                    key == PolicyCanvasKeys.ROOT ||
                        tree.nodes.any { PolicyCanvasKeys.node(it.id) == key } ||
                        channels.any { it.owner == tree.scope && key == PolicyCanvasKeys.channel(it.id) }
                },
            )
        }
    }

    private fun exists(scope: PolicyScope, inventory: PolicyInventory): Boolean = when (scope) {
        PolicyScope.Device -> true
        is PolicyScope.Profile -> scope.id in inventory.profileIds
        is PolicyScope.Folder -> scope.id in inventory.folderMembers
    }

    private fun sameRoutes(left: PolicyTree, right: PolicyTree?): Boolean =
        right != null && left.copy(positions = emptyMap()) == right.copy(positions = emptyMap())

    private fun owns(profileId: String, scope: PolicyScope, inventory: PolicyInventory): Boolean = when (scope) {
        PolicyScope.Device -> false
        is PolicyScope.Profile -> scope.id == profileId
        is PolicyScope.Folder -> profileId in inventory.folderMembers[scope.id].orEmpty()
    }

    private fun scopeLabel(scope: PolicyScope): String = when (scope) {
        PolicyScope.Device -> "маршрут устройства по умолчанию"
        is PolicyScope.Profile -> "конфиг ${scope.id}"
        is PolicyScope.Folder -> "папка ${scope.id}"
    }
}
