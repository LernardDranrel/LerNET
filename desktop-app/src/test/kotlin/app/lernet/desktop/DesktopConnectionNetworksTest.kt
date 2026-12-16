package app.lernet.desktop

import app.lernet.routing.ConnectionNetworkFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopConnectionNetworksTest {
    private val port = "abdfb54e-521b-4dd1-9c73-4ff7344b08ef"
    private val office = "9a7a29b3-0f47-4e31-bf3d-b65bccc28fda"
    private val ethernet = """{"name":"Ethernet 1","transport":"ethernet",""" +
        """"adapter":"{${port.uppercase()}}","profile":"$office","profile_name":"Сеть офиса"}"""

    @Test fun exposedChoicesRetainLocalIdsAndDoNotTurnVisibleEthernetIntoTheCurrentNetwork() {
        val result = decodeWindowsConnectionNetworks(
            """{"current":{"transport":"wifi","ssid":" CompanyOffice "},"interfaces":[$ethernet,$ethernet]}"""
        )
        assertEquals("wifi", result.current.transport)
        assertEquals(" CompanyOffice ", result.current.ssid)
        assertTrue(result.current.profile.isEmpty())
        assertEquals(port, result.adapters.single().id)
        assertEquals("Ethernet 1", result.adapters.single().label)
        assertEquals(office, result.profiles.single().id)
        assertEquals("Сеть офиса", result.profiles.single().label)
    }

    @Test fun sameCableInAnotherNetworkDoesNotRetainTheOfficeProfileOrGuessAnSsid() {
        val other = decodeWindowsConnectionNetworks(
            """{"current":{"name":"Ethernet 1","transport":"ethernet","adapter":"$port","ssid":"Office"},"interfaces":[$ethernet]}"""
        )
        assertEquals(port, other.current.adapter)
        assertTrue(other.current.profile.isEmpty())
        assertTrue(other.current.ssid.isEmpty())
        val disconnected = decodeWindowsConnectionNetworks("""{"current":{},"interfaces":[$ethernet]}""")
        assertEquals(ConnectionNetworkFacts(), disconnected.current)
        assertEquals(port, disconnected.adapters.single().id)
    }
}
