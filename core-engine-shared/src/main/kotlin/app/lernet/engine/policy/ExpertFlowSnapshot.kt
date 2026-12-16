package app.lernet.engine.policy

import app.lernet.routing.ConnectionNetworkFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** A single atomic read from the bounded native flow history, on either platform. */
object ExpertFlowSnapshot {
    private const val LIMIT = 500
    private val errorCodes = setOf(
        "timeout", "name_not_found", "resolution_failed", "network_error", "system_route_unavailable",
        "system_route_destination_invalid", "system_route_changed", "system_route_ipv4_unavailable",
        "system_route_ipv6_unavailable", "system_route_manager_unavailable", "system_route_snapshot_failed",
        "system_route_bind_failed", "ingress_not_ready", "ingress_ready_timeout", "interface_binding_invalid",
        "interface_binding_unavailable", "interface_binding_identity_changed", "interface_binding_owned_ingress",
    )
    private val states = setOf("active", "closed", "blocked", "rejected", "connecting", "failed")
    private val stages = setOf("connection", "route", "transfer", "dial", "dns")
    private val closes = setOf("finished", "idle_timeout", "reset")

    fun read(
        body: JsonObject,
        tags: Map<String, ExpertExitKey>,
        identity: TunIdentity,
        revision: Long,
        atMs: Long,
    ): ExpertBackendEvent.ObservationHistory {
        val source = (body["flows"] as? JsonArray).orEmpty()
        require(source.size <= LIMIT) { "Flow history exceeds the native limit" }
        val candidates = source.mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val id = ExpertNativeStatusEvidence.flowId(row) ?: return@mapNotNull null
            id to row
        }
        val counts = candidates.groupingBy { it.first }.eachCount()
        val rows = candidates.mapNotNull { (id, flow) ->
            if (counts[id] == 1) observation(id, flow, tags, identity, atMs) else null
        }
        return ExpertBackendEvent.ObservationHistory(
            droppedCount = body.number("flow_dropped_count") ?: 0,
            limit = body.positive("flow_history_limit")?.coerceAtMost(LIMIT.toLong())?.toInt() ?: LIMIT,
            identity = identity, revision = revision, connections = rows, visibleFlowIds = rows.mapTo(HashSet()) { it.id },
        )
    }

    private fun observation(
        id: String,
        flow: JsonObject,
        tags: Map<String, ExpertExitKey>,
        identity: TunIdentity,
        atMs: Long,
    ): ExpertConnectionObservation? {
        val destination = flow.text("destination", 4096) ?: return null
        val tag = flow.text("selected_outbound") ?: flow.text("outbound")
        val network = flow.text("network", 64)
        val state = flow.text("state", 64)?.takeIf(states::contains)
        val reason = flow.text("reason", 128)
        val key = tags[tag]
        val path = ExpertFlowPath.read(state, tag, key, reason)
        val detail = explain(reason)
        val packages = flow.texts("packages", 128, 512).distinct()
        val up = flow.number("upload_bytes")
        val down = flow.number("download_bytes")
        return ExpertConnectionObservation(
            id = id,
            application = flow.text("process", 4096) ?: packages.takeIf { it.isNotEmpty() }?.joinToString(" / "),
            destination = destination, protocol = network ?: "?", network = network,
            nodeIds = flow.texts("node_ids", 256, 512),
            exit = key?.takeIf { path == ExpertFlowPath.EXIT },
            path = path, decision = listOfNotNull(path.title, detail).joinToString(" · "),
            uploadedBytes = up ?: 0L, downloadedBytes = down ?: 0L, countersKnown = up != null && down != null,
            active = (flow["closed"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull?.not(),
            startedAtMs = flow.positive("started_ms"), policyRevision = flow.number("revision"),
            sourceIp = flow.text("source_ip", 128), sourcePort = flow.port("source_port"),
            destinationIp = flow.text("destination_ip", 128), destinationPort = flow.port("destination_port"),
            domain = flow.text("domain", 4096), processName = flow.text("process_name", 4096),
            sniffedProtocol = flow.text("protocol", 64),
            inspection = FlowInspection.fromNative(flow), geoCountry = flow.text("geo_country", 2),
            physicalNetwork = ConnectionNetworkFacts.fromNative(flow["physical_network"]),
            observedAtMs = atMs, lastUpdateAtMs = flow.positive("updated_ms"), closedAtMs = flow.positive("closed_ms"),
            state = state, errorReason = flow.text("error_reason", 64)?.let { if (it in errorCodes) it else "unknown_error" },
            errorStage = flow.text("error_stage", 64)?.takeIf(stages::contains),
            closeReason = flow.text("close_reason", 64)?.takeIf(closes::contains),
            packageNames = packages, identity = identity,
            detailsLimited = (flow["limited"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true,
        )
    }

    private fun explain(reason: String?): String? = when (reason) {
        "policy_reject" -> "Запрет по правилу"
        "policy_updated_block" -> "В новой версии схемы действует запрет"
        "attribution_unknown" -> "Защита не позволила отправить запрос без известного владельца"
        "exit_pending_flow_limit" -> "Очередь подключения заполнена"
        "exit_sleeping" -> "Выход спит"
        else -> reason?.let(::knownExpertNativeFailureExplanation)
    }

    private fun JsonElement?.plain(limit: Int): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.length <= limit && it.isNotBlank() && it.none(Char::isISOControl) }
    private fun JsonObject.text(name: String, limit: Int = 512) = get(name).plain(limit)
    private fun JsonObject.texts(name: String, take: Int, limit: Int) =
        (get(name) as? JsonArray).orEmpty().take(take).mapNotNull { it.plain(limit) }
    private fun JsonObject.number(name: String): Long? =
        (get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 }
    private fun JsonObject.positive(name: String) = number(name)?.takeIf { it > 0 }
    private fun JsonObject.port(name: String) = number(name)?.takeIf { it in 1..65535L }?.toInt()
}
