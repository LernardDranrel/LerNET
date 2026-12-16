package app.lernet.engine.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestEndpointTest {
    @Test fun packetDestinationRoundTripsWithoutTreatingTheLastIpv6GroupAsAPort() {
        for (host in listOf("127.0.0.1", "2001:db8::8443", "::1", "radio.example")) {
            val address = RequestEndpoint(host, 853)
            assertEquals(address, RequestEndpoint.fromCore(address.display))
            assertEquals(853, address.tcpTarget()?.second)
        }
        assertEquals("[2001:db8::8443]:853", RequestEndpoint.format("[2001:db8::8443]", 853))
        assertEquals("2001:db8::8443", RequestEndpoint.fromCore("2001:db8::8443").display)
        assertEquals("radio.example", RequestEndpoint.fromCore("radio.example:0").display)
        assertEquals("—", RequestEndpoint.fromCore("").display)
    }

    @Test fun noSilentRepairsBeforeAnyNetworkCall() {
        for (invalid in listOf(
            "::1", "2001:db8::8443", "[::1]", "[::1:443", "::1]:443", "[test.example]:443",
            "host.example:+443", "[]:443", "a@b.example:443", "example.com/path:443", "host.example:65536",
            "host.example:0", "[fe80::4%wlan0]:443", "a\r\n:443", "900.0.0.1:443", "example.com:"
        )) {
            assertNull(invalid, RequestEndpoint.fromCore(invalid).tcpTarget())
        }
    }
}
