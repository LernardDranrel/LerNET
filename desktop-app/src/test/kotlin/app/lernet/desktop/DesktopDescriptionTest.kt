package app.lernet.desktop

import app.lernet.desktop.expert.ExpertFolder
import app.lernet.desktop.expert.ExpertProfile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopDescriptionTest {
    @Test fun storageRoundTripsPrivateSettingsWithoutLeakingThroughUiDescriptions() {
        val link = "https://updates.example/sub/PRIVATE-LINK"
        val outbound = StoredOutbound("o", "exit", "socks", """{"password":"PRIVATE-PASSWORD"}""")
        val profile = StoredProfile("p", "PRIVATE-NAME", "VLESS", listOf(outbound), "o", subscriptionUrl = link)
        val group = StoredGroup("g", "PRIVATE-FOLDER", subscriptionUrl = link)
        val saved = StoredState(
            profiles = listOf(profile), groups = listOf(group), proxyUsername = "PRIVATE-USER",
            proxyPassword = "PRIVATE-LOGIN", bypassApps = listOf("PRIVATE.exe"), healthUrl = link,
        )
        val state = DesktopUiState(saved = saved, message = "PRIVATE-MESSAGE")
        val wire = Json.encodeToString(saved)
        assertTrue(wire.contains("PRIVATE-PASSWORD") && wire.contains("PRIVATE-LOGIN"))
        assertEquals(saved, Json.decodeFromString<StoredState>(wire))
        val expert = ExpertProfile("p", profile.name, subscriptionUrl = link)
        val folder = ExpertFolder("g", group.name, subscriptionUrl = link)
        for (item in listOf(outbound, profile, group, saved, state, expert, folder)) {
            assertFalse(item.javaClass.simpleName, item.toString().contains("PRIVATE"))
        }
    }
}
