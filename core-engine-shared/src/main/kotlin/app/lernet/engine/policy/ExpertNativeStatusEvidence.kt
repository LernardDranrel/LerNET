package app.lernet.engine.policy

import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** Generation-local lookup. A retained tag used by an old socket cannot select a new folder. */
class ExpertFolderIndex(folders: List<PolicyFolderExit>, exits: List<PolicyPhysicalExit>) {
    constructor(plan: PolicyAssembledConfig) : this(plan.folders, plan.exits)

    private val byGate: Map<String, Map<String, ExpertExitKey>> = run {
        val keys = exits.associate { it.tag to it.key }
        folders.associate { folder ->
            folder.tag to folder.candidateTags.mapNotNull { tag ->
                val key = keys[tag] ?: return@mapNotNull null
                if (key.folderId == folder.folderId && key.channelPath == folder.channelPath) tag to key else null
            }.toMap()
        }
    }

    fun selected(body: JsonObject): Map<String, ExpertExitKey> {
        val rows = body["folders"] as? JsonArray ?: return emptyMap()
        require(rows.size <= 10_000) { "Too many native folder gates" }
        val seen = hashSetOf<String>()
        val selections = mutableMapOf<String, ExpertExitKey>()
        for (entry in rows) {
            val row = entry as? JsonObject ?: continue
            val tag = row.tag("tag")
            if (tag != null && tag in byGate) {
                // A duplicate invalidates the gate even if only one selection is valid.
                val chosen = byGate.getValue(tag)[row.tag("selected_tag")]
                if (seen.add(tag) && chosen != null) selections[tag] = chosen else selections.remove(tag)
            }
        }
        return selections
    }

    private fun JsonObject.tag(field: String): String? = (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/** Read only after checking the exact tunnel identity and revision. */
data class ExpertServiceReport(
    val state: State,
    val networkEpoch: Long?,
    val networkChanged: Boolean,
    val networkFailure: String? = null,
) {
    enum class State { RUNNING, STOPPED, UNKNOWN, OUTDATED }

    companion object {
        fun read(body: JsonObject, previousEpoch: Long?): ExpertServiceReport {
            val epoch = (body["network_epoch"] as? JsonPrimitive)?.takeUnless { it.isString }
                ?.longOrNull?.takeIf { it >= 0 }
            val live = (body["running"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
            val state = when {
                epoch != null && previousEpoch != null && epoch < previousEpoch -> State.OUTDATED
                live == null -> State.UNKNOWN
                live -> State.RUNNING
                else -> State.STOPPED
            }
            if (state != State.RUNNING) return ExpertServiceReport(state, previousEpoch, false)
            return ExpertServiceReport(
                state,
                epoch ?: previousEpoch,
                epoch != null && previousEpoch != null && epoch > previousEpoch,
                body["network_reason"]?.let { reason ->
                    (reason as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?.takeIf { it in networkReasons } ?: "expert_status_unavailable"
                },
            )
        }

        private val networkReasons = setOf(
            "expert_underlay_unavailable", "expert_route_snapshot_failed", "expert_route_capture_collision",
            "expert_route_capture_not_proven", "tun_identity_changed", "expert_underlay_binding_required",
            "expert_underlay_binding_invalid", "expert_underlay_must_be_physical", "expert_connected_network_snapshot_failed",
            "expert_capture_route_update_failed", "expert_ingress_capture_exclusions_unsupported",
        )
    }
}

/** Bounded native evidence; provider error strings are never accepted as cleanup reasons. */
object ExpertNativeStatusEvidence {
    fun drainingFlows(row: JsonObject, active: Int): Int =
        (row["draining_flows"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            ?.takeIf { it in 1L..active.toLong() }?.toInt() ?: 0

    /** Native history.go exports a positive int64, never a JSON string. Both platform bridges use this identity. */
    fun flowId(row: JsonObject): String? =
        (row["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it > 0 }?.toString()

    /** Accept exactly the canonical identifiers emitted by flowId, without rounding or coercion. */
    fun nativeFlowIds(ids: Set<String>): List<Long> {
        require(ids.size in 1..500)
        return ids.map { id ->
            requireNotNull(id.toLongOrNull()?.takeIf { it > 0 && it.toString() == id })
        }
    }

    fun exitPhase(phase: String?, health: String?): ExitPhase {
        val resource = when (phase?.uppercase(Locale.ROOT)) {
            "STOPPING" -> ExitPhase.DRAINING
            else -> ExitPhase.entries.firstOrNull { it.name == phase?.uppercase(Locale.ROOT) } ?: ExitPhase.FAILED
        }
        return if (resource == ExitPhase.READY && health == "degraded") ExitPhase.DEGRADED else resource
    }

    fun retiredCleanupFailures(body: JsonObject): List<ExpertRetiredCleanupFailure> =
        (body["retired_cleanup_failures"] as? JsonArray).orEmpty().asSequence().take(LIMIT).mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val revisionValue = row["revision"] as? JsonPrimitive ?: return@mapNotNull null
            val revision = revisionValue.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 }
                ?: return@mapNotNull null
            val rawReason = (row["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val tags = (row["exit_tags"] as? JsonArray).orEmpty().asSequence().take(LIMIT).mapNotNull { value ->
                (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.take(LIMIT)
            }.distinct().sorted().toList()
            ExpertRetiredCleanupFailure(revision, cleanupReasonCode(rawReason), tags)
        }.distinct().toList()

    internal fun cleanupReasonCode(value: String?): String =
        value?.takeIf { it in REASON_CODES } ?: "expert_cleanup_pending"

    private const val LIMIT = 128
    private val REASON_CODES = setOf("expert_cleanup_pending", "exit_stop_failed", "generation_stop_failed")
}
