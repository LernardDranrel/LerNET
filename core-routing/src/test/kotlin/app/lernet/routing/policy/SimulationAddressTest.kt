package app.lernet.routing.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulationAddressTest {
    @Test fun numbersThatCannotBeMatchedAreNeitherHostsNorValidSimulationInputs() {
        for (invalid in listOf("010.0.0.1", "127。0。0。1", "１２７.０.０.１", "2001:00000::2", "2001::099.1.2.3")) {
            assertFalse(invalid, SimulationAddress.literal(invalid))
            assertFalse(invalid, SimulationAddress.domain(invalid))
            assertNull(invalid, SimulationAddress.pasted(invalid))
            assertNull(invalid, SimulationAddress.pasted("site.test = $invalid"))
            val batch = RouteTestSeries.parse("ok.test\n$invalid", PolicySimulationInput())
            assertTrue(invalid, batch.rows.isEmpty())
            assertTrue(invalid, batch.error.orEmpty().startsWith("Строка 2"))
        }
        assertEquals("1.2.3.4", PolicyDestinationAddress.normalize("1.02.3.4"))
    }

    @Test fun splitPastedHostAndDiscardPathQueryAndFragment() {
        val address = requireNotNull(SimulationAddress.pasted("https://пример.рф:8443/path?token=test-token#x"))
        assertEquals("xn--e1afmkfd.xn--p1ai", address.domain)
        assertEquals(8443, address.destinationPort)
        assertNull(address.network)
        assertNull(address.protocol)
        assertFalse("test-token" in address.toString())
        assertEquals(443, SimulationAddress.pasted("HTTPS://[2001:db8::1]/")?.destinationPort)
        assertNotNull(SimulationAddress.pasted("https://[2001:db8::1]/")?.destinationIp)
        assertEquals(80, SimulationAddress.pasted("http://server.example")?.destinationPort)
        val paired = requireNotNull(SimulationAddress.pasted("office.example:443 = 192.0.2.33"))
        assertEquals("192.0.2.33", paired.destinationIp)
        assertEquals("office.example", paired.domain)
        assertEquals(443, paired.destinationPort)
    }

    @Test fun rejectAuthoritiesBadPortsAndMultiLineContentWithoutInferringASite() {
        listOf(
            "", "https://u:pw@test.invalid", "https://example.invalid:0", "ftp://example.invalid",
            "host.example\nother", "https://1.2.3.4=1.1.1.1", "https://::1", "2001:db8::1%25name", "a::b::c",
            "[::1]:65536"
        ).forEach { assertNull(it, SimulationAddress.pasted(it)) }
        listOf("0", "+1", "-1", "9999999", "65536", "4 43").forEach { assertFalse(it, SimulationAddress.port(it)) }
        listOf("", "1", "65535").forEach { assertTrue(SimulationAddress.port(it)) }
        assertFalse(SimulationAddress.literal("abc.def"))
        assertFalse(SimulationAddress.literal("0000.1.2.3"))
        assertFalse(SimulationAddress.domain("example.invalid:443"))
        assertFalse(SimulationAddress.domain("1.2.3.4"))
        assertTrue(SimulationAddress.domain("пример.рф"))
        assertTrue(SimulationAddress.literal("2001:db8::1"))
    }
}
