package app.lernet.desktop.observation

import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.NetworkRouteSelection
import app.lernet.engine.net.observation.ObservationGuide
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState
import com.google.common.truth.Truth.assertThat
import org.junit.Assert
import org.junit.Test

class WindowsNetworkObservationTest {
    @Test fun clippedOrMalformedValuesCannotBeComparedAsCompleteTables() {
        val clipped = WindowsNetworkObservation.parseSource(
            definition,
            ObservationCommandResult(0, """{"state":"AVAILABLE","rows":[{"InterfaceGuid":"ab","Name":"${"x".repeat(17_000)}"}]}""")
        )
        assertThat(clipped.complete).isFalse()
        assertThat(clipped.rows.single().title.length).isAtMost(16_384)
        for (invalid in listOf(
            """{"state":"AVAILABLE","rows":false}""",
            """{"state":"AVAILABLE","rows":[null]}""",
            """{"state":"EMPTY","rows":[{"id":"fixture-private"}]}""",
            """{"state":"AVAILABLE","rows":[],"complete":"garbage"}""",
        )) {
            val actual = WindowsNetworkObservation.parseSource(definition, ObservationCommandResult(0, invalid))
            assertThat(actual.complete).isFalse()
            assertThat(actual.detail).doesNotContain("fixture-private")
        }
    }

    @Test fun `every Windows source has a reading guide`() {
        val missing = WindowsNetworkObservation.definitions.map { it.id }.filterNot {
            it in ObservationGuide.sourceIds
        }
        Assert.assertEquals(emptyList<String>(), missing)
    }

    private val definition = WindowsObservationDefinition("adapters", "Адаптеры", "Пояснение")

    @Test fun parsesUnicodeAndStableAdapterGuid() {
        val source = WindowsNetworkObservation.parseSource(
            definition,
            ObservationCommandResult(
                0,
                """{"state":"AVAILABLE","rows":[{"InterfaceGuid":"guid-1","ifIndex":5,""" +
                    """"Name":"Домашняя сеть","Status":"Up","Virtual":false}],"detail":""}"""
            )
        )
        assertThat(source.state).isEqualTo(SourceState.AVAILABLE)
        assertThat(source.rows.single().id).isEqualTo("adapters:guid-1")
        assertThat(source.rows.single().title).isEqualTo("Домашняя сеть")
        assertThat(source.rows.single().fields["Virtual"]).isEqualTo("false")
    }

    @Test fun brokenOrClippedJsonIsExplicitFailureWithoutPrivateBody() {
        val clipped = WindowsNetworkObservation.parseSource(
            definition,
            ObservationCommandResult(0, "{}", outputTruncated = true)
        )
        assertThat(clipped.state).isEqualTo(SourceState.ERROR)
        assertThat(clipped.complete).isFalse()
        assertThat(clipped.detail).contains("4 МБ")
        val malformed = WindowsNetworkObservation.parseSource(
            definition,
            ObservationCommandResult(0, "{\"private\":\"fixture-private-marker")
        )
        assertThat(malformed.state).isEqualTo(SourceState.ERROR)
        assertThat(malformed.detail).contains("JSON")
        assertThat(malformed.detail).doesNotContain("fixture-private-marker")
    }

    @Test fun timeoutAndDeniedAreDistinctFromEmpty() {
        assertThat(WindowsNetworkObservation.parseSource(definition, ObservationCommandResult(null, "", true)).state)
            .isEqualTo(SourceState.TIMEOUT)
        assertThat(
            WindowsNetworkObservation.parseSource(
                definition,
                ObservationCommandResult(
                    0,
                    """{"state":"ACCESS_DENIED","rows":[],"detail":"Запрещено"}"""
                )
            ).state
        ).isEqualTo(SourceState.ACCESS_DENIED)
        assertThat(
            WindowsNetworkObservation.parseSource(
                definition,
                ObservationCommandResult(
                    0,
                    """{"state":"AVAILABLE","rows":[],"detail":""}"""
                )
            ).state
        ).isEqualTo(SourceState.EMPTY)
    }

    @Test fun assemblesRouteWithFamilySpecificInterfaceMetricAndRealProcessOwner() {
        fun s(id: String, vararg rows: Map<String, String>) = ObservationSource(
            id,
            id,
            "",
            rows = rows.mapIndexed { index, fields -> EvidenceRow("$id:$index", "", fields) }
        )
        val snapshot = WindowsNetworkObservation.assemble(
            listOf(
                s(
                    "adapters",
                    mapOf("InterfaceGuid" to "stable-guid", "ifIndex" to "5", "Name" to "VPN", "Status" to "Up", "Virtual" to "True")
                ),
                s(
                    "interfaces",
                    mapOf(
                        "InterfaceIndex" to "5", "AddressFamily" to "2", "InterfaceMetric" to "10", "CompartmentId" to "1",
                        "NlMtu" to "1400"
                    ),
                    mapOf("InterfaceIndex" to "5", "AddressFamily" to "23", "InterfaceMetric" to "50", "CompartmentId" to "1")
                ),
                s(
                    "routes",
                    mapOf(
                        "DestinationPrefix" to "::/0", "NextHop" to "::", "InterfaceIndex" to "5", "RouteMetric" to "5",
                        "CompartmentId" to "1", "PolicyStore" to "ActiveStore"
                    )
                ),
                s("listeners", mapOf("LocalAddress" to "127.0.0.1", "LocalPort" to "2080", "OwningProcess" to "123")),
                s("processes", mapOf("ProcessId" to "123", "Name" to "ForeignVPN.exe")),
            ),
            0, true
        )
        assertThat(snapshot.routes.single().adapterId).isEqualTo("stable-guid")
        assertThat(snapshot.routes.single().interfaceMetric).isEqualTo(50)
        assertThat(snapshot.adapters.single().mtu).isEqualTo(1400)
        assertThat(snapshot.listeners.single().process).isEqualTo("ForeignVPN.exe")
    }

