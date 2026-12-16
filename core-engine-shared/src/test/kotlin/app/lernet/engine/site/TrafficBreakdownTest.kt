package app.lernet.engine.site

import org.junit.Assert.assertEquals
import org.junit.Test

class TrafficBreakdownTest {
    private val rows = listOf(
        TrafficEntry("1", "Office", "EXAMPLE.test.", "VPN", 20, 200, false, 1200),
        TrafficEntry("2", "Office", "example.test", "DIRECT", 10, 0, true, 1500),
        TrafficEntry("3", "Radio", "x.example.test", "VPN", 40, 1000, null, null),
        TrafficEntry("4", "", "", "", 0, 0, false, null),
    )

    @Test fun exactHostBoundaryAndUnknownStateSurviveAggregation() {
        val summary = TrafficGroup("", rows)
        val hosts = summary.groups(BreakdownBy.DESTINATION)
        assertEquals(3, hosts.size)
        assertEquals("x.example.test", hosts.first().label)
        assertEquals(1, hosts.first().unknown)
        assertEquals(0, hosts.first().active)
        val site = hosts[1]
        assertEquals(2, site.entries.size)
        assertEquals(2, site.routes.size)
        assertEquals(230L, site.total)
        assertEquals(1, site.sentWithoutIncoming)
        assertEquals(1, summary.active)
        assertEquals(1270L, summary.total)
        for (by in BreakdownBy.entries) assertEquals(summary.total, summary.groups(by).sumOf { it.total })
    }

    @Test fun filteredHistoryDoesNotCountUnselectedEntriesOrWrapCounters() {
        val only = TrafficGroup("", rows.take(1))
        assertEquals(220L, only.total)
        assertEquals(1, only.groups(BreakdownBy.ROUTE).size)
        val huge = TrafficGroup("", rows + rows[0].copy(upload = Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, huge.total)
    }
}
