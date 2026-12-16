package app.lernet.routing.policy

import app.lernet.routing.RouteTree

/** Both editors keep the same owners, order and reference rules, even before a tree is opened. */
object PolicyEditing {
    fun tree(policy: NetworkPolicy, scope: PolicyScope): PolicyTree =
        if (scope == PolicyScope.Device) {
            policy.device
        } else {
            policy.trees.firstOrNull { it.scope == scope } ?: PolicyTree(scope, defaultTarget = PolicyTarget.CurrentExit)
        }

    fun replaceTree(policy: NetworkPolicy, original: PolicyTree): NetworkPolicy {
        val updated = PolicyBranchEditing.synchronizeDefault(original)
        if (updated.scope == PolicyScope.Device) return policy.copy(device = updated)
        return policy.copy(trees = policy.trees.replaceOrAppend(updated) { it.scope == updated.scope })
    }

    private fun <T> List<T>.replaceOrAppend(value: T, isMatch: (T) -> Boolean): List<T> {
        val index = indexOfFirst(isMatch)
        if (index < 0) return this + value
        if (get(index) == value) return this
        return toMutableList().apply { set(index, value) }
    }

    private fun withOwner(policy: NetworkPolicy, scope: PolicyScope): NetworkPolicy =
        if (scope == PolicyScope.Device || policy.trees.any { it.scope == scope }) {
            policy
        } else {
            replaceTree(policy, tree(policy, scope))
        }

    fun ensureTargetTree(policy: NetworkPolicy, target: PolicyTarget): NetworkPolicy {
        val scope = when (target) {
            is PolicyTarget.Profile -> target.routeScope
            is PolicyTarget.Folder -> target.routeScope
            else -> null
        }
        return if (scope == null) policy else withOwner(policy, scope)
    }

    fun putNode(policy: NetworkPolicy, scope: PolicyScope, node: PolicyNode): NetworkPolicy {
        val edited = PolicyBranchEditing.putNode(tree(policy, scope), node)
        return ensureTargetTree(replaceTree(policy, edited), node.target)
    }

    fun putProfile(policy: NetworkPolicy, entry: ProfileExitPolicy) =
        policy.copy(profilePolicies = policy.profilePolicies.replaceOrAppend(entry) { it.profileId == entry.profileId })

    fun putFolder(policy: NetworkPolicy, entry: FolderPolicy) =
        policy.copy(folderPolicies = policy.folderPolicies.replaceOrAppend(entry) { it.folderId == entry.folderId })

    fun putChannel(policy: NetworkPolicy, channel: PolicyChannel): NetworkPolicy {
        val current = withOwner(policy, channel.owner)
        val channels = current.channels.replaceOrAppend(channel) { it.id == channel.id }
        return ensureTargetTree(current.copy(channels = channels), channel.target)
    }

    fun deleteChannel(policy: NetworkPolicy, id: String): NetworkPolicy {
        if (policy.channels.none { it.id == id } || PolicyChannelLinks(policy, id).inputs.isNotEmpty()) return policy
        val key = PolicyCanvasKeys.channel(id)
        fun clean(tree: PolicyTree) = if (key in tree.positions) tree.copy(positions = tree.positions - key) else tree
        return policy.copy(
            channels = policy.channels.filterNot { it.id == id },
            device = clean(policy.device),
            trees = policy.trees.map(::clean),
        )
    }

    /** Leaving a protected ancestor never silently enables a direct escape path. */
    fun moveBranch(tree: PolicyTree, node: PolicyNode, newParent: String?): PolicyNode {
        if (node.otherwise || node.parentId == newParent && !node.detached) return node
        val inherited = PolicyBranchEditing.inheritedProtection(tree, newParent)
        val keep = node.protected || PolicyBranchEditing.inheritedProtection(tree, node.parentId) && !inherited
        return node.copy(
            parentId = newParent, detached = false, protected = keep,
            target = if (keep || inherited) protectedTarget(node.target) else node.target
        )
    }

    fun protectedTarget(target: PolicyTarget): PolicyTarget = when (target) {
        PolicyTarget.Direct -> PolicyTarget.Block
        is PolicyTarget.Profile -> target.copy(fallback = UnavailableFallback.BLOCK)
        is PolicyTarget.Folder -> target.copy(fallback = UnavailableFallback.BLOCK)
        else -> target
    }

    fun canAddChild(node: PolicyNode): Boolean =
        node.otherwise || node.target == PolicyTarget.Direct || node.target == PolicyTarget.Block || node.target == PolicyTarget.CurrentExit
}

