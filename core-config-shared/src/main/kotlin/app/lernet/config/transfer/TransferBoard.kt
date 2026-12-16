package app.lernet.config.transfer

import app.lernet.routing.policy.PolicyCanvasPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Archive coordinates use the original board keys. Android's generated coordinates are
 * physical pixels and include an axis marker. Only an explicit pin is in dp on that board.
 * Older desktop files may have just a rule position, with no board document at all.
 */
object TransferBoard {
    private val reader = Json { ignoreUnknownKeys = true }

    fun pointMap(raw: String?): Map<String, PolicyCanvasPoint> {
        if (raw.isNullOrBlank()) return emptyMap()
        val document = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyMap()
        return buildMap {
            document.forEach { (key, value) ->
                val pair = value as? JsonObject ?: return@forEach
                if ("x" !in pair || "y" !in pair) return@forEach
                val point = runCatching { reader.decodeFromJsonElement<PolicyCanvasPoint>(pair) }.getOrNull()
                    ?: return@forEach
                if (point.isValid()) put(key, point)
            }
        }
    }

    /** Return the portable dp positions, independent of JSON key order. */
    fun positions(board: Map<String, PolicyCanvasPoint>): Map<String, PolicyCanvasPoint> = buildMap {
        if ("axis" !in board) {
            board.forEach { (key, point) ->
                if (!key.startsWith("pin:")) put(key, point)
            }
        }
        board.forEach { (key, point) ->
            if (key.startsWith("pin:")) put(key.removePrefix("pin:"), point)
        }
    }

    fun ruleId(key: String) = key.removePrefix("pin:").takeIf { it.startsWith("rule:") }?.removePrefix("rule:")

    fun remap(key: String, ids: Map<String, String>): String {
        val old = ruleId(key) ?: return key
        val id = ids[old] ?: return key
        return (if (key.startsWith("pin:")) "pin:" else "") + "rule:" + id
    }

    /** Project both structured positions and older desktop side-table rows in one pass per board. */
    class RulePositions(private val board: Map<String, PolicyCanvasPoint>) {
        fun point(ruleId: String, separate: TransferPoint? = null): TransferPoint? {
            val key = "rule:$ruleId"
            board["pin:$key"]?.let { return TransferPoint(it.x, it.y, it.shift) }
            if ("axis" in board && key in board) return null
            return separate ?: board[key]?.let { TransferPoint(it.x, it.y, it.shift) }
        }
    }

    fun ruleIndex(layouts: Map<String, String?>): Map<String, RulePositions> =
        layouts.mapValues { (_, raw) -> RulePositions(pointMap(raw)) }
}
