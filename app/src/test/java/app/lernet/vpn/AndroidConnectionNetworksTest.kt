package app.lernet.vpn

import app.lernet.routing.ConnectionNetworkFacts
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidConnectionNetworksTest {
    private val cards = listOf(DataSim(3, 1, "Личная"), DataSim(10, 2, "Рабочая eSIM"))

    @Test fun activeDataCanDifferFromFirstInstalledSimAndFollowTheProfileToADifferentSlot() {
        val scope = subscriptionScope("0123456789abcdef")
        val facts = observedMobile(cards, scope, null, 10, true)
        assertEquals(2, facts.simSlot)
        assertEquals("Рабочая eSIM", facts.subscriptionName)
        val moved = observedMobile(listOf(DataSim(10, 1, "Переименована")), scope, null, 10, true)
        assertEquals(1, moved.simSlot)
        assertEquals(facts.subscription, moved.subscription)
        assertNotEquals(facts.subscription, observedMobile(cards, subscriptionScope("fedcba9876543210"), null, 10, true).subscription)
        assertEquals("", observedMobile(cards, null, null, 10, true).subscription)
    }

    @Test fun simultaneousCellularNetworksNeedAnIdentityBoundToTheSelectedLink() {
        val scope = subscriptionScope("0123456789abcdef")
        val ambiguous = observedMobile(cards, scope, null, 3, false)
        assertEquals(ConnectionNetworkFacts(transport = "cellular"), ambiguous)
        assertEquals(2, observedMobile(cards, scope, 10, 3, false).simSlot)
        assertEquals(ConnectionNetworkFacts(transport = "cellular"), observedMobile(cards, scope, null, null, true))
    }

    @Test fun changingLinksRemovesPreviouslyVisiblePrivateFactsFromTheNativeWire() {
        val wifi = ConnectionNetworkFacts(transport = "wifi", ssid = "CompanyOffice")
        assertEquals("""{"index":7,"transport":"wifi","ssid":"CompanyOffice"}""", physicalNetworkWire(wifi, 7))
        assertEquals("""{"index":9,"transport":"cellular"}""", physicalNetworkWire(ConnectionNetworkFacts(transport = "cellular"), 9))
        assertEquals("{}", physicalNetworkWire(wifi, -1))
        assertEquals("{}", physicalNetworkWire(ConnectionNetworkFacts(), 7))
        val mobile = physicalNetworkWire(observedMobile(cards, "local", 10, null, true), 9)
        assertEquals(
            Json.parseToJsonElement("""{"index":9,"transport":"cellular","sim_slot":2,"subscription":"local:10"}"""),
            Json.parseToJsonElement(mobile)
        )
        assertFalse(mobile.contains("Рабочая"))
    }

    @Test fun androidUnknownSsidAndAbsentDeviceScopeStayUnknown() {
        assertEquals("", readableSsid("<unknown ssid>"))
        assertEquals("<unknown ssid>", readableSsid("\"<unknown ssid>\""))
        assertEquals("", readableSsid("fffe"))
        assertEquals("fffe", readableSsid("\"fffe\""))
        assertEquals(" ", readableSsid("\" \""))
        assertEquals("", readableSsid(null))
        assertEquals(" Case Sensitive ", readableSsid("\" Case Sensitive \""))
        assertNull(subscriptionScope(null))
        assertNull(subscriptionScope("00000000"))
    }
}
