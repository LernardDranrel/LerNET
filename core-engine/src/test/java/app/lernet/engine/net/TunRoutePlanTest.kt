package app.lernet.engine.net

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TunRoutePlanTest {
    private val full = OpenTunInput(
        autoRoute = true,
        api33 = true,
        dnsMode = "hijack",
        inet4Address = listOf(TunRoutePlan.IPV4_LOCAL),
        inet6Address = listOf(TunRoutePlan.IPV6_ULA),
    )

    @Test
    fun fullVpnUsesOneStableHostAddressAndTheSameConnectedNetwork() {
        val options = TunRoutePlan.plan(full)
        val android = TunRoutePlan.forVpnService(full)
        assertThat(android.addresses).containsExactly(CidrPrefix("172.19.0.1", 32), TunRoutePlan.IPV6_ULA).inOrder()
        assertThat(android.routes).containsExactlyElementsIn(options.routes + CidrPrefix("172.19.0.0", 30)).inOrder()
        assertThat(android.dnsServers).containsExactly("172.19.0.2")
        assertThat(android.excludes).isEmpty()
        assertThat(options.addresses.first()).isEqualTo(CidrPrefix("172.19.0.1", 30))
        val legacy = full.copy(
            api33 = false,
            inet4RouteRange = listOf(TunRoutePlan.IPV4_DEFAULT),
            inet6RouteRange = listOf(TunRoutePlan.IPV6_DEFAULT),
        )
        val onLegacy = TunRoutePlan.forVpnService(legacy)
        assertThat(onLegacy.addresses).isEqualTo(android.addresses)
        assertThat(onLegacy.routes).isEqualTo(android.routes)
        assertThat(TunRoutePlan.forVpnService(full.copy(inet4RouteAddress = listOf(TunRoutePlan.IPV4_DEFAULT))).addresses)
            .isEqualTo(android.addresses)
    }

    @Test
    fun builderNeverOverwritesCustomAddressingRoutesOrExclusions() {
        val custom = CidrPrefix("10.2.3.4", 28)
        val subnet = CidrPrefix("10.0.0.0", 8)
        val network = CidrPrefix("172.19.0.0", 30)
        listOf(
            full.copy(autoRoute = false),
            full.copy(inet4Address = emptyList()),
            full.copy(inet4Address = listOf(custom)),
            full.copy(inet4Address = listOf(TunRoutePlan.IPV4_LOCAL, custom)),
            full.copy(inet4Address = listOf(CidrPrefix("172.19.0.1", 25))),
            full.copy(inet4RouteAddress = listOf(subnet)),
            full.copy(inet4RouteAddress = listOf(TunRoutePlan.IPV4_DEFAULT, network)),
            full.copy(inet4RouteExclude = listOf(subnet)),
            full.copy(inet4RouteExclude = listOf(network)),
            full.copy(api33 = false, inet4RouteRange = listOf(subnet)),
        ).forEach { input ->
            assertThat(TunRoutePlan.forVpnService(input)).isEqualTo(TunRoutePlan.plan(input))
        }
    }

    @Test
    fun aDisabledResolverStaysOffAndAnExplicitResolverStaysInPlace() {
        val off = full.copy(dnsMode = "disabled")
        assertThat(TunRoutePlan.forVpnService(off).dnsServers).isEmpty()
        val dns = listOf("192.0.2.1", "2001:db8::1")
        val supplied = full.copy(dnsServers = dns)
        assertThat(TunRoutePlan.forVpnService(supplied).dnsServers).isEqualTo(dns)
    }

    @Test
    fun api33EmptyRoutesGetsDefaultWhenAddressExists() {
        val planned = TunRoutePlan.plan(
            OpenTunInput(
                autoRoute = true,
                api33 = true,
                dnsMode = "hijack",
                inet4Address = listOf(TunRoutePlan.IPV4_LOCAL),
            ),
        )
        assertThat(planned.addresses).containsExactly(TunRoutePlan.IPV4_LOCAL)
        assertThat(planned.routes).containsExactly(TunRoutePlan.IPV4_DEFAULT)
        assertThat(planned.notes.joinToString()).contains("0.0.0.0/0")
        assertThat(planned.dnsServers).containsExactly("172.19.0.2")
    }

    @Test
    fun api33CustomRoutesAreNotOverlaidWithDefault() {
        val custom = CidrPrefix("1.2.3.0", 24)
        val planned = TunRoutePlan.plan(
            OpenTunInput(
                autoRoute = true,
                api33 = true,
                dnsMode = "hijack",
                inet4Address = listOf(TunRoutePlan.IPV4_LOCAL),
                inet4RouteAddress = listOf(custom),
                dnsServers = listOf("172.19.0.2"),
            ),
        )
        assertThat(planned.routes).containsExactly(custom)
        assertThat(planned.routes).doesNotContain(TunRoutePlan.IPV4_DEFAULT)
        assertThat(planned.dnsServers).containsExactly("172.19.0.2")
    }

    @Test
    fun pre33UsesRouteRangeOnly() {
        val range = listOf(CidrPrefix("0.0.0.0", 1), CidrPrefix("128.0.0.0", 1))
        val planned = TunRoutePlan.plan(
            OpenTunInput(
                autoRoute = true,
                api33 = false,
                dnsMode = "hijack",
                inet4Address = listOf(TunRoutePlan.IPV4_LOCAL),
                inet4RouteRange = range,
            ),
        )
        assertThat(planned.routes).isEqualTo(range)
        assertThat(planned.excludes).isEmpty()
    }

    @Test
    fun autoRouteFalseInstallsNoRoutesOrDns() {
        val planned = TunRoutePlan.plan(
            OpenTunInput(
                autoRoute = false,
                api33 = true,
                dnsMode = "hijack",
                inet4Address = listOf(TunRoutePlan.IPV4_LOCAL),
            ),
        )
        assertThat(planned.routes).isEmpty()
        assertThat(planned.dnsServers).isEmpty()
        assertThat(planned.notes.joinToString()).contains("autoRoute=false")
    }

    @Test
    fun ipv6DefaultOnlyWhenInet6AddressPresent() {
        val planned = TunRoutePlan.plan(
            OpenTunInput(
                autoRoute = true,
                api33 = true,
                dnsMode = "hijack",
                inet4Address = listOf(TunRoutePlan.IPV4_LOCAL),
                inet6Address = listOf(TunRoutePlan.IPV6_ULA),
            ),
        )
        assertThat(planned.routes).contains(TunRoutePlan.IPV4_DEFAULT)
        assertThat(planned.routes).contains(TunRoutePlan.IPV6_DEFAULT)
    }

    @Test
    fun nextIpv4Follows114DnsAddressRule() {
        assertThat(TunRoutePlan.nextIpv4(TunRoutePlan.IPV4_LOCAL)).isEqualTo("172.19.0.2")
    }
}