/**
 * An editor cannot enter a scope or wire a channel that already leads back to it.
 * Work backwards from the edited destination. The same walk carries the ban on
 * direct exits through an upstream protected branch, including nested trees.
 * Like PolicyReferences we consider both platforms and the compatibility default.
 */
class PolicyLinkRules(policy: NetworkPolicy, owner: PolicyScope, editingChannel: String? = null) {
    private val upstream = mutableSetOf<Any>()
    val protected: Boolean

    init {
        val reverse = mutableMapOf<Any, MutableSet<Any>>()
        val restricted = hashSetOf<Any>()
        fun connect(from: Any, target: PolicyTarget, locked: Boolean) {
            val to = when (target) {
                is PolicyTarget.Channel -> target
                is PolicyTarget.Profile -> target.routeScope
                is PolicyTarget.Folder -> target.routeScope
                else -> null
            } ?: return
            reverse.getOrPut(to) { mutableSetOf() }.add(from)
            if (locked) restricted += to
        }
        policy.channels.forEach { channel -> connect(PolicyTarget.Channel(channel.id), channel.target, false) }
        (listOf(policy.device) + policy.trees).forEach { tree ->
            connect(tree.scope, tree.defaultTarget, false)
            val children = tree.nodes.filter { it.enabled && !it.detached }.groupBy { it.parentId }
            val seen = hashSetOf<String>()
            fun visit(node: PolicyNode, inherited: Boolean, depth: Int) {
                if (depth > RouteTree.MAX_DEPTH || !seen.add(node.id)) return
                val guarded = inherited || node.protected
                val nested = children[node.id].orEmpty()
                if (nested.isEmpty()) {
                    connect(tree.scope, node.target, guarded)
                } else {
                    nested.forEach { visit(it, guarded, depth + 1) }
                }
            }
            children[null].orEmpty().forEach { visit(it, false, 1) }
        }
        val queue = ArrayDeque<Any>()
        queue.addLast(if (editingChannel == null) owner else PolicyTarget.Channel(editingChannel))
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            if (upstream.add(next)) reverse[next]?.let(queue::addAll)
        }
        protected = restricted.any { it in upstream }
    }

    fun mayEnter(scope: PolicyScope): Boolean = scope !in upstream
    fun mayUse(channelId: String): Boolean = PolicyTarget.Channel(channelId) !in upstream
}

/** Direct incoming references, plus the chain that could introduce a cycle or lose a protection. */
class PolicyChannelLinks(policy: NetworkPolicy, id: String) {
    class Input(
        val owner: PolicyScope,
        val branch: PolicyNode? = null,
        val channel: PolicyChannel? = null,
        val protected: Boolean = false,
        val inactive: Boolean = false,
    )

    private val target = PolicyTarget.Channel(id)
    val rules = PolicyLinkRules(policy, policy.channels.firstOrNull { it.id == id }?.owner ?: PolicyScope.Device, id)
    fun mayTarget(channelId: String): Boolean = rules.mayUse(channelId)

    val inputs: List<Input>
    val protected: Boolean

    init {
        inputs = buildList {
            (listOf(policy.device) + policy.trees).forEach { tree ->
                val byId = tree.nodes.associateBy { it.id }
                tree.nodes.forEach branch@{ node ->
                    val channel = node.target as? PolicyTarget.Channel ?: return@branch
                    if (channel != target) return@branch
                    var cursor: PolicyNode? = node
                    var locked = false
                    var inactive = false
                    val seen = hashSetOf<String>()
                    while (cursor != null && seen.add(cursor.id)) {
                        locked = locked || cursor.protected
                        inactive = inactive || !cursor.enabled || cursor.detached
                        cursor = cursor.parentId?.let(byId::get)
                    }
                    add(Input(tree.scope, branch = node, protected = locked, inactive = inactive))
                }
                // A materialised root "otherwise" may mirror the compatibility default
                // through several levels. Count its actual branch just once.
                if (tree.defaultTarget == target && !tree.mirroredDefault(target)) add(Input(tree.scope))
            }
            policy.channels.filter { it.id != id && it.target == target }.forEach { add(Input(it.owner, channel = it)) }
        }
        protected = rules.protected
    }

    private fun PolicyTree.mirroredDefault(target: PolicyTarget.Channel): Boolean {
        var tail = nodes.firstOrNull { it.parentId == null && it.otherwise && it.enabled && !it.detached } ?: return false
        val children = nodes.filter { it.enabled && !it.detached }.groupBy { it.parentId }
        val seen = hashSetOf<String>()
        while (seen.add(tail.id)) {
            val next = children[tail.id].orEmpty().maxWithOrNull(nodeOrder) ?: return tail.target == target
            if (next.conditions.blocks.isNotEmpty()) return false
            tail = next
        }
        return false
    }
}
