package app.lernet.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.config.net.AppTraffic
import app.lernet.config.policy.PolicyMigration
import app.lernet.config.transfer.TransferCodec
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.RunMode
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.UnavailableFallback
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class WindowsExpertConsentTest : WindowsConsentFixture() {
    @Test fun closingTheProxyRetiresItsListenerBeforeAnExpertSessionStarts() {
        lateinit var previous: AppTraffic.Binding
        lateinit var closed: DesktopController
        useSession {
            withTimeout(10_000) {
                while (AppTraffic.route !is AppTraffic.Route.Through) delay(10)
            }
            previous = AppTraffic.bind()
            closed = controller
        }
        assertFalse(previous.current)
        assertSame(AppTraffic.Route.Direct, AppTraffic.route)
        val next = AppTraffic.Handover()
        try {
            next.begin()
            next.ready()
            val active = AppTraffic.bind()
            assertTrue(active.route is AppTraffic.Route.Policy)
            closed.close()
            assertTrue(active.current)
        } finally {
            next.finish()
        }
    }

    @Test fun delayedExpertStartCannotStopEvenTheSameVpnAfterAReconnect() = useSession {
        controller.state.value.saved.let { saved ->
            controller.library.delete(DesktopProfileRemoval(saved.profiles.single { it.id == "bad" }, saved))
        }
        controller.modes.setMode(RunMode.FULL_VPN)
        assertTrue(controller.modes.applyMode(checkNotNull(controller.modes.offerModeApply())))
        ready(2)
        val state = ExpertUiState(NetworkPolicy())
        val gate = DesktopExpertStartGate(Mutex())
        fun request() = requireNotNull(
            WindowsExpertRequest.capture(
                controller.expertOrigin(saved, tunnel), gate.snapshot(), state
            )
        )
        val offer = request()
        val before = PolicyMigration.migrate(TransferCodec.decode(DesktopTransfer.export(saved)))
        assertEquals(before.legacy, TransferCodec.decode(DesktopTransfer.export(offer.source.saved)))
        assertEquals("a", offer.keepProfile)
        assertEquals("Основной", offer.profileName)
        assertNull(WindowsExpertRequest.capture(offer.source, gate.snapshot(), state.copy(templateChoices = emptyList())))
        assertFalse(request().consume(state.copy(draft = state.saved.copy(revision = 2)), controller.expertOrigin(), gate))
        assertFalse(request().consume(state.copy(selectedTemplateId = "new"), controller.expertOrigin(), gate))
        assertFalse(request().apply { cancel() }.consume(state, controller.expertOrigin(), gate))
        val decision = request()
        assertTrue(decision.consume(state, controller.expertOrigin(), gate))
        assertFalse(decision.consume(state, controller.expertOrigin(), gate))
        gate.requestStop()
        assertNull(gate.requestIfCurrent(decision.epoch))
        assertFalse(offer.consume(state, controller.expertOrigin(), gate))

        val stale = request()
        controller.library.rename("b", "Резерв два")
        assertNull(controller.expertOrigin(stale.source.saved, tunnel))
        assertFalse(stale.consume(state, controller.expertOrigin(), gate))
        assertTrue(runCatching { controller.reserveExpertMode(stale.source) }.isFailure)
        assertSame(offer.source.launched, process.captureRunningLaunch())
        val pending = request()
        assertTrue(pending.consume(state, controller.expertOrigin(), gate))
        val ticket = requireNotNull(gate.requestIfCurrent(pending.epoch))
        val admission = WindowsExpertAdmission(controller, pending.source) { gate.isCurrent(ticket) }
        assertTrue(admission.allowed())
        controller.disconnect()
        withTimeout(12_000) { process.state.first { it.status == TunnelStatus.STOPPED } }
        controller.connect()
        ready(3)
        val running = requireNotNull(process.captureRunningLaunch())
        assertFalse(admission.allowed())
        assertTrue(runCatching { admission.reserve() }.isFailure)
        assertSame(running, process.captureRunningLaunch())
        assertEquals("a", controller.liveSession.runningProfileId())

        val current = request()
        val live = WindowsExpertAdmission(controller, current.source) { gate.isCurrent(ticket) }
        live.reserve()
        assertTrue(live.allowed())
        assertNull(controller.expertOrigin())
        assertNull(process.captureRunningLaunch())
        controller.releaseExpertMode(restorePrevious = true)
        ready(4)
        assertFalse(live.allowed())
        assertNotSame(running, process.captureRunningLaunch())
        assertEquals("a", controller.liveSession.connectedVpnProfileId())
    }

    @Test fun expertPreflightShowsThePathBeingConfirmedAndSeparatesElevationFromHandover() = useSession {
        controller.modes.setMode(RunMode.FULL_VPN)
        assertTrue(controller.modes.applyMode(checkNotNull(controller.modes.offerModeApply())))
        ready(2)
        val state = ExpertUiState(NetworkPolicy())
        val origin = requireNotNull(controller.expertOrigin(saved, tunnel))
        val request = requireNotNull(WindowsExpertRequest.capture(origin, 0, state))
        assertEquals("a", request.keepProfile)
        val alternative = state.saved.copy(
            device = state.saved.device.copy(
                defaultTarget = PolicyTarget.Folder("base", fallback = UnavailableFallback.DIRECT)
            )
        )
        val folder = requireNotNull(WindowsExpertRequest.capture(origin, 0, ExpertUiState(alternative)))
        assertNull(folder.keepProfile)
        assertTrue(folder.defaultPath().contains("База"))
        assertTrue(folder.defaultPath().contains("прямой доступ"))
        val results = mutableListOf<Boolean>()
        var cancelled = 0
        var reading by mutableStateOf<ExpertPreflightResult?>(null)
        var admin by mutableStateOf(true)
        var current by mutableStateOf(true)
        val scene = scene(660, 650) {
            WindowsExpertStartDialog(request, reading, admin, current, dismiss = { cancelled++ }) { results.add(it) }
        }
        try {
            shot(scene, "windows-expert-preflight-reading-150")
            assertNotNull(tagged(scene, "expert_start_go").config.getOrNull(SemanticsProperties.Disabled))
            reading = WindowsExpertPreflight.unavailable("Нет данных об адаптерах.")
            shot(scene, "windows-expert-preflight-vpn-150")
            press(scene, "Сохранить VPN и включить")
            toggle(scene, "expert_start_keep")
            shot(scene, "windows-expert-preflight-direct-150")
            press(scene, "Включить")
            admin = false
            reading = ExpertPreflightResult(1L, "", listOf("Ethernet • IPv4"), emptyList(), true)
            shot(scene, "windows-expert-preflight-uac-150")
            assertNull(findTag(scene, "expert_start_keep"))
            toggle(scene, "expert_start_details")
            shot(scene, "windows-expert-preflight-uac-details-150")
            press(scene, "Запросить права")
            assertEquals(listOf(true, false, false), results)
            current = false
            shot(scene, "windows-expert-preflight-stale-150")
            assertNotNull(tagged(scene, "expert_start_go").config.getOrNull(SemanticsProperties.Disabled))
            press(scene, "Закрыть")
            assertEquals(1, cancelled)
            assertSame(origin.launched, process.captureRunningLaunch())
        } finally {
            scene.close()
        }
    }
}
