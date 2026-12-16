package app.lernet.engine.net.observation

import app.lernet.engine.site.RequestEndpoint
import kotlinx.serialization.Serializable

@Serializable
enum class SourceState { AVAILABLE, EMPTY, ACCESS_DENIED, UNSUPPORTED, ERROR, TIMEOUT }

@Serializable
data class EvidenceRow(val id: String, val title: String, val fields: Map<String, String> = emptyMap())

@Serializable
data class ObservationSource(
    val id: String,
    val title: String,
    val explanation: String,
    val state: SourceState = SourceState.AVAILABLE,
    val rows: List<EvidenceRow> = emptyList(),
    val detail: String = "",
    val capturedAt: Long = System.currentTimeMillis(),
    val complete: Boolean = true,
)

@Serializable
data class ObservedAdapter(
    val id: String,
    val index: Int,
    val name: String,
    val description: String = "",
    val up: Boolean,
    val virtual: Boolean = false,
    val addresses: List<String> = emptyList(),
    val dns: List<String> = emptyList(),
    val metric: Int = 0,
    val mtu: Int? = null,
)

@Serializable
data class ObservedRoute(
    val prefix: String,
    val nextHop: String,
    val adapterId: String,
    val interfaceIndex: Int,
    val metric: Int,
    val interfaceMetric: Int = 0,
    val store: String = "ActiveStore",
    val compartment: String = "",
    val metricsKnown: Boolean = true,
)

@Serializable
data class ObservedListener(val address: String, val port: Int, val pid: Long, val process: String = "")

internal fun ObservedListener.label() = buildList {
    add(RequestEndpoint.format(address, port))
    if (process.isNotBlank()) add(process)
    add("PID $pid")
}.joinToString(" · ")

internal fun ObservedListener.evidence() = EvidenceRow(
    "listener:$address:$pid",
    process.ifBlank { "Процесс $pid" }, mapOf("Адрес и порт" to RequestEndpoint.format(address, port), "PID" to pid.toString())
)

/** Use the same socket label for fresh readings, saved snapshots and the details sheet. */
fun EvidenceRow.socketTitle(source: String): String {
    val tcp = source == "connections"
    val state = fields["State"]
    val remote = fields["RemoteAddress"].orEmpty()
    val local = !tcp ||
        state == "Bound" ||
        state == "Listen" ||
        (remote in setOf("", "::", "0.0.0.0") && (fields["RemotePort"].orEmpty().toIntOrNull() ?: 0) == 0)
    val prefix = if (local) "Local" else "Remote"
    val host = fields[prefix + "Address"].orEmpty()
    val port = fields[prefix + "Port"]?.toIntOrNull() ?: 0
    val owner = fields["ProcessName"]?.takeIf(String::isNotBlank)
        ?: fields["OwningProcess"]?.takeIf(String::isNotBlank)?.let { "PID $it" }
    val endpoint = when {
        host.isNotBlank() -> RequestEndpoint.format(host, port)
        port in 1..65535 -> "Порт $port"
        else -> return title.ifBlank { owner.orEmpty() }
    }
    val label = if (tcp && local) "На устройстве · $endpoint" else endpoint
    return listOfNotNull(owner, label).joinToString(" · ")
}

@Serializable
enum class FindingKind { FACT, POTENTIAL_CONFLICT, INSUFFICIENT_DATA }

@Serializable
data class NetworkFinding(
    val code: String,
    val title: String,
    val explanation: String,
    val kind: FindingKind,
    val sourceIds: List<String>,
    val evidence: List<String> = emptyList(),
    val reason: String = "",
    val impact: String = "",
    val nextSteps: List<String> = emptyList(),
    val relatedItems: List<EvidenceRow> = emptyList(),
)

@Serializable
data class NetworkSnapshot(
    val schemaVersion: Int = 1,
    val id: String = "snapshot-${System.currentTimeMillis()}",
    val platform: String,
    val startedAt: Long,
    val finishedAt: Long = startedAt,
    val elevated: Boolean = false,
    val userContext: String = "",
    val adapters: List<ObservedAdapter> = emptyList(),
    val routes: List<ObservedRoute> = emptyList(),
    val listeners: List<ObservedListener> = emptyList(),
    val sources: List<ObservationSource> = emptyList(),
    val findings: List<NetworkFinding> = emptyList(),
    val baseline: NetworkSnapshot? = null,
    val changes: List<SnapshotChange> = emptyList(),
    val diagnosticLog: List<String> = emptyList(),
    val diagnosticLogCapturedAt: Long? = null,
)

fun ObservationSource.hasReadableContents() = complete && (state == SourceState.AVAILABLE || state == SourceState.EMPTY)

fun ObservationSource.availabilityDescription(): String {
    val availability = when (state) {
        SourceState.AVAILABLE -> "Данные прочитаны"
        SourceState.EMPTY -> "Источник прочитан, записей нет"
        SourceState.ACCESS_DENIED -> "Доступ запрещён"
        SourceState.UNSUPPORTED -> "Источник недоступен на этой платформе"
        SourceState.ERROR -> "Не удалось прочитать источник"
        SourceState.TIMEOUT -> "Сбор источника не завершился вовремя"
    }
    return (if (detail.isBlank()) availability else "$availability: $detail") + if (!complete) " · выборка неполная" else ""
}
