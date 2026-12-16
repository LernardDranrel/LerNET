package app.lernet.desktop

import app.lernet.config.transfer.TransferBoard
import app.lernet.config.transfer.TransferPoint
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

/** Keep the archive's channel pins and metadata when changing rule positions. */
internal object VpnRuleLayout {
    private fun raw(state: StoredState, owner: String): String? =
        state.profiles.find { it.id == owner }?.canvasLayout
            ?: state.groups.find { "grp_" + it.id == owner }?.canvasLayout

    private fun fields(raw: String?): Map<String, JsonElement> =
        raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }.orEmpty()

    private fun boardKey(raw: String): String? {
        val key = raw.removePrefix("pin:")
        return when {
            key == "node-root" || key == "root" -> PolicyCanvasKeys.ROOT
            key.startsWith("rule:") -> PolicyCanvasKeys.node(key.removePrefix("rule:"))
            // A bare pipe also records an unused socket. Only the explicit pin is a mount.
            raw.startsWith("pin:pipe:") && key.removePrefix("pipe:").isNotBlank() ->
                PolicyCanvasKeys.channel(key.removePrefix("pipe:"))
            else -> null
        }
    }

    private val channelPrefix = PolicyCanvasKeys.channel("")
    private fun channelName(key: String) = key.takeIf { it.startsWith(channelPrefix) }
        ?.removePrefix(channelPrefix)?.takeIf(String::isNotBlank)

    private fun archiveKey(key: String, ids: Set<String>): String? {
        if (key == PolicyCanvasKeys.ROOT) return "node-root"
        if (key.startsWith(channelPrefix)) return channelName(key)?.let { "pipe:$it" }
        val id = PolicyCanvasKeys.nodeId(key)
        return ("rule:" + id).takeIf { id in ids && PolicyCanvasKeys.node(id) == key }
    }

    /** Include a spare socket brought in by Android even if no live branch feeds it yet. */
    fun channels(draft: DesktopController.RuleDraft): Set<String> = buildSet {
        draft.layout.keys.mapNotNullTo(this, ::channelName)
        draft.extras.keys.forEach { key ->
            val raw = key.removePrefix("pin:")
            if (raw.startsWith("pipe:")) raw.removePrefix("pipe:").takeIf(String::isNotBlank)?.let(::add)
        }
    }

    /** Preserve the idle socket when the last connection to a named channel is unplugged. */
    fun keepingSocket(draft: DesktopController.RuleDraft, name: String): DesktopController.RuleDraft {
        if (name.isBlank() || name in channels(draft)) return draft
        return draft.copy(extras = draft.extras + ("pipe:$name" to PolicyCanvasPoint(620f, 36f + 170f * channels(draft).size)))
    }

    fun withoutSocket(draft: DesktopController.RuleDraft, name: String): DesktopController.RuleDraft {
        if (!namedChannelSources(draft.rules, draft.rules.firstOrNull()?.profileId.orEmpty())[name].isNullOrEmpty()) {
            return draft
        }
        return draft.copy(
            layout = draft.layout - PolicyCanvasKeys.channel(name),
            extras = draft.extras - "pipe:$name" - "pin:pipe:$name"
        )
    }

    private fun extras(board: Map<String, PolicyCanvasPoint>) = board.filterKeys { boardKey(it) == null }

    fun extras(state: StoredState, owner: String) = extras(TransferBoard.pointMap(raw(state, owner)))

    fun archive(draft: DesktopController.RuleDraft): Map<String, PolicyCanvasPoint> {
        val ids = draft.rules.mapTo(mutableSetOf()) { it.id }
        val points = draft.layout.mapNotNull { (key, point) ->
            archiveKey(key, ids)?.let { it to point }
        }.toMap()
        return extras(draft.extras) + points + points.mapKeys { (key, _) -> "pin:$key" }
    }

    fun import(
        draft: DesktopController.RuleDraft,
        rules: List<StoredRule>,
        coords: Map<String, PolicyCanvasPoint>
    ): DesktopController.RuleDraft {
        val points = buildMap {
            TransferBoard.positions(coords).forEach { (key, point) -> boardKey(key)?.let { put(it, point) } }
            readChannelPins(coords)
        }
        return draft.copy(rules = rules, layout = points, extras = extras(coords))
    }

    private fun MutableMap<String, PolicyCanvasPoint>.readChannelPins(board: Map<String, PolicyCanvasPoint>) {
        board.forEach { (key, value) ->
            if (key.startsWith("pin:pipe:")) boardKey(key)?.let { put(it, value) }
        }
    }

    fun read(state: StoredState, owner: String): Map<String, PolicyCanvasPoint> {
        val board = TransferBoard.pointMap(raw(state, owner))
        val points = TransferBoard.positions(board)
        val index = TransferBoard.RulePositions(board)
        return buildMap {
            (points["node-root"] ?: points["root"])?.let { put(PolicyCanvasKeys.ROOT, it) }
            readChannelPins(board)
            state.rules.filter { it.profileId == owner }.forEach { rule ->
                val old = state.rulePositions[rule.id]?.let { TransferPoint(it.x, it.y, it.shift) }
                val stored = index.point(rule.id, old) ?: return@forEach
                val point = stored.point()
                if (point.isValid()) put(PolicyCanvasKeys.node(rule.id), point)
            }
        }
    }

    fun write(
        state: StoredState,
        owner: String,
        points: Map<String, PolicyCanvasPoint>,
        extras: Map<String, PolicyCanvasPoint>? = null
    ): StoredState {
        val ids = state.rules.filter { it.profileId == owner }.mapTo(mutableSetOf()) { it.id }
        val positions = state.rulePositions.toMutableMap().apply { keys.removeAll(ids) }
        val layout = (
            if (extras == null) {
                fields(raw(state, owner))
            } else {
                extras.mapValues { (_, point) ->
                    Json.encodeToJsonElement(point)
                }
            }
            ).filterKeys {
            boardKey(it) == null
        }.toMutableMap()
        points.forEach { (key, point) ->
            if (!point.isValid()) return@forEach
            val archiveKey = archiveKey(key, ids) ?: return@forEach
            layout[archiveKey] = Json.encodeToJsonElement(point)
            layout["pin:$archiveKey"] = layout.getValue(archiveKey)
            TransferBoard.ruleId(archiveKey)?.let { id ->
                positions[id] = RulePosition(point.x, point.y, point.shift)
            }
        }
        val encoded = layout.takeIf { it.isNotEmpty() }?.let { JsonObject(it).toString() }
        return state.copy(
            rulePositions = positions,
            profiles = state.profiles.map { if (it.id == owner) it.copy(canvasLayout = encoded) else it },
            groups = state.groups.map { if ("grp_" + it.id == owner) it.copy(canvasLayout = encoded) else it }
        )
    }
}
