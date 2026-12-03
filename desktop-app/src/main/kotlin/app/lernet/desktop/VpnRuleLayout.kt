package app.lernet.desktop

import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.put

/** Keep the archive's channel pins and metadata when changing rule positions. */
internal object VpnRuleLayout {
    private fun raw(state: StoredState, owner: String): String? =
        state.profiles.find { it.id == owner }?.canvasLayout
            ?: state.groups.find { "grp_" + it.id == owner }?.canvasLayout

    private fun fields(raw: String?): Map<String, kotlinx.serialization.json.JsonElement> =
        raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }.orEmpty()

    fun extras(state: StoredState, owner: String): Map<String, PolicyCanvasPoint> =
        fields(raw(state, owner)).filterKeys { it != "node-root" && it != "root" && !it.startsWith("rule:") }
            .mapNotNull { (key, value) ->
                val obj = value as? JsonObject ?: return@mapNotNull null
                val x = (obj["x"] as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
                val y = (obj["y"] as? JsonPrimitive)?.floatOrNull ?: return@mapNotNull null
                PolicyCanvasPoint(x, y).takeIf { it.isValid() }?.let { key to it }
            }.toMap()

    fun archive(draft: DesktopController.RuleDraft): Map<String, PolicyCanvasPoint> {
        val points = draft.layout.mapKeys { (key, _) ->
            if (key == PolicyCanvasKeys.ROOT) "node-root" else "rule:" + PolicyCanvasKeys.nodeId(key)
        }
        val ids = draft.rules.mapTo(mutableSetOf()) { it.id }
        val extras = draft.extras.filterKeys { !it.startsWith("pin:rule:") || it.removePrefix("pin:rule:") in ids }
        // Android distinguishes a user's dp positions from old automatic pixel coordinates.
        return extras + points + points.mapKeys { (key, _) -> "pin:$key" }
    }

    fun import(draft: DesktopController.RuleDraft, rules: List<StoredRule>, coords: Map<String, PolicyCanvasPoint>): DesktopController.RuleDraft {
        fun boardKey(key: String) = when {
            key == "node-root" || key == "root" -> PolicyCanvasKeys.ROOT
            key.startsWith("rule:") -> PolicyCanvasKeys.node(key.removePrefix("rule:"))
            else -> null
        }
        val extra = coords.filterKeys { boardKey(it) == null }
        val normal = coords.mapNotNull { (key, point) -> boardKey(key)?.let { it to point } }.toMap()
        val pins = extra.filterKeys { it.startsWith("pin:") }.mapNotNull { (key, point) ->
            boardKey(key.removePrefix("pin:"))?.let { it to point }
        }
        return draft.copy(rules = rules, layout = normal + pins, extras = extra)
    }

    fun read(state: StoredState, owner: String): Map<String, PolicyCanvasPoint> {
        val fields = fields(raw(state, owner))
        fun point(key: String): PolicyCanvasPoint? {
            val objectValue = fields[key] as? JsonObject ?: return null
            val x = (objectValue["x"] as? JsonPrimitive)?.floatOrNull ?: return null
            val y = (objectValue["y"] as? JsonPrimitive)?.floatOrNull ?: return null
            return PolicyCanvasPoint(x, y).takeIf { it.isValid() }
        }
        return buildMap {
            (point("node-root") ?: point("root"))?.let { put(PolicyCanvasKeys.ROOT, it) }
            state.rules.filter { it.profileId == owner }.forEach { rule ->
                val old = state.rulePositions[rule.id]?.let { PolicyCanvasPoint(it.x, it.y) }
                (old?.takeIf { it.isValid() } ?: point("rule:" + rule.id))?.let { put(PolicyCanvasKeys.node(rule.id), it) }
            }
        }
    }

    fun write(state: StoredState, owner: String, points: Map<String, PolicyCanvasPoint>, extras: Map<String, PolicyCanvasPoint>? = null): StoredState {
        val ids = state.rules.filter { it.profileId == owner }.mapTo(mutableSetOf()) { it.id }
        val positions = state.rulePositions.toMutableMap().apply { keys.removeAll(ids) }
        val layout = (if (extras == null) fields(raw(state, owner)) else extras.mapValues { (_, point) ->
            buildJsonObject { put("x", point.x); put("y", point.y) }
        }).filterKeys {
            it != "root" && it != "node-root" && !it.startsWith("rule:")
        }.toMutableMap()
        points.forEach { (key, point) ->
            val ruleId = PolicyCanvasKeys.nodeId(key)
            if (!point.isValid() || (key != PolicyCanvasKeys.ROOT && ruleId !in ids)) return@forEach
            val archiveKey = if (key == PolicyCanvasKeys.ROOT) "node-root" else "rule:" + ruleId
            layout[archiveKey] = buildJsonObject {
                put("x", point.x)
                put("y", point.y)
            }
            if (key != PolicyCanvasKeys.ROOT) positions[ruleId] = RulePosition(point.x, point.y)
        }
        val encoded = layout.takeIf { it.isNotEmpty() }?.let { JsonObject(it).toString() }
        return state.copy(
            rulePositions = positions,
            profiles = state.profiles.map { if (it.id == owner) it.copy(canvasLayout = encoded) else it },
            groups = state.groups.map { if ("grp_" + it.id == owner) it.copy(canvasLayout = encoded) else it }
        )
    }
}
