package app.lernet.vpn

import app.lernet.vpn.expert.AndroidExpertEnvironmentState
import app.lernet.vpn.expert.AndroidVpnLockdown
import app.lernet.vpn.expert.AndroidVpnUse
import app.lernet.vpn.expert.AndroidVpnUse.AVAILABLE
import app.lernet.vpn.expert.AndroidVpnUse.LERNET
import app.lernet.vpn.expert.AndroidVpnUse.OTHER
import app.lernet.vpn.expert.AndroidVpnUse.UNKNOWN
import app.lernet.vpn.expert.vpnUse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalLinksTest {
    @Test fun anOwnedTunnelNeverHidesAnotherVpnOrAnInconclusiveRead() {
        assertEquals(AVAILABLE, vpnUse(emptyList(), false))
        assertEquals(AVAILABLE, vpnUse(listOf(AVAILABLE), true))
        assertEquals(LERNET, vpnUse(listOf(AVAILABLE, LERNET), true))
        assertEquals(UNKNOWN, vpnUse(listOf(LERNET), false))
        assertEquals(UNKNOWN, vpnUse(null, true))
        assertEquals(UNKNOWN, vpnUse(listOf(UNKNOWN, LERNET), true))
        assertEquals(OTHER, vpnUse(listOf(LERNET, OTHER), true))
        assertEquals(OTHER, vpnUse(listOf(OTHER, UNKNOWN, LERNET), true))
        val enabled = AndroidExpertEnvironmentState(LERNET, AndroidVpnLockdown.ENABLED, true)
        assertTrue(enabled.crashProtectionVerified)
        assertFalse(enabled.copy(vpn = OTHER).crashProtectionVerified)
        assertFalse(enabled.copy(lockdown = AndroidVpnLockdown.UNKNOWN).crashProtectionVerified)
        for (state in AndroidVpnUse.entries) assertEquals(state == OTHER || state == UNKNOWN, state.startBlock != null)
    }

    @Test fun aHandoverDuringAReadDoesNotCombineTwoRoutes() {
        var active = "old"
        var members = setOf("old", "new")
        val response = checkedNetworkRead({ active }, { members }) { net, current ->
            active = "new"
            members = setOf("new")
            net to current
        }
        assertEquals(listOf("new" to true), response)
        var flips = 0
        assertNull(
            checkedNetworkRead({ active }, { setOf("old", "new") }) { net, current ->
                if (net == "new") {
                    flips++
                    active = if (active == "old") "new" else "old"
                }
                net to current
            }
        )
        assertEquals(2, flips)
        assertNull(checkedNetworkRead({ "absent" }, { setOf("a") }) { _, _ -> error("no active member") })
        assertEquals(emptyList<Int>(), checkedNetworkRead({ null }, { emptySet<Int>() }) { net, _ -> net })
    }

    @Test fun noSynchronousEnumerationOrStaleLinkCanReassignTheActiveSim() {
        val history = mutableListOf<Int?>()
        lateinit var catalog: LinkCatalog<Int, String, String>
        catalog = LinkCatalog({ it == "mobile" }) { history.add(catalog.onlyCellular) }
        catalog.available(1)
        catalog.capabilities(1, "mobile")
        assertEquals(1, catalog.onlyCellular)
        assertTrue(catalog.links(null).isEmpty())
        catalog.link(1, "rmnet0")
        catalog.available(1)
        assertEquals(1, catalog.links(null).size)
        catalog.available(2)
        assertNull(catalog.onlyCellular)
        catalog.link(2, "wlan0")
        catalog.capabilities(2, "wifi")
        assertEquals(1, catalog.onlyCellular)
        catalog.available(3)
        catalog.capabilities(3, "mobile")
        assertNull(catalog.onlyCellular)
        val chosen = UnderlayCallbackState.Facts(1, "mobile", "updated")
        assertEquals(listOf("updated", "wlan0"), catalog.links(chosen).map { it.link })
        val before = catalog.links(null)
        catalog.lost(1)
        catalog.capabilities(1, "mobile")
        catalog.link(1, "stale")
        assertEquals(3, catalog.onlyCellular)
        assertEquals(listOf("wlan0"), catalog.links(null).map { it.link })
        assertEquals(listOf("rmnet0", "wlan0"), before.map { it.link })
        catalog.lost(3)
        assertNull(catalog.onlyCellular)
        assertEquals(listOf(1, null, 1, null, 3, null), history)
    }
}
