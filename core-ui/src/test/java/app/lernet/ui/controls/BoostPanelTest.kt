package app.lernet.ui.controls

import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostCoverage
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostInstallation
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.policy.VpnStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostPanelTest {
    private val session = BoostSession("base", VpnStatus.ONLINE)
    private val folder = BoostSetup(
        "База", "base", listOf("a" to "Первый", "b" to "Второй"), FolderConnection(boost = FolderBoost(enabled = true)),
    )
    private val installed = BoostInstallation(emptyList(), automatic = true, preferSameCountry = true, countries = emptyMap())
    private val active = BoostActivity(
        "base", BoostNetwork.identify("sample", "TEST"), installed = installed, traffic = BoostTrafficCounts(),
    )

    @Test fun anEnabledFolderIsNotProofOfAnInstalledPlan() {
        val noPlan = BoostPanel(folder, session, null, null)
        assertTrue(noPlan.showStatus)
        assertEquals("В этом сеансе Boost не запущен", noPlan.headline(null).first)
        val waiting = BoostPanel(folder, session, active.copy(network = null), null)
        assertEquals("Ждём исходную сеть", waiting.headline(null).first)
    }

    @Test fun noDomainAndNoFeedExplainTwoDifferentEmptyCounters() {
        val missing = active.copy(coverage = BoostCoverage(noDomain = 8))
        val interrupted = active.copy(coverage = BoostCoverage(feed = BoostFeedState.RESTORING))
        assertTrue(BoostPanel(folder, session, missing, null).headline(null).second.contains("домен неизвестен"))
        assertEquals("Восстанавливаем наблюдение", BoostPanel(folder, session, interrupted, null).headline(null).first)
    }

    @Test fun pendingAndSavedChangesRemainDistinctFromTheRunningPlan() {
        val changed = folder.copy(draft = FolderConnection(boost = FolderBoost(enabled = true, preferSameCountry = false)))
        assertFalse(BoostPanel(folder, session, active, null).pendingSettings())
        assertTrue(BoostPanel(changed, session, active, null).pendingSettings())
        val disabled = folder.copy(draft = FolderConnection(), saved = FolderConnection())
        val resetting = BoostPanel(disabled, session, active, null)
        assertTrue(resetting.showStatus)
        assertEquals("Выключаем Boost", resetting.headline(null).first)
        assertFalse(BoostPanel(disabled, session, null, null).showStatus)
    }
}
