package app.lernet.engine.net.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotPathTest {
    private val routes = listOf(
        ObservedRoute("0.0.0.0/0", "192.0.2.1", "lan", 1, 1),
        ObservedRoute("198.51.100.0/24", "192.0.2.10", "lan", 1, 1, 30),
        ObservedRoute("198.51.100.0/24", "192.0.2.11", "lan", 1, 20, 1),
        ObservedRoute("198.51.100.33/32", "", "off", 2, 1),
        ObservedRoute("198.51.100.33/32", "", "lan", 1, 1, store = "PersistentStore"),
        ObservedRoute("198.51.100.33/32", "", "lan", 1, 1, compartment = "5"),
        ObservedRoute("::/0", "fe80::1", "lan", 1, 1),
    )
    private val snapshot = NetworkSnapshot(
        platform = "Windows", startedAt = 0, routes = routes,
        adapters = listOf(
            ObservedAdapter("off", 2, "Отключён", up = false),
            ObservedAdapter("lan", 1, "Ethernet", up = true, dns = listOf("192.0.2.53"))
        )
    )
    private fun inspect(s: NetworkSnapshot) = SnapshotPath.inspect(s, "198.51.100.33")

    @Test fun exactReasonsAgreeWithSelector() {
        val path = inspect(snapshot)
        assertTrue(path.reliable)
        assertEquals(NetworkRouteSelection.select(snapshot, "198.51.100.33").selected, path.rows.first().route)
        assertEquals(
            setOf(
                PathReason.PREFERRED, PathReason.DOWN, PathReason.BROADER, PathReason.HIGHER_COST,
                PathReason.STORED, PathReason.OTHER_CONTEXT
            ),
            path.rows.map { it.reason }.toSet()
        )
        assertEquals("192.0.2.11", path.rows.first().route.nextHop)
        assertEquals(1, SnapshotPath.inspect(snapshot, "2001:db8::1").rows.size)
        assertTrue(SnapshotPath.inspect(snapshot, "example.org").rows.isEmpty())
    }

    @Test fun withheldOrAmbiguousDataDoesNotCreateAWinner() {
        val equal = inspect(snapshot.copy(routes = routes + routes[2].copy(nextHop = "192.0.2.12")))
        assertEquals(2, equal.rows.count { it.reason == PathReason.TIE })
        assertFalse(equal.reliable)
        val incomplete = inspect(snapshot.copy(sources = listOf(ObservationSource("routes", "", "", complete = false))))
        assertFalse(incomplete.reliable)
        assertTrue(incomplete.rows.any { it.reason == PathReason.UNKNOWN })
        val android = inspect(snapshot.copy(platform = "Android", routes = routes.take(3).map { it.copy(metricsKnown = false) }))
        assertFalse(android.reliable)
        assertEquals(3, android.rows.count { it.reason == PathReason.VISIBLE })
    }

    @Test fun disconnectedOrStoredDefaultIsNotPresentedAsPrimary() {
        val first = routes.first().copy(adapterId = "off", interfaceIndex = 2)
        val table = NetworkTable.build(snapshot.copy(routes = listOf(first) + routes))
        assertEquals("Ethernet", table.first().rows.first().value)
        val empty = NetworkTable.build(snapshot.copy(adapters = snapshot.adapters.take(1)))
        assertTrue(empty.first().rows.first().value.contains("Нет активного"))
    }
}
