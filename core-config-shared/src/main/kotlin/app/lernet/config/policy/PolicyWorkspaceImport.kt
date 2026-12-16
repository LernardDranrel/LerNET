package app.lernet.config.policy

import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.ProfileSource
import app.lernet.config.transfer.TransferBoard
import app.lernet.config.transfer.TransferBundle
import app.lernet.config.transfer.TransferCodec
import app.lernet.config.transfer.remapLibrary
import app.lernet.routing.ConditionCodec
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyIdRemap
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree

data class PolicyImportPlan(val before: PolicyWorkspace, val after: PolicyWorkspace)

/** Raised only when the platform refused a stale archive before mutating its store. */
class ImportSourceChanged : IllegalStateException(
    "Библиотека или схема изменилась. Откройте архив ещё раз и проверьте содержимое.",
)

object PolicyWorkspaceImport {
    /** Platform stores share this representation; flattened join/positions become explicit structured data. */
    fun canonicalLegacy(bundle: TransferBundle): TransferBundle {
        val migrated = PolicyMigration.migrate(bundle).saved
        val conditions = migrated.trees.flatMap { it.nodes }.associate { it.id to it.conditions }
        val identities = bundle.rules.associate { it.id to it.id }
        val ownerRules = bundle.rules.groupBy { it.ownerId }
        val layouts = bundle.profiles.associate { profile ->
            profile.id to TransferCodec.layoutWithPositions(
                profile.canvasLayout,
                ownerRules[profile.id].orEmpty(), identities
            )
        } + bundle.groups.associate { group ->
            val owner = "grp_${group.id}"
            owner to TransferCodec.layoutWithPositions(group.canvasLayout, ownerRules[owner].orEmpty(), identities)
        }
        val positions = TransferBoard.ruleIndex(layouts)
        return bundle.copy(
            profiles = bundle.profiles.map { profile ->
                profile.copy(
                    source = ProfileSource.entries.firstOrNull { it.name == profile.source }?.name ?: ProfileSource.JSON_PASTE.name,
                    dnsPolicy = DnsPolicy.fromStorage(profile.dnsPolicy).name,
                    canvasLayout = layouts[profile.id],
                )
            },
            groups = bundle.groups.map { it.copy(canvasLayout = layouts["grp_${it.id}"]) },
            rules = bundle.rules.map { rule ->
                rule.copy(
                    blocksJson = ConditionCodec.encode(conditions.getValue(rule.id)), join = "AND",
                    position = positions[rule.ownerId]?.point(rule.id),
                )
            },
        )
    }

    fun remap(workspace: PolicyWorkspace, newId: () -> String): PolicyWorkspace {
        val policies = listOf(workspace.saved, workspace.draft) + workspace.otherTemplates.flatMap { listOf(it.saved, it.draft) }
        val references = References(workspace.legacy)
        policies.forEach(references::collect)
        val mapping = references.remap(newId)
        val legacy = workspace.legacy.remapLibrary(mapping, newId).copy(scope = "all")
        return workspace.copy(
            legacy = legacy, saved = mapping.apply(workspace.saved), draft = mapping.apply(workspace.draft),
            otherTemplates = workspace.otherTemplates.map { it.copy(saved = mapping.apply(it.saved), draft = mapping.apply(it.draft)) },
        )
    }

    // Missing references in an invalid draft also need isolated IDs to prevent accidental local matches.
    private class References(legacy: TransferBundle) {
        private val profileRefs = legacy.profiles.map { it.id }.toMutableSet()
        private val folderRefs = legacy.groups.map { it.id }.toMutableSet()
        private val channelRefs = mutableSetOf<String>()
        private val nodeRefs = legacy.rules.map { it.id }.toMutableSet()

        fun remap(newId: () -> String) = PolicyIdRemap(
            profiles = profileRefs.associateWith { newId() },
            folders = folderRefs.associateWith { newId() },
            nodes = nodeRefs.associateWith { newId() },
            channels = channelRefs.associateWith { newId() },
        )

        fun collect(policy: NetworkPolicy) {
            collect(policy.device)
            policy.trees.forEach(::collect)
            policy.channels.forEach { channel ->
                channelRefs += channel.id
                scope(channel.owner)
                target(channel.target)
            }
            policy.profilePolicies.forEach { profileRefs += it.profileId }
            policy.folderPolicies.forEach { folder ->
                folderRefs += folder.folderId
                folder.preferredProfileId?.let { profileRefs += it }
            }
        }

        private fun collect(tree: PolicyTree) {
            scope(tree.scope)
            target(tree.defaultTarget)
            tree.nodes.forEach { node ->
                nodeRefs += node.id
                node.parentId?.let { nodeRefs += it }
                target(node.target)
            }
            tree.positions.keys.forEach { key ->
                when {
                    key == PolicyCanvasKeys.ROOT -> Unit
                    key.startsWith("channel:") -> channelRefs += key.removePrefix("channel:")
                    else -> nodeRefs += PolicyCanvasKeys.nodeId(key)
                }
            }
        }

        private fun scope(scope: PolicyScope) {
            when (scope) {
                PolicyScope.Device -> Unit
                is PolicyScope.Profile -> profileRefs += scope.id
                is PolicyScope.Folder -> folderRefs += scope.id
            }
        }

        private fun target(target: PolicyTarget) {
            when (target) {
                PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> Unit
                is PolicyTarget.Profile -> {
                    profileRefs += target.id
                    target.routeScope?.let(::scope)
                }
                is PolicyTarget.Folder -> {
                    folderRefs += target.id
                    target.routeScope?.let(::scope)
                }
                is PolicyTarget.Channel -> channelRefs += target.id
            }
        }
    }
}
