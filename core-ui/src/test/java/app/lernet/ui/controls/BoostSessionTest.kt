package app.lernet.ui.controls

import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.NormalizedOutbound
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.boost.SavedBoostExits
import app.lernet.engine.policy.VpnStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostSessionTest {
    private val last = BoostActivity(
        "base",
        BoostNetwork.identify("test", "PRIVATE"),
        traffic = BoostTrafficCounts(120, 118),
    )

    @Test
    fun aSecondNameWithoutAnExitDoesNotOfferToInterruptTheCurrentConnection() = runBlocking {
        val members = listOf("first" to "Работа", "empty" to "Запасная")
        val setup = BoostSetup("Дом", "base", members, FolderConnection(boost = FolderBoost(enabled = true)))
        val library = SavedBoostExits.from(members, { it.first }) {
            if (it.first == "empty") {
                null
            } else {
                NormalizedOutbound(
                    "proxy", "proxy", "socks", """{"type":"socks","server":"example.test","server_port":80}""",
                )
            }
        }
        val session = BoostSession("base", VpnStatus.ONLINE, savedExits = library)
        assertFalse(setup.canRestart(session, null))
        assertFalse(setup.canChoose(session.copy(selectedFolderId = "other")))
        val checked = setup.copy(inventory = library.inventory(setup.names.keys, null))
        assertFalse(checked.canRestart(session, null))
        assertFalse(checked.canChoose(session.copy(selectedFolderId = "other")))
        assertTrue(checked.canRestart(session, last.copy(resetFailed = true)))
    }

    @Test
    fun aPreviousCounterDisappearsAsSoonAsThePanelChangesOwnership() {
        val session = BoostSession("base", VpnStatus.ONLINE)
        assertEquals("Boost · с ответом 118 из 120", session.quickSummary(last))
        assertNull(session.quickSummary(null))
        assertNull(session.copy(expert = true).quickSummary(last))
        assertNull(session.copy(selectedFolderId = "other").quickSummary(last))
        assertNull(session.copy(selectedFolderId = null).quickSummary(last))
    }

    @Test
    fun noOldTrafficIsAnnouncedDuringInterruptionOrStop() {
        listOf(
            VpnStatus.WAITING_NETWORK,
            VpnStatus.STARTING,
            VpnStatus.RECONNECTING,
            VpnStatus.STOPPING,
            VpnStatus.STOP_FAILED,
            VpnStatus.OFF,
            VpnStatus.FAILED,
        ).forEach { status ->
            assertNull(status.toString(), BoostSession("base", status).quickSummary(last))
        }
    }
}
