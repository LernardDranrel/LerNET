package app.lernet.ui.routes

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMapTest {
    @Test fun libraryLabelsRequireAnUnambiguousCountry() {
        assertEquals("DE", MapRegions.labelCountry("Germany 3"))
        assertEquals("NL", MapRegions.labelCountry("Netherlands"))
        assertEquals("JP", MapRegions.labelCountry("🇯🇵 Tokyo"))
        assertEquals("GB", MapRegions.labelCountry("United Kingdom 2"))
        assertNull(MapRegions.labelCountry("Germany via Netherlands"))
        assertNull(MapRegions.labelCountry("Домашний VPN"))
    }

    @Test fun plotOnlyMeasuredPublicHopsWithACountry() {
        val known = RouteMapHop(2, "8.8.8.8", "us", 18)
        assertEquals("US", known.region?.code)
        assertTrue(requireNotNull(known.position).x < .5f)
        assertNull(known.copy(country = null).position)
        assertNull(known.copy(ip = null).position)
        assertNull(known.copy(tcpOnly = true).position)
        for (ip in listOf(
            "127.0.0.1", "192.168.3.1", "100.64.1.1", "203.0.113.8", "169.254.8.1",
            "fd12::1", "fe80::a", "2001:db8::1", "vpn.example"
        )) {
            assertNull(ip, known.copy(ip = ip).position)
        }
        assertNotNull(known.copy(ip = "2001:4860:4860::8888").position)
    }

    @Test fun datelineTransitIsSplitAtTheSameLatitudeInEachDirection() {
        val west = MapPosition(.08f, .3f)
        val east = MapPosition(.96f, .6f)
        for ((a, b) in listOf(west to east, east to west)) {
            val parts = mapSegments(a, b)
            assertEquals(2, parts.size)
            assertEquals(a, parts.first().first)
            assertEquals(b, parts.last().second)
            assertEquals(parts[0].second.y, parts[1].first.y, 0.00001f)
            assertEquals(1f, abs(parts[0].second.x - parts[1].first.x), 0.00001f)
        }
        assertEquals(1, mapSegments(west, west.copy(x = .2f)).size)
    }
}
