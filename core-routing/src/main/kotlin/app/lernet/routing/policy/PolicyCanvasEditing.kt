package app.lernet.routing.policy

/** A canvas patch never replaces rules with the snapshot used to render a gesture. */
object PolicyCanvasEditing {
    fun update(
        policy: NetworkPolicy,
        scope: PolicyScope,
        points: Map<String, PolicyCanvasPoint>,
        clear: Boolean = false,
        inventory: PolicyInventory? = null,
    ): NetworkPolicy {
        val stored = if (scope == PolicyScope.Device) policy.device else policy.trees.firstOrNull { it.scope == scope }
        // A newly selected folder or profile already has an implicit board in the editor.
        // Materialise that board only for a valid first placement on a known owner.
        if (stored == null && (clear || !knownOwner(scope, inventory))) return policy
        val original = stored ?: PolicyEditing.tree(policy, scope)
        val validPoints = points.filterValues { it.isValid() }
        val tree = withMovedDefault(original, validPoints.keys)
        val keys = tree.nodes.map { PolicyCanvasKeys.node(it.id) }.toSet() + PolicyCanvasKeys.ROOT +
            policy.channels.filter { it.owner == scope }.map { PolicyCanvasKeys.channel(it.id) }
        val accepted = validPoints.filterKeys { it in keys }
        if (stored == null && accepted.isEmpty()) return policy
        val existing = if (clear) emptyMap() else tree.positions.filter { (key, point) -> key in keys && point.isValid() }
        val updated = tree.copy(positions = existing + accepted)
        return if (scope == PolicyScope.Device) {
            policy.copy(device = updated)
        } else if (stored == null) {
            policy.copy(trees = policy.trees + updated)
        } else {
            policy.copy(trees = policy.trees.map { if (it.scope == scope) updated else it })
        }
    }

    private fun knownOwner(scope: PolicyScope, inventory: PolicyInventory?): Boolean = when (scope) {
        PolicyScope.Device -> false
        is PolicyScope.Profile -> inventory != null && scope.id in inventory.profileIds
        is PolicyScope.Folder -> inventory != null && scope.id in inventory.folderMembers
    }

    private fun withMovedDefault(original: PolicyTree, keys: Set<String>): PolicyTree {
        if (keys.isEmpty()) return original
        val stored = original.nodes.mapTo(mutableSetOf()) { PolicyCanvasKeys.node(it.id) }
        val pending = keys - stored - PolicyCanvasKeys.ROOT
        if (pending.isEmpty()) return original
        val displayed = PolicyBranchEditing.displayTree(original)
        return if (displayed.nodes.any { PolicyCanvasKeys.node(it.id) in pending }) displayed else original
    }
}
