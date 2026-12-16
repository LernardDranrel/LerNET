package app.lernet.desktop.observation

import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** A single malformed envelope invalidates the source, never just the inconvenient rows. */
internal class WindowsSourceRows(private val definition: WindowsObservationDefinition) {
    private var clipped = false

    fun decode(value: JsonObject): ObservationSource? {
        val state = SourceState.entries.firstOrNull { it.name == (value["state"] as? JsonPrimitive)?.content }
        val received = value["rows"] as? JsonArray
        val complete = value.completeFlag()
        if (state == null || received == null || complete == null) return null
        if (!consistent(value, state, received)) return null
        val note = when (val detail = value["detail"]) {
            null, JsonNull -> ""
            is JsonPrimitive -> detail.content
            else -> return null
        }
        clipped = false
        val rows = received.mapIndexed { index, item -> row(item as JsonObject, index) }
        return report(state, rows, note, complete)
    }

    private fun consistent(value: JsonObject, state: SourceState, rows: JsonArray): Boolean {
        if (state != SourceState.AVAILABLE && rows.isNotEmpty()) return false
        if ("id" in value && (value["id"] as? JsonPrimitive)?.content != definition.id) return false
        return rows.all { it is JsonObject }
    }

    private fun row(item: JsonObject, index: Int): EvidenceRow {
        val fields = item.mapValues { (_, field) ->
            when (field) {
                JsonNull -> ""
                is JsonPrimitive -> field.content
                is JsonArray -> field.joinToString(", ") { if (it is JsonPrimitive) it.content else it.toString() }
                else -> field.toString()
            }
        }.filterValues { it.isNotBlank() }.mapValues { (_, field) ->
            if (field.length > FIELD_LIMIT) clipped = true
            field.take(FIELD_LIMIT)
        }
        val columns = identityFields[definition.id] ?: fallbackFields
        val key = columns.mapNotNull { fields[it]?.takeIf(String::isNotBlank) }.joinToString("|").ifBlank { index.toString() }
        val title = titleFields.firstNotNullOfOrNull { fields[it]?.takeIf(String::isNotBlank) } ?: definition.title
        return EvidenceRow(definition.id + ":" + key, title, fields)
    }

    private fun report(state: SourceState, rows: List<EvidenceRow>, note: String, complete: Boolean): ObservationSource {
        // Wi-Fi: the raw netsh text stays as is; a parsed «wifi» row goes in front for the summary table.
        val wifi = if (definition.id == "wlan") {
            rows.flatMap {
                WindowsWlanText.parse(it.fields["Interfaces"].orEmpty())
            }
        } else {
            emptyList()
        }
        return ObservationSource(
            definition.id, definition.title, definition.explanation,
            if (state == SourceState.AVAILABLE && rows.isEmpty()) SourceState.EMPTY else state,
            wifi + rows,
            listOfNotNull(
                note.takeIf { it.isNotBlank() },
                if (clipped) "Длинные значения сокращены до 16 384 символов." else null
            ).joinToString(" "),
            complete = complete && !clipped,
        )
    }

    private companion object {
        const val FIELD_LIMIT = 16_384
        val titleFields = listOf(
            "DisplayName", "Name", "DeviceName", "InterfaceAlias", "DestinationPrefix", "LocalAddress",
            "Namespace", "Entry", "FilterId"
        )
        val fallbackFields = listOf("Name", "InterfaceIndex", "Namespace", "Entry", "Configuration", "Catalog", "Interfaces", "UserSID")
        val identityFields = mapOf(
            "adapters" to listOf("InterfaceGuid"),
            "addresses" to listOf("InterfaceIndex", "IPAddress", "CompartmentId"),
            "interfaces" to listOf("InterfaceIndex", "AddressFamily", "CompartmentId"),
            "dns" to listOf("InterfaceIndex", "AddressFamily", "CompartmentId"),
            "routes" to listOf("DestinationPrefix", "NextHop", "InterfaceIndex", "CompartmentId", "PolicyStore"),
            "persistent-routes" to listOf("DestinationPrefix", "NextHop", "InterfaceIndex", "CompartmentId", "PolicyStore"),
            "processes" to listOf("ProcessId"),
            "connections" to listOf("LocalAddress", "LocalPort", "RemoteAddress", "RemotePort", "OwningProcess"),
            "listeners" to listOf("LocalAddress", "LocalPort", "OwningProcess"),
            "udp-endpoints" to listOf("LocalAddress", "LocalPort", "OwningProcess"),
            "drivers" to listOf("DeviceID"),
            "bindings" to listOf("Name", "ComponentID"),
            "adapter-properties" to listOf("Name", "RegistryKeyword"),
            "neighbors" to listOf("InterfaceIndex", "IPAddress", "CompartmentId"),
            "wfp" to listOf("FilterKey"),
            "firewall-rules" to listOf("Name", "PolicyStoreSource"),
            "firewall-applications" to listOf("InstanceID"),
            "firewall-ports" to listOf("InstanceID"),
            "firewall-addresses" to listOf("InstanceID"),
            "compartments" to listOf("CompartmentId"),
            "nat-mappings" to listOf("NatName", "Protocol", "ExternalIPAddress", "ExternalPort", "InternalIPAddress", "InternalPort"),
            "installed-apps" to listOf("PSPath"),
            "ipsec" to listOf("Name", "LocalEndpoint", "RemoteEndpoint", "LocalPort", "RemotePort", "Direction", "IpProtocol"),
        )
    }
}

/** Older sources have no flag. An explicit string or null is invalid and must not imply completeness. */
internal fun JsonObject.completeFlag(): Boolean? = if ("complete" in this) {
    (this["complete"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
} else {
    true
}
