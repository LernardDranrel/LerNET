package app.lernet.desktop.observation

import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedListener
import app.lernet.engine.net.observation.ObservedRoute
import app.lernet.engine.net.observation.socketTitle

/** Join source rows once. Duplicate interface numbers must never pick an arbitrary adapter or metric. */
internal class WindowsSnapshotProjection(private val sources: List<ObservationSource>) {
    private fun rows(id: String) = sources.firstOrNull { it.id == id }?.rows.orEmpty()
    private fun EvidenceRow.text(key: String) = fields[key].orEmpty()
    private fun EvidenceRow.number(key: String) = text(key).toIntOrNull() ?: 0

    private val interfaces = rows("interfaces").groupBy { it.number("InterfaceIndex") }
    private val addresses = rows("addresses").groupBy { it.number("InterfaceIndex") }
    private val dns = rows("dns").groupBy { it.number("InterfaceIndex") }
    private val processById = rows("processes").associateBy { it.text("ProcessId") }
    private val statusValues = setOf("up", "down", "disabled", "disconnected", "not present", "notpresent", "lowerlayerdown")
    private val adapters = rows("adapters").mapNotNull(::adapter)
    private val byIndex = adapters.groupBy { it.index }
    private val ambiguousAdapters = adapters.size != rows("adapters").size ||
        byIndex.size != adapters.size ||
        adapters.distinctBy { it.id }.size != adapters.size

    fun snapshot(started: Long, elevated: Boolean): NetworkSnapshot = NetworkSnapshot(
        platform = "Windows ${System.getProperty("os.version")}",
        startedAt = started, finishedAt = System.currentTimeMillis(),
        elevated = elevated, userContext = rows("user-proxy").firstOrNull()?.text("UserSID").orEmpty(),
        adapters = adapters,
        routes = (rows("routes") + rows("persistent-routes")).map(::route),
        listeners = rows("listeners").map(::listener),
        sources = sources.map(::stableSource),
    )

    private fun adapter(row: EvidenceRow): ObservedAdapter? {
        val index = row.text("ifIndex").toIntOrNull()?.takeIf { it > 0 } ?: return null
        if (row.text("Status").lowercase() !in statusValues) return null
        val ip = interfaces[index].orEmpty().singleOrNull {
            it.text("AddressFamily") in setOf("2", "IPv4") && it.text("CompartmentId") in setOf("", "1")
        }
        return ObservedAdapter(
            row.text("InterfaceGuid").ifBlank { "interface:$index" }, index, row.text("Name"), row.text("InterfaceDescription"),
            row.text("Status").equals("Up", true),
            row.text("Virtual").equals("true", true) || row.text("HardwareInterface").equals("false", true),
            addresses[index].orEmpty().map { it.text("IPAddress") + "/" + it.text("PrefixLength") },
            dns[index].orEmpty().flatMap { it.text("ServerAddresses").split(", ").filter(String::isNotBlank) },
            ip?.number("InterfaceMetric") ?: 0, ip?.text("NlMtu")?.toIntOrNull()
        )
    }

    private fun adapterId(index: Int) = byIndex[index]?.singleOrNull()?.id ?: "interface:$index"

    private fun route(row: EvidenceRow): ObservedRoute {
        val index = row.number("InterfaceIndex")
        val family = if (':' in row.text("DestinationPrefix")) setOf("23", "IPv6") else setOf("2", "IPv4")
        val ip = interfaces[index].orEmpty().singleOrNull {
            it.text("AddressFamily") in family && it.text("CompartmentId") == row.text("CompartmentId")
        }
        return ObservedRoute(
            row.text("DestinationPrefix"), row.text("NextHop"), adapterId(index), index,
            row.number("RouteMetric"), ip?.number("InterfaceMetric") ?: 0,
            row.text("PolicyStore"), row.text("CompartmentId"),
            metricsKnown = index > 0 && row.knownMetric("RouteMetric") && ip?.knownMetric("InterfaceMetric") == true,
        )
    }

    private fun EvidenceRow.knownMetric(key: String) = text(key).toIntOrNull()?.let { it >= 0 } == true

    private fun listener(row: EvidenceRow) = ObservedListener(
        row.text("LocalAddress"), row.number("LocalPort"),
        row.text("OwningProcess").toLongOrNull() ?: -1, processById[row.text("OwningProcess")]?.text("Name").orEmpty()
    )

    private fun stableSource(source: ObservationSource): ObservationSource {
        val checked = if (ambiguousAdapters && source.id == "adapters") {
            source.copy(
                complete = false,
                detail = (source.detail + " Для части адаптеров не удалось однозначно определить номер или состояние.").trim()
            )
        } else {
            source
        }
        return checked.copy(rows = source.rows.map { stableRow(source.id, it) })
    }

    private fun stableRow(source: String, row: EvidenceRow): EvidenceRow = when (source) {
        "addresses", "interfaces", "dns", "dns-suffix", "routes", "persistent-routes", "network-profiles", "neighbors" ->
            onAdapter(source, row)
        "connections", "listeners", "udp-endpoints" -> socket(source, row)
        else -> row
    }

    private fun onAdapter(source: String, row: EvidenceRow): EvidenceRow {
        val adapter = adapterId(row.number("InterfaceIndex"))
        val distinguishing = when (source) {
            "routes", "persistent-routes" -> listOf("DestinationPrefix", "NextHop", "CompartmentId", "PolicyStore")
            "addresses", "neighbors" -> listOf("IPAddress", "CompartmentId")
            else -> listOf("AddressFamily", "CompartmentId")
        }
        return row.copy(id = source + ":" + adapter + "|" + distinguishing.joinToString("|") { row.text(it) })
    }

    private fun socket(source: String, row: EvidenceRow): EvidenceRow {
        val process = processById[row.text("OwningProcess")]
        val current = if (process == null) {
            row
        } else {
            row.copy(
                fields = row.fields + mapOf(
                    "ProcessName" to process.text("Name"), "ExecutablePath" to process.text("ExecutablePath"),
                    "ParentProcessId" to process.text("ParentProcessId")
                )
            )
        }
        return current.copy(title = current.socketTitle(source))
    }
}