    @Test fun socketTitlesKeepMissingProcessNamesAndIpv6WildcardsUnambiguous() {
        fun source(id: String, fields: Map<String, String>) = ObservationSource(
            id, id, "", rows = listOf(EvidenceRow(id, "", fields))
        )
        val local = mapOf("LocalAddress" to "::", "LocalPort" to "8443", "OwningProcess" to "18")
        val snapshot = WindowsNetworkObservation.assemble(
            listOf(
                source("listeners", local),
                source("connections", local + mapOf("OwningProcess" to "19", "RemoteAddress" to "[2001:db8::1]", "RemotePort" to "443")),
                source("processes", mapOf("ProcessId" to "19", "Name" to "sample.exe")),
            ),
            1, false
        )
        fun title(id: String) = snapshot.sources.single { it.id == id }.rows.single().title
        assertThat(title("listeners")).isEqualTo("PID 18 · [::]:8443")
        assertThat(title("connections")).isEqualTo("sample.exe · [2001:db8::1]:443")
    }

    @Test fun scriptHasReadOnlyCommandsAndNoProfileSecrets() {
        val script = requireNotNull(javaClass.getResourceAsStream("/observation.ps1")).bufferedReader().use { it.readText() }
        assertThat(script).doesNotContain("CommandLine")
        assertThat(script).doesNotContain("Get-VpnConnection -Name")
        assertThat(script).doesNotContain("netsh.exe\" winsock reset")
        assertThat(script).contains("Get-DnsClientNrptPolicy -Effective")
        assertThat(script).contains("Get-NetRoute -IncludeAllCompartments -PolicyStore ActiveStore")
    }

    @Test fun anUnknownAdapterStateOrAmbiguousInterfaceMetricCannotBecomeAnActiveRoute() {
        fun records(id: String, vararg fields: Map<String, String>) = ObservationSource(
            id, id, "",
            rows = fields.mapIndexed { i, values -> EvidenceRow("$id:$i", id, values) }
        )
        val adapter = mapOf("ifIndex" to "9", "Name" to "Ethernet", "Status" to "Unknown")
        val ip = mapOf("InterfaceIndex" to "9", "AddressFamily" to "IPv4", "InterfaceMetric" to "15", "CompartmentId" to "1")
        val path = mapOf(
            "InterfaceIndex" to "9", "DestinationPrefix" to "0.0.0.0/0", "PolicyStore" to "ActiveStore",
            "NextHop" to "192.0.2.1", "RouteMetric" to "5", "CompartmentId" to "1"
        )
        val snap = WindowsNetworkObservation.assemble(
            listOf(
                records("adapters", adapter),
                records("interfaces", ip, ip + ("InterfaceMetric" to "200")), records("routes", path)
            ),
            0, true
        )
        assertThat(snap.adapters).isEmpty()
        assertThat(snap.sources.first().complete).isFalse()
        assertThat(snap.routes.single().metricsKnown).isFalse()
        val known = snap.copy(sources = listOf(records("adapters")), routes = listOf(snap.routes.single().copy(metricsKnown = true)))
        assertThat(NetworkRouteSelection.select(known, "192.0.2.10").selected).isNull()
    }

    @Test fun absentRouteMetricDoesNotBecomeKnownZeroCostRoute() {
        fun source(id: String, fields: Map<String, String>) = ObservationSource(id, id, "", rows = listOf(EvidenceRow(id, id, fields)))
        val snapshot = WindowsNetworkObservation.assemble(
            listOf(
                source(
                    "interfaces",
                    mapOf("InterfaceIndex" to "5", "AddressFamily" to "IPv4", "InterfaceMetric" to "10", "CompartmentId" to "1")
                ),
                source(
                    "routes",
                    mapOf(
                        "DestinationPrefix" to "0.0.0.0/0", "NextHop" to "192.0.2.1", "InterfaceIndex" to "5",
                        "CompartmentId" to "1", "PolicyStore" to "ActiveStore"
                    )
                ),
            ),
            0, true
        )
        assertThat(snapshot.routes.single().metricsKnown).isFalse()
    }
}
