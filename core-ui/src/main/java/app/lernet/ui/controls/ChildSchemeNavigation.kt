package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree

/** A branch enters a different scheme only at a terminal, possibly through one or more channels. */
fun PolicyOwners.childScheme(policy: NetworkPolicy, tree: PolicyTree, node: PolicyNode?): PolicyScope? {
    if (node == null || node.detached || tree.nodes.any { !it.detached && it.parentId == node.id }) return null
    val target = policy.resolveChannel(tree.scope, node.target) ?: return null
    val child = when (target) {
        is PolicyTarget.Profile -> target.routeScope
        is PolicyTarget.Folder -> target.routeScope
        else -> null
    } ?: return null
    val allowed = child != tree.scope && child in childScopes(target)
    return if (allowed) policy.trees.singleOrNull { it.scope == child }?.scope else null
}

private fun NetworkPolicy.resolveChannel(owner: PolicyScope, initial: PolicyTarget): PolicyTarget? {
    var target = initial
    val visited = hashSetOf<String>()
    while (target is PolicyTarget.Channel) {
        val id = target.id
        if (!visited.add(id)) return null
        val channel = channels.singleOrNull { it.id == id } ?: return null
        if (channel.owner != owner) return null
        target = channel.target
    }
    return target
}

data class SchemeVisit(
    val source: PolicyScope,
    val branch: String,
    val child: PolicyScope,
    val list: Boolean,
    val level: String? = null,
)

/** Save identifiers, never a copy of the owner's draft. Returning must show the current rules. */
class SchemeTrail internal constructor(initial: List<SchemeVisit> = emptyList()) {
    internal var steps by mutableStateOf(initial)
        private set
    var returning by mutableStateOf<SchemeVisit?>(null)
        private set

    fun parent(scope: PolicyScope) = steps.lastOrNull()?.takeIf { it.child == scope }
    fun follow(visit: SchemeVisit) {
        val path = if (parent(visit.source) == null) emptyList() else steps
        val cycle = path.indexOfFirst { it.source == visit.child }
        returning = null
        steps = if (cycle >= 0) path.take(cycle) else path + visit
    }
    fun back(visit: SchemeVisit): Boolean {
        if (visit != steps.lastOrNull()) return false
        steps = steps.dropLast(1)
        returning = visit
        return true
    }
    fun arrived(scope: PolicyScope) {
        if (returning?.source == scope) returning = null
    }
    fun clear() {
        steps = emptyList()
        returning = null
    }
}

private fun PolicyScope.savedId() = when (this) {
    PolicyScope.Device -> "d"
    is PolicyScope.Profile -> "p$id"
    is PolicyScope.Folder -> "f$id"
}

private fun restoredScope(id: String): PolicyScope = when (id.first()) {
    'p' -> PolicyScope.Profile(id.drop(1))
    'f' -> PolicyScope.Folder(id.drop(1))
    else -> PolicyScope.Device
}

private val trailSaver = listSaver<SchemeTrail, String>(
    save = { history ->
        history.steps.flatMap {
            listOf(it.source.savedId(), it.branch, it.child.savedId(), it.list.toString(), it.level.orEmpty())
        }
    },
    restore = { data ->
        SchemeTrail(
            data.chunked(5).map {
                SchemeVisit(restoredScope(it[0]), it[1], restoredScope(it[2]), it[3].toBoolean(), it[4].ifEmpty { null })
            }
        )
    },
)

@Composable
fun rememberSchemeTrail(template: String = "") = rememberSaveable(template, saver = trailSaver) { SchemeTrail() }

@Composable
fun SchemeBackKey(owner: String, enabled: Boolean = true, go: () -> Unit) {
    InstrumentIconKey(go, Modifier.testTag("branch-scheme-back"), enabled) {
        KeyIcon(KeyGlyph.Next, Modifier.rotate(180f), description = "Вернуться к правилу · $owner")
    }
}
