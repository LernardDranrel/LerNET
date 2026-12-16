package app.lernet.desktop

import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import app.lernet.config.model.FolderBoost
import app.lernet.desktop.protection.SimpleGuardStatus
import app.lernet.engine.RunMode
import app.lernet.engine.policy.HandshakeKey
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.ui.controls.InstrumentAuxKey
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class WindowsSessionConsentTest : WindowsConsentFixture() {
    @Test fun liveReplyFromDeadProcessCannotBecomeTheReadingForItsReplacement() = useSession {
        val entered = CountDownLatch(1)
        val reply = CountDownLatch(1)
        manual.set {
            entered.countDown()
            check(reply.await(30, TimeUnit.SECONDS))
            TunnelHealthResult(latencyMs = 1486)
        }
        try {
            controller.probes.check(listOf("a"))
            assertTrue(entered.await(12, TimeUnit.SECONDS))
            val old = tunnel.attemptId
            launches.first().exit()
            withTimeout(12_000) { controller.state.first { it.recoveryPending } }
            elapsedOffset.addAndGet(60_001)
            ready(2)
            assertNotEquals(old, tunnel.attemptId)
        } finally {
            reply.countDown()
        }
        val row = withTimeout(5_000) { controller.state.first { it.probes["a"]?.checking != true } }.probes["a"]
        assertNull(row?.tunnelLatencyMs)
        assertFalse(row?.noResponse == true)
        assertNull(row?.budgetWaitMs)
    }

    @Test fun liveBudgetWaitEndsWhenTheTargetIsStopped() = useSession {
        val key = HandshakeKey("127.0.0.1", 39011, "127.0.0.1")
        repeat(2) { assertTrue(budget.tryTake(key, elapsed())) }
        controller.probes.check(listOf("a"))
        withTimeout(5_000) { controller.state.first { it.probes["a"]?.budgetWaitMs != null } }
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        val state = withTimeout(4_000) { controller.state.first { it.probes["a"]?.checking != true } }
        assertNull(state.probes["a"]?.budgetWaitMs)
        assertNull(state.probes["a"]?.tunnelLatencyMs)
        assertFalse(state.probes["a"]?.noResponse == true)
    }

    @Test fun confirmationToStopAnEarlierLaunchCannotStopItsReplacementOnTheSameProfile() = useSession {
        val offered = tunnel.attemptId
        launches.first().exit()
        ready(2)
        val replacement = tunnel.attemptId
        assertNotEquals(offered, replacement)
        val running = requireNotNull(process.captureRunningLaunch())
        assertFalse(controller.disconnectIfCurrent(offered))
        assertSame(running, process.captureRunningLaunch())
        assertTrue(controller.disconnectIfCurrent(replacement))
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        assertFalse(controller.disconnectIfCurrent(replacement))
    }

    @Test fun aCheckCanUseTheLastSlotBeforeTheScheduledRetryWakes() = useSession {
        val key = HandshakeKey("127.0.0.1", 39011, "127.0.0.1")
        launches.first().exit()
        val pending = withTimeout(12_000) { controller.state.first { it.recoveryPending } }
        assertEquals(1, budget.used(key, elapsed()))
        repeat(2) { assertTrue(budget.tryTake(key, elapsed())) }
        elapsedOffset.addAndGet(12_000)
        val deferred = withTimeout(12_000) {
            controller.state.first { it.recoveryPending && it.message != pending.message && !it.busy }
        }
        assertEquals(1, launches.size)
        assertFalse(deferred.waitingForNetwork)
        assertEquals(3, budget.used(key, elapsed()))
        elapsedOffset.addAndGet(60_000)
        ready(2)
        assertEquals(1, budget.used(key, elapsed()))
        assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
        assertFalse(controller.state.value.recoveryPending)
    }

    @Test fun queuedModeSurvivesAProcessFailureAndKeepsTheOriginalProxyCredentials() = useSession {
        val access = requireNotNull(controller.state.value.localProxy)
        val starting = process.captureRunningLaunch()
        controller.modes.switchMode(null, RunMode.FULL_VPN)
        assertSame(starting, process.captureRunningLaunch())
        val stale = requireNotNull(controller.modes.offerModeApply())
        launches.first().exit()
        ready(2)
        assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
        assertEquals(RunMode.FULL_VPN.name, store.load().mode)
        assertTrue(controller.state.value.localProxy == access)
        assertFalse(controller.modes.applyMode(stale))
        assertTrue(controller.modes.applyMode(checkNotNull(controller.modes.offerModeApply())))
        ready(3)
        assertEquals(RunMode.FULL_VPN, controller.liveSession.runningMode())
        assertNull(controller.state.value.localProxy)
        controller.modes.switchMode(null, RunMode.PROXY)
        launches.last().exit()
        withTimeout(12_000) { controller.state.first { it.recoveryPending } }
        assertEquals(3, launches.size)
        elapsedOffset.addAndGet(60_001)
        ready(4)
        assertEquals(RunMode.FULL_VPN, controller.liveSession.runningMode())
        assertNull(controller.state.value.localProxy)
        val proxy = checkNotNull(controller.modes.offerModeApply())
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        assertFalse(controller.modes.applyMode(proxy))
        assertEquals(4, launches.size)
    }

    @Test fun restartIsBoundToTheProfileAndCannotStealAnotherSession() = useSession {
        val first = process.captureRunningLaunch()
        val stale = choice("base", folder = true)
        assertTrue(stale.restart)
        controller.library.rename("b", "Другой выход")
        assertFalse(controller.choices.select(stale))
        assertSame(first, process.captureRunningLaunch())
        assertTrue(controller.choices.select(choice("bad")))
        withTimeout(12_000) { controller.state.first { !it.changingConnection && "Проверьте конфиг" in it.message } }
        assertEquals("a", store.load().selectedProfileId)
        assertSame(first, process.captureRunningLaunch())
        controller.modes.setMode(RunMode.FULL_VPN)
        assertTrue(controller.modes.applyMode(checkNotNull(controller.modes.offerModeApply())))
        ready(2)
        val entering = choice("base", folder = true)
        assertTrue(entering.restart)
        assertTrue(controller.choices.select(entering))
        ready(3)
        assertEquals("a", controller.liveSession.runningProfileId())
        assertEquals("base", store.load().selectedFolderId)
        assertNotNull(process.captureRunningLaunch())
        assertFalse(controller.choices.select(entering))
        controller.choices.setFolderConnection("base", false, policy.copy(boost = FolderBoost(enabled = false)))
        // The current launch has Boost selectors even when the saved toggle is now off.
        assertTrue(choice("a").restart)
        coroutineScope {
            val switching = async { controller.choices.quickSelect("a", false) }
            withTimeout(15_000) { controller.pathReading.first { it is PathReading.Waiting } }
            assertTrue(switching.isActive)
            val interval = controller.pathReading.value as PathReading.Waiting
            assertTrue(interval.seconds in 1..60)
            elapsedOffset.addAndGet(60_001)
            assertEquals(QuickResult.Connected, withTimeout(16_000) { switching.await() })
        }
        ready(4)
        assertNull(store.load().selectedFolderId)
        val plain = choice("base", folder = true)
        assertFalse(plain.restart)
        assertTrue(controller.choices.select(plain))
        assertEquals("base", store.load().selectedFolderId)
        assertEquals(4, launches.size)
    }

    @Test fun lateFolderCommandsCannotReplaceTheNextLaunchOrItsSavedPolicy() = useSession {
        assertTrue(controller.choices.select(choice("base", folder = true)))
        ready(2)
        val prior = saved
        val old = tunnel
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        controller.connect()
        ready(3)
        val launch = checkNotNull(process.captureRunningLaunch())
        val changed = policy.copy(boost = FolderBoost(enabled = false))
        assertFalse(controller.choices.applyFolderConnection("base", false, changed, prior, old))
        assertSame(launch, process.captureRunningLaunch())
        assertEquals(policy, saved.groups.single().connection)
        val live = saved
        assertTrue(controller.choices.setFolderConnection("base", true, changed, live))
        assertFalse(controller.choices.setFolderConnection("base", false, policy, live))
        assertFalse(controller.choices.applyFolderConnection("base", false, policy, live, tunnel))
        assertEquals(changed, store.load().groups.single().connection)
        assertEquals(3, launches.size)
        assertSame(launch, process.captureRunningLaunch())
    }

    @Test fun confirmedBoostApplyRestartsAProxyWithoutConfirmingAPendingVpnChange() = useSession {
        assertTrue(controller.choices.select(choice("base", folder = true)))
        ready(2)
        assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
        val old = checkNotNull(process.captureRunningLaunch())
        assertTrue(old.config.contains("boost-"))
        val credentials = checkNotNull(controller.state.value.localProxy)
        val disabled = policy.copy(boost = FolderBoost(enabled = false))
        assertTrue(controller.choices.applyFolderConnection("base", false, disabled))
        assertTrue("Boost was only saved", controller.state.value.changingConnection || launches.size >= 3)
        ready(3)
        val without = checkNotNull(process.captureRunningLaunch())
        assertFalse(without.config.contains("boost-"))
        val after = checkNotNull(controller.state.value.localProxy)
        assertTrue(
            "Boost must keep the active local proxy usable",
            credentials.username == after.username && credentials.password == after.password && credentials.port == after.port
        )
        assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
        controller.modes.setMode(RunMode.FULL_VPN)
        assertTrue(controller.choices.applyFolderConnection("base", false, policy))
        assertEquals(3, launches.size)
        assertSame(without, process.captureRunningLaunch())
        assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
        assertTrue(store.load().groups.single().connection.boost.enabled)
    }

    @Test fun liveRouteOwnerCannotDisappearThroughDragDeleteOrUndo() = useSession {
        val live = process.captureRunningLaunch()
        val original = store.load()
        assertFalse(controller.library.setGroup("a", null))
        assertEquals(original, store.load())
        controller.library.deleteGroup("base")
        assertEquals(original, store.load())
        assertNull(controller.library.undoOffer.value)
        assertTrue(controller.library.moveProfile("a", 1))
        assertEquals(listOf("b", "a"), store.load().profiles.filter { it.groupId == "base" }.map { it.id })
        controller.library.undo(requireNotNull(controller.library.undoOffer.value))
        // The first real write persists the legacy SYSTEM -> explicit DNS migration.
        assertEquals(original.withExplicitDns(), store.load())
        assertEquals(saved, store.load())
        assertSame(live, process.captureRunningLaunch())
        assertEquals(1, launches.size)
    }

    @Test fun aBoostSaveAndSelectionReviewsTheNewPolicyAndRejectsTheOldRevision() = useSession {
        val old = saved
        val updated = policy.copy(boost = policy.boost.copy(preferSameCountry = false))
        val selected = mutableListOf<WindowsSelection>()
        val scene = scene(690, 790) {
            val ui by controller.state.collectAsState()
            val live by process.state.collectAsState()
            val picker = confirmedProfileSelection(ui.saved, live, controller) { selected += it }
            InstrumentAuxKey({ check(picker.chooseBoost("base", true, updated)) }) { Text("Сохранить и выбрать папку") }
        }
        try {
            press(scene, "Сохранить и выбрать папку")
            assertEquals(updated, saved.groups.single().connection)
            assertTrue(saved.groups.single().autoSwap)
            shot(scene, "windows-boost-review-change-150")
            press(scene, "Отмена")
            assertNull(saved.selectedFolderId)
            assertTrue(selected.isEmpty())
            assertEquals(1, launches.size)
            assertNull(controller.choices.prepareBoostFolder(old, tunnel, "base", false, policy))
            assertEquals(updated, saved.groups.single().connection)
            press(scene, "Сохранить и выбрать папку")
            press(scene, "Сменить")
            val reviewed = selected.single()
            assertTrue(reviewed.restart)
            assertEquals(updated, reviewed.folder?.connection)
            assertTrue(controller.choices.select(reviewed))
            ready(2)
            assertEquals("base", saved.selectedFolderId)
            assertEquals("a", controller.liveSession.runningProfileId())
        } finally {
            scene.close()
        }
    }

    @Test fun failedHandoverRearmsTheChosenGuardBeforeRestoringTheVpn() = useSession {
        assertTrue(controller.settings.setCrashGuard(true))
        controller.modes.setMode(RunMode.FULL_VPN)
        assertTrue(controller.modes.applyMode(checkNotNull(controller.modes.offerModeApply())))
        ready(2)
        withTimeout(12_000) { guard.status.first { it == SimpleGuardStatus.Active } }
        assertEquals(listOf(false, true), guardedAtLaunch.toList())
        val source = checkNotNull(controller.expertOrigin())
        controller.reserveExpertMode(source)
        assertTrue(sessions.single().closed)
        assertEquals(SimpleGuardStatus.Off, guard.status.value)
        controller.releaseExpertMode(restorePrevious = true)
        ready(3)
        assertEquals(listOf(false, true, true), guardedAtLaunch.toList())
        withTimeout(12_000) { guard.status.first { it == SimpleGuardStatus.Active } }
        assertEquals(2, sessions.size)
        assertEquals(setOf(37L), sessions.last().tunLuids())
        controller.disconnect()
        assertTrue(sessions.all { it.closed })
    }

    @Test fun failedHandoverRestoresTheSameProtectedProxyWithoutItsOldPositiveReading() = useSession {
        val live = withTimeout(15_000) { controller.state.first { it.reachability == TunnelReachability.VERIFIED } }
        val access = checkNotNull(live.localProxy)
        val arrived = CountDownLatch(1)
        val letReadFinish = CountDownLatch(1)
        beforeRead.set {
            arrived.countDown()
            check(letReadFinish.await(15, TimeUnit.SECONDS))
        }
        try {
            assertTrue(arrived.await(10, TimeUnit.SECONDS))
            controller.reserveExpertMode(checkNotNull(controller.expertOrigin()))
            assertNull(controller.state.value.localProxy)
            controller.releaseExpertMode(restorePrevious = true)
            ready(2)
            val ui = controller.state.value
            assertEquals(TunnelReachability.UNCHECKED, ui.reachability)
            assertEquals(VpnStatus.CHECKING, ui.vpnStatus(tunnel))
            assertNull(ui.tunnelLatencyMs)
            assertEquals(access, ui.localProxy)
            assertTrue(sessions.isEmpty())
            manual.set { TunnelHealthResult(latencyMs = 81) }
        } finally {
            letReadFinish.countDown()
        }
        withTimeout(15_000) { controller.state.first { it.tunnelLatencyMs == 81L } }
        assertEquals(TunnelReachability.VERIFIED, controller.state.value.reachability)
        assertEquals(access, controller.state.value.localProxy)
    }
}
