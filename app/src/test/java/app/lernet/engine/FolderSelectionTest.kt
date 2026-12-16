package app.lernet.engine

import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderSelectionTest {
    private fun cassette(id: String, name: String): Profile {
        val outbound = NormalizedOutbound(
            "out-$id", "proxy", "socks",
            """{"type":"socks","tag":"proxy","server":"127.0.0.1","server_port":1080}"""
        )
        return Profile(id, name, 0, 0, ProfileSource.JSON_PASTE, outbound.id, listOf(outbound), null, null)
    }

    @Test fun failoverNamesFollowTheShelfOrderWithoutChangingAnySelectionIds() {
        val profiles = listOf(cassette("a", "Офис"), cassette("b", "офис"), cassette("c", "Офис · №1"))
        val groups = listOf(
            Group("home", "Сеть", emptyList()),
            Group("work", "Сеть", listOf("b", "c", "a"), autoFailover = true)
        )
        val active = requireNotNull(failoverGroup("a", groups, profiles))
        assertEquals("Сеть · №2", active.name)
        assertEquals(false, active.selectedAsFolder)
        assertEquals(true, failoverGroup("a", groups, profiles, selectedFolderId = "work")?.selectedAsFolder)
        assertEquals(listOf("out-b", "out-c", "out-a"), active.outboundIds)
        assertEquals("Офис · №3", active.labels["out-a"])
        assertEquals("офис · №2", active.labels["out-b"])
        assertEquals("Офис · №1", active.labels["out-c"])
        assertEquals("Офис", profiles.first().name)
    }
}
