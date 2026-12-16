package app.lernet.engine.policy

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * One bounded native poll, after the platform has verified the tunnel revision.
 * A removed exit remains addressable while its sockets drain or appear in flow history.
 * The current generation's bindings must survive even if the native poll omits a sleeping exit.
 */
class ExpertExitSnapshot private constructor(
    val states: List<ExpertExitState>,
    val retainedTags: Set<String>,
) {
    companion object {
        fun read(
            body: JsonObject,
            bindings: Map<String, ExpertExitKey>,
            current: Collection<String>,
            explain: (String) -> String,
        ): ExpertExitSnapshot {
            val exits = (body["exits"] as? JsonArray).orEmpty()
            val flows = (body["flows"] as? JsonArray).orEmpty()
            require(exits.size <= 10_000) { "Native Expert returned too many physical exits" }
            require(flows.size <= 500) { "Native Expert returned too many tracked flows" }
            val retained = current.toMutableSet()
            val states = exits.mapNotNull { item ->
                val row = item as? JsonObject ?: return@mapNotNull null
                val tag = row.text("tag") ?: return@mapNotNull null
                val key = bindings[tag] ?: return@mapNotNull null
                retained.add(tag)
                state(row, key, explain)
            }
            flows.mapNotNullTo(retained) { item ->
                val row = item as? JsonObject ?: return@mapNotNullTo null
                row.text("selected_outbound") ?: row.text("outbound")
            }
            return ExpertExitSnapshot(states, retained)
        }

        private fun state(row: JsonObject, key: ExpertExitKey, explain: (String) -> String): ExpertExitState {
            val phase = nativeExitPhase(row)
            val active = row.count("active_flows")
            val reason = row.text("reason", 256)?.let(explain)
            val unconfirmed = phase == ExitPhase.READY && row.text("health", 64) != "healthy"
            return ExpertExitState(
                key = key,
                phase = phase,
                latencyMs = row.positive("latency_ms"),
                reason = reason ?: "Работа выхода через HTTPS пока не подтверждена".takeIf { unconfirmed },
                activeFlows = active,
                drainingFlows = ExpertNativeStatusEvidence.drainingFlows(row, active),
                pendingFlows = row.count("pending_flows"),
                lastCheckMs = row.positive("last_check_ms"),
            )
        }

        private fun JsonObject.count(name: String): Int =
            (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.coerceAtLeast(0) ?: 0

        private fun JsonObject.positive(name: String): Long? =
            (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 }
    }
}

/** Protocol readiness alone does not prove that traffic still reaches the destination. */
fun nativeExitPhase(value: JsonObject): ExitPhase = ExpertNativeStatusEvidence.exitPhase(
    value.text("phase", 64), value.text("health", 64),
)

private fun JsonObject.text(name: String, limit: Int = 512): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?.takeIf { it.isNotBlank() && it.length <= limit && it.none(Char::isISOControl) }
