package app.lernet.config.transfer

import app.lernet.routing.policy.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.InputStream
import java.util.UUID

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
        return json.encodeToString(this).also { require(it.toByteArray().size <= MAX_BYTES) { "Схема больше 8 МБ" } }
    }

    private fun validate() {
        require(format == FORMAT && version == 1) { "Неподдерживаемый формат схемы LerNET" }
        require(title.isNotBlank() && (rules != null) != (tree != null)) { "Некорректное содержимое схемы" }
        if (rules != null) {
            require(channels.isEmpty() && layout.values.all { it.isValid() }) { "Повреждено расположение схемы" }
            TransferCodec.validate(TransferBundle(scope = "group", groups = listOf(TransferGroup("scheme", title, emptyList())),
                profiles = emptyList(), rules = rules))
        } else {
            val source = requireNotNull(tree)
            require(layout.isEmpty() && source.positions.values.all { it.isValid() } &&
                source.nodes.map { it.id }.distinct().size == source.nodes.size &&
                channels.all { it.owner == source.scope } && channels.map { it.id }.distinct().size == channels.size) { "Повреждена экспертная схема" }
        }
    }

    fun forVpnOwner(owner: String): Pair<List<TransferRule>, Map<String, PolicyCanvasPoint>> {
        val source = requireNotNull(rules) { "Выберите схему режима VPN" }
        validate()
        val ids = source.associate { it.id to UUID.randomUUID().toString() }
        val mapped = layout.mapKeys { (key, _) ->
            val field = key.removePrefix("pin:")
            if (field.startsWith("rule:")) {
                val id = requireNotNull(ids[field.removePrefix("rule:")]) { "Позиция указывает на отсутствующее правило" }
                (if (key.startsWith("pin:")) "pin:" else "") + "rule:" + id
            } else key
        }
        return source.map { it.copy(id = ids.getValue(it.id), ownerId = owner, parentId = TransferCodec.remapParentId(it.parentId, ids)) } to mapped
    }

    fun forExpertScope(policy: NetworkPolicy, scope: PolicyScope, inventory: PolicyInventory): NetworkPolicy {
        val source = requireNotNull(tree) { "Выберите схему режима Эксперт" }
        validate()
        val ids = source.nodes.associate { it.id to UUID.randomUUID().toString() }
        val channelIds = channels.associate { channel ->
            val id = if (scope == source.scope) channel.id else UUID.nameUUIDFromBytes(
                json.encodeToString(listOf(json.encodeToString(scope), channel.id)).toByteArray()).toString()
            require(policy.channels.none { it.id == id && it.owner != scope }) { "Канал с таким идентификатором принадлежит другой схеме" }
            channel.id to id
        }
        fun scoped(reference: PolicyScope?) = if (reference == source.scope) scope else reference
        fun target(old: PolicyTarget): PolicyTarget = when (old) {
            is PolicyTarget.Channel -> old.copy(id = channelIds[old.id] ?: old.id)
            is PolicyTarget.Folder -> old.copy(id = if (source.scope == PolicyScope.Folder(old.id) && scope is PolicyScope.Folder) scope.id else old.id,
                routeScope = scoped(old.routeScope))
            is PolicyTarget.Profile -> old.copy(id = if (source.scope == PolicyScope.Profile(old.id) && scope is PolicyScope.Profile) scope.id else old.id,
                routeScope = scoped(old.routeScope))
            else -> old
        }
        val tree = source.copy(scope = scope, defaultTarget = target(source.defaultTarget), nodes = source.nodes.map {
            it.copy(id = ids.getValue(it.id), parentId = it.parentId?.let { parent ->
                requireNotNull(ids[parent]) { "У правила отсутствует родитель" }
            }, target = target(it.target))
        }, positions = source.positions.mapKeys { (key, _) -> when {
            key == PolicyCanvasKeys.ROOT -> key
            key.startsWith("channel:") -> PolicyCanvasKeys.channel(channelIds[key.removePrefix("channel:")] ?: key.removePrefix("channel:"))
            else -> PolicyCanvasKeys.node(requireNotNull(ids[PolicyCanvasKeys.nodeId(key)]) { "Позиция указывает на отсутствующее правило" })
        } })
        val next = policy.copy(device = if (scope == PolicyScope.Device) tree else policy.device,
            trees = if (scope == PolicyScope.Device) policy.trees else policy.trees.filterNot { it.scope == scope } + tree,
            channels = policy.channels.filterNot { it.id in channelIds.values } + channels.map {
                it.copy(id = channelIds.getValue(it.id), owner = scope, target = target(it.target))
            })
        val errors = PolicyValidator.validate(next, inventory)
        require(errors.isEmpty()) { errors.take(3).joinToString("\n") { it.message } }
        return next
    }

    companion object {
        const val FORMAT = "lernet-route-scheme"
        private const val MAX_BYTES = 8 * 1024 * 1024
        private val json = Json { encodeDefaults = true; prettyPrint = true }
        fun vpn(title: String, rules: List<TransferRule>, layout: Map<String, PolicyCanvasPoint>) =
            RouteScheme(title, rules = rules.map { it.copy(ownerId = "grp_scheme") }, layout = layout)
        fun expert(title: String, tree: PolicyTree, policy: NetworkPolicy) =
            RouteScheme(title, tree = tree, channels = policy.channels.filter { it.owner == tree.scope })

        fun read(input: InputStream): RouteScheme {
            val output = java.io.ByteArrayOutputStream()
            val block = ByteArray(8192)
            while (true) {
                val count = input.read(block)
                if (count < 0) break
                require(output.size() + count <= MAX_BYTES) { "Схема больше 8 МБ" }
                output.write(block, 0, count)
            }
            return decode(output.toString("UTF-8"))
        }
        fun decode(raw: String): RouteScheme {
            require(raw.length <= MAX_BYTES) { "Схема больше 8 МБ" }
            val element = json.parseToJsonElement(raw)
            require((element as? JsonObject)?.get("format")?.jsonPrimitive?.content == FORMAT) { "Это не файл схемы LerNET" }
            return json.decodeFromJsonElement<RouteScheme>(element).also { it.validate() }
        }
    }
}
