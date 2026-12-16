package app.lernet.ui.controls

import app.lernet.config.model.DisplayNames
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.routing.RoutePlatform
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyExit
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.VpnEntryRules

/** An opaque generation token. Never carry the profile bodies into dialog or saved state. */
class PcbLibraryRevision

/**
 * Routing inputs for one dry run. Positions and numeric revisions don't invalidate a result.
 * An edited child, switched channel, changed inventory or other template does.
 */
data class PcbProbeRevision(
    val scope: PolicyScope,
    val board: PolicyTree,
    val policy: NetworkPolicy?,
    val inventory: PcbLibraryRevision?,
    val template: String?,
    val vpn: VpnEntryRules? = null,
)

class PcbProbeCatalog(
    tree: PolicyTree,
    policy: NetworkPolicy? = null,
    inventory: PcbLibraryRevision? = null,
    profiles: Map<String, String> = emptyMap(),
    folders: Map<String, String> = emptyMap(),
    template: String? = null,
    val vpn: VpnEntryRules? = null,
) {
    private val exits = DisplayNames.indexed(profiles)
    private val groups = DisplayNames.indexed(folders)
    private val channels = policy?.channels?.associate { it.id to it.name }?.let { DisplayNames.indexed(it) }

    val revision = PcbProbeRevision(
        tree.scope, tree.withoutPositions(),
        policy?.copy(
            revision = 0L,
            device = policy.device.withoutPositions(),
            trees = policy.trees.map { it.withoutPositions() },
        ),
        inventory, template, vpn
    )

    private val linked = if (policy == null) listOf(tree) else linkedTrees(tree, policy)
    private val nodes = linked.flatMap { it.nodes }
    private val titles = nodes.associate { it.id to it.title }
    val networks = linked.flatMap { it.boardNetworks() }.distinct().sortedBy(ConnectionNetworkSelector::caption)
    fun owners(platform: RoutePlatform) = packetOwners(nodes, platform)
    fun title(id: String) = titles[id]

    fun describe(exit: PolicyExit): String {
        val outlet = when (val target = exit.target) {
            is PolicyTarget.Profile -> exits[target.id]?.let { "Кассета «$it»" } ?: "Кассета"
            is PolicyTarget.Folder -> groups[target.id]?.let { "Папка «$it»" } ?: "Папка"
            is PolicyTarget.Channel -> channel(target.id)
            else -> PcbSocket.forTarget(target).caption
        }
        val path = exit.channelPath.ifEmpty { listOfNotNull(exit.channelId) }
        return (path.map(::channel) + outlet).joinToString(" → ")
    }

    // Ordinary VPN named channels are their own labels. Expert IDs must never be shown as names.
    private fun channel(id: String): String = (if (channels == null) id else channels[id])
        ?.takeIf(String::isNotBlank)?.let { "Канал «$it»" } ?: "Канал"

    private fun PolicyTree.withoutPositions() = if (positions.isEmpty()) this else copy(positions = emptyMap())

    /** Gather only reachable names and networks, including downstream rules behind a chain of channels. */
    private fun linkedTrees(tree: PolicyTree, policy: NetworkPolicy): List<PolicyTree> {
        val all = (policy.trees + policy.device + tree).associateBy { it.scope }
        val links = policy.channels.associateBy { it.id }
        val pending = ArrayDeque<PolicyTarget>()
        val used = linkedMapOf<PolicyScope, PolicyTree>()
        val channelsSeen = hashSetOf<String>()
        fun add(scope: PolicyScope?) {
            val board = all[scope] ?: return
            if (used.put(board.scope, board) != null) return
            pending += board.defaultTarget
            board.nodes.forEach { if (it.enabled && !it.detached) pending += it.target }
        }
        fun followChannel(id: String) {
            if (channelsSeen.add(id)) links[id]?.let { pending += it.target }
        }

        add(tree.scope)
        while (pending.isNotEmpty()) {
            when (val target = pending.removeFirst()) {
                is PolicyTarget.Folder -> add(target.routeScope)
                is PolicyTarget.Profile -> add(target.routeScope)
                is PolicyTarget.Channel -> followChannel(target.id)
                else -> Unit
            }
        }
        return used.values.toList()
    }
}
