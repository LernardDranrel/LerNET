package app.lernet.config.transfer

import app.lernet.routing.RouteTree
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.routing.policy.PolicyChannel
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.routing.policy.PolicyValidator
import java.io.InputStream
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A routing document contains rules and board positions. It has no connection credentials. */
@Serializable
data class RouteScheme(
    val title: String,
    val format: String = FORMAT,
    val version: Int = 1,
    val rules: List<TransferRule>? = null,
    val layout: Map<String, PolicyCanvasPoint> = emptyMap(),
    val tree: PolicyTree? = null,
    val channels: List<PolicyChannel> = emptyList(),
) {
    val count get() = rules?.size ?: tree?.nodes.orEmpty().size
    val expert get() = tree != null

    fun encode(): String {
        validate()
        return json.encodeToString(this).also { schemeCheck(it.toByteArray().size <= MAX_BYTES, SchemeIssue.SIZE) }
    }

    private fun validate() {
        schemeCheck(format == FORMAT && version == 1, SchemeIssue.VERSION)
        schemeCheck(title.isNotBlank() && (rules != null) != (tree != null), SchemeIssue.CONTENT)
        if (rules != null) validateVpn(rules) else validateExpert(requireNotNull(tree))
    }

    private fun validateVpn(rules: List<TransferRule>) {
        val ids = rules.mapTo(hashSetOf()) { it.id }
        schemeCheck(channels.isEmpty(), SchemeIssue.CONTENT)
        schemeCheck(
            layout.all { (key, point) ->
                point.isValid() && (TransferBoard.ruleId(key)?.let(ids::contains) != false)
            },
            SchemeIssue.LAYOUT
        )
        try {
            TransferCodec.validate(
                TransferBundle(
                    scope = "group",
                    groups = listOf(TransferGroup("scheme", title, emptyList())), profiles = emptyList(), rules = rules
                )
            )
        } catch (_: IllegalArgumentException) {
            throw InvalidScheme(SchemeIssue.RULES)
        }
    }

    private fun validateExpert(source: PolicyTree) {
        schemeCheck(layout.isEmpty(), SchemeIssue.CONTENT)
        schemeCheck(source.nodes.size <= 10_000 && channels.size <= 10_000, SchemeIssue.ELEMENTS)
        val ids = source.nodes.associateBy { it.id }
        schemeCheck(
            source.nodes.size == ids.size &&
                source.nodes.all { node ->
                    if (node.id.isBlank()) return@all false
                    var id = node.parentId
                    var depth = 1
                    while (id != null) {
                        if (++depth > RouteTree.MAX_DEPTH) return@all false
                        val parent = ids[id] ?: return@all false
                        id = parent.parentId
                    }
                    true
                },
            SchemeIssue.RULES
        )
        val owned = validateChannels(source)
        val validKeys = buildSet {
            add(PolicyCanvasKeys.ROOT)
            owned.mapTo(this, PolicyCanvasKeys::channel)
            ids.keys.mapTo(this, PolicyCanvasKeys::node)
        }
        schemeCheck(source.positions.all { (key, point) -> point.isValid() && key in validKeys }, SchemeIssue.LAYOUT)
    }

    private fun validateChannels(source: PolicyTree): Set<String> {
        val owned = channels.mapTo(hashSetOf()) { it.id }
        fun available(target: PolicyTarget) = target !is PolicyTarget.Channel || target.id in owned
        schemeCheck(
            owned.size == channels.size &&
                available(source.defaultTarget) &&
                channels.all { it.id.isNotBlank() && it.name.isNotBlank() && it.owner == source.scope && available(it.target) } &&
                source.nodes.all { available(it.target) },
            SchemeIssue.CHANNEL
        )
        return owned
    }

    fun forVpnOwner(owner: String): Pair<List<TransferRule>, Map<String, PolicyCanvasPoint>> {
        val source = rules ?: throw InvalidScheme(SchemeIssue.VPN)
        schemeCheck(owner.isNotBlank(), SchemeIssue.CHANGED)
        validate()
        val ids = source.associate { it.id to UUID.randomUUID().toString() }
        val mapped = layout.mapKeys { (key, _) -> TransferBoard.remap(key, ids) }.toMutableMap()
        source.forEach { rule ->
            val old = rule.position ?: return@forEach
            val key = "rule:${ids.getValue(rule.id)}"
            if ("axis" !in mapped || key !in mapped) {
                mapped.putIfAbsent("pin:$key", old.point())
            }
        }
        return source.map {
            it.copy(id = ids.getValue(it.id), ownerId = owner, parentId = TransferCodec.remapParentId(it.parentId, ids))
        } to mapped
    }

    fun forExpertScope(policy: NetworkPolicy, scope: PolicyScope, inventory: PolicyInventory): NetworkPolicy {
        val source = tree ?: throw InvalidScheme(SchemeIssue.EXPERT)
        validate()
        val ids = source.nodes.associate { it.id to UUID.randomUUID().toString() }
        val channelIds = remapChannels(policy, source.scope, scope)
        val mapping = TargetMapping(source.scope, scope, channelIds)
        val tree = source.copy(
            scope = scope, defaultTarget = mapping.target(source.defaultTarget),
            nodes = source.nodes.map {
                it.copy(
                    id = ids.getValue(it.id),
                    parentId = it.parentId?.let { parent ->
                        requireNotNull(ids[parent]) { "У правила отсутствует родитель" }
                    },
                    target = mapping.target(it.target)
                )
            },
            positions = source.positions.mapKeys { (key, _) ->
                when {
                    key == PolicyCanvasKeys.ROOT -> key
                    key.startsWith("channel:") -> PolicyCanvasKeys.channel(channelIds.getValue(key.removePrefix("channel:")))
                    else -> PolicyCanvasKeys.node(
                        requireNotNull(ids[PolicyCanvasKeys.nodeId(key)]) { "Позиция указывает на отсутствующее правило" }
                    )
                }
            }
        )
        val next = policy.copy(
            device = if (scope == PolicyScope.Device) tree else policy.device,
            trees = if (scope == PolicyScope.Device) policy.trees else policy.trees.filterNot { it.scope == scope } + tree,
            channels = policy.channels.filterNot { it.owner == scope } + channels.map {
                it.copy(id = channelIds.getValue(it.id), owner = scope, target = mapping.target(it.target))
            }
        )
        validatePolicy(next, inventory, tree)
        return next
    }

    private class TargetMapping(
        private val from: PolicyScope,
        private val scope: PolicyScope,
        private val channelIds: Map<String, String>,
    ) {
        private fun scoped(reference: PolicyScope?) = if (reference == from) scope else reference

        fun target(old: PolicyTarget): PolicyTarget = when (old) {
            is PolicyTarget.Channel -> old.copy(id = channelIds.getValue(old.id))
            is PolicyTarget.Folder ->
                old.copy(
                    id = if (from == PolicyScope.Folder(old.id) && scope is PolicyScope.Folder) scope.id else old.id,
                    routeScope = scoped(old.routeScope)
                )
            is PolicyTarget.Profile ->
                old.copy(
                    id = if (from == PolicyScope.Profile(old.id) && scope is PolicyScope.Profile) scope.id else old.id,
                    routeScope = scoped(old.routeScope)
                )
            PolicyTarget.Direct, PolicyTarget.Block, PolicyTarget.CurrentExit -> old
        }
    }

    private fun remapChannels(policy: NetworkPolicy, from: PolicyScope, scope: PolicyScope): Map<String, String> {
        val foreign = policy.channels.filterNot { it.owner == scope }.mapTo(hashSetOf()) { it.id }
        return channels.associate { channel ->
            val id = if (scope == from) {
                channel.id
            } else {
                UUID.nameUUIDFromBytes(
                    json.encodeToString(listOf(json.encodeToString(scope), channel.id)).toByteArray()
                ).toString()
            }
            schemeCheck(id !in foreign, SchemeIssue.CHANNEL)
            channel.id to id
        }
    }

    private fun validatePolicy(next: NetworkPolicy, inventory: PolicyInventory, tree: PolicyTree) {
        val scope = tree.scope
        val errors = PolicyValidator.validate(next, inventory)
        errors.firstOrNull()?.let { error ->
            throw InvalidScheme(
                when (error.field) {
                    "profile", "folder", "inventory" -> SchemeIssue.EXIT
                    "channel" -> SchemeIssue.CHANNEL
                    "position" -> SchemeIssue.LAYOUT
                    "scope" -> SchemeIssue.SCOPE
                    "target" -> {
                        val usesCurrent = tree.defaultTarget == PolicyTarget.CurrentExit ||
                            tree.nodes.any { it.target == PolicyTarget.CurrentExit } ||
                            next.channels.any { it.owner == scope && it.target == PolicyTarget.CurrentExit }
                        if (scope == PolicyScope.Device && usesCurrent) SchemeIssue.DEVICE else SchemeIssue.RULES
                    }
                    else -> SchemeIssue.RULES
                }
            )
        }
    }

    companion object {
        const val FORMAT = "lernet-route-scheme"
        private const val MAX_BYTES = 8 * 1024 * 1024
        private val json = Json {
            encodeDefaults = true
            prettyPrint = true
        }
        fun vpn(title: String, rules: List<TransferRule>, layout: Map<String, PolicyCanvasPoint>) =
            RouteScheme(title, rules = rules.map { it.copy(ownerId = "grp_scheme") }, layout = layout)
        fun expert(title: String, tree: PolicyTree, policy: NetworkPolicy) =
            RouteScheme(title, tree = tree, channels = policy.channels.filter { it.owner == tree.scope })

        fun read(input: InputStream): RouteScheme = decode(readSchemeText(input, MAX_BYTES))

        fun decode(raw: String): RouteScheme = try {
            parseScheme(raw, json, MAX_BYTES).also { it.validate() }
        } catch (invalid: InvalidScheme) {
            throw invalid
        } catch (_: RuntimeException) {
            throw InvalidScheme(SchemeIssue.MALFORMED)
        }
    }
}
