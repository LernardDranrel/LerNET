package app.lernet.desktop

import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.lernet.engine.RunMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class WindowsWorkspaceConsentTest : WindowsConsentFixture() {
    @Test fun changingTheDefaultDoesNotRelabelOrRestartAProxyWhileUsingTheConsole() = useSession {
        val original = process.captureRunningLaunch()
        controller.modes.switchMode(null, RunMode.FULL_VPN)
        val view = workspace(710, 900) {
            val ui by controller.state.collectAsState()
            val live by process.state.collectAsState()
            ProfileHome(
                controller,
                HomeConnection(
                    ui.saved,
                    tunnel = live,
                    vpn = ui.vpnStatus(live),
                    probes = ui.probes,
                    tunnelLatencyMs = ui.tunnelLatencyMs,
                    trace = TraceSnapshot(),
                    runningProfileId = controller.liveSession.runningProfileId(),
                ),
                evidence = HomeEvidence(
                    localProxy = ui.localProxy,
                    tried = ui.tried,
                    diagnostics = CoreDiagnostics(),
                ),
                navigation = HomeCommands(onOpenRules = {}),
                library = HomeLibraryActions(onImport = {}, reducedMotion = true),
            )
        }
        try {
            fun labels(node: SemanticsNode): List<String> =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::labels)
            assertTrue("Интернет через прокси" in labels(tagged(view, "home_link_card")))
            tagged(view, "home_mode_pending")
            toggle(view, "home_apply_mode")
            shot(view, "windows-home-mode-confirm")
            press(view, "Отмена")
            assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
            assertSame(original, process.captureRunningLaunch())
            assertEquals(1, launches.size)
        } finally {
            view.close()
        }
    }

    @Test fun aSavedRouteIsOfferedOnlyWhileTheOriginalConnectionCanActuallyRestart() = useSession {
        val original = process.captureRunningLaunch()
        val owner = "grp_base"
        val draft = controller.routes.get(owner)
        val first = StoredRule(
            "block", owner, sortIndex = 0, title = "Тестовый домен",
            domains = listOf("private.example"), action = "BLOCK"
        )
        val rules = listOf(first, StoredRule("other", owner, sortIndex = 1))
        controller.routes.keep(owner, draft.copy(rules = rules))
        val view = workspace(430, 788) {
            val ui by controller.state.collectAsState()
            DesktopRoutes(ui.saved, controller, owner)
        }
        try {
            toggle(view, "branch-workspace-menu")
            press(view, "Масштаб и положение")
            tagged(view, "pcb-locate")
            shot(view, "windows-routes-compact-tools")
            toggle(view, "branch-map-zoom-in")
            toggle(view, "routes_save")
            tagged(view, "routes_apply_now")
            assertEquals("Тестовый домен", store.load().rules.first { it.id == first.id }.title)
            assertFalse(controller.routes.get(owner).dirty)
            shot(view, "windows-routes-live-offer")
            network.set("")
            elapsedOffset.addAndGet(4_000)
            withTimeout(12_000) { controller.state.first { it.waitingForNetwork } }
            assertNull(findTag(view, "routes_apply_now"))
            shot(view, "windows-routes-offline-saved")
            toggle(view, "routes_apply_close")
            assertSame(original, process.captureRunningLaunch())
            assertEquals(1, launches.size)
            assertEquals(rules.map { it.id }, store.load().rules.map { it.id })
        } finally {
            view.close()
        }
    }

    @Test fun onePressChecksExactlyTheFilteredShelfWithoutSelectingAResult() = useSession {
        val shelf = DesktopShelfView()
        val view = workspace(440, 766) {
            val ui by controller.state.collectAsState()
            ConfigList(
                DesktopShelfSource(ui.saved, tunnel = tunnel, probes = ui.probes),
                controller,
                commands = ShelfCommands(
                    onImport = {},
                    onGroupRoutes = {},
                    onExportGroup = {},
                    onSelect = { error("Unexpected selection") },
                ),
                interaction = ShelfInteraction(compact = true),
                shelfView = shelf,
            ) {}
        }
        try {
            fun label() = tagged(view, "library_probe").config[SemanticsProperties.ContentDescription].single()
            assertEquals("Проверить все конфиги", label())
            shelf.search = "Пустая кассета"
            withTimeout(4_000) {
                while (tagged(view, "library_probe").config.contains(SemanticsProperties.Disabled)) delay(10)
            }
            assertEquals("Проверить найденные конфиги", label())
            shot(view, "windows-library-check-filtered")
            toggle(view, "library_probe")
            val result = withTimeout(5_000) {
                controller.state.first { it.probes["bad"]?.checking == false }
            }
            assertEquals(setOf("bad"), result.probes.keys)
            assertFalse(result.probes.getValue("bad").noResponse)
            assertEquals("a", controller.liveSession.runningProfileId())
            assertEquals(1, launches.size)
            shelf.search = "полное несовпадение"
            assertTrue(tagged(view, "library_probe").config.contains(SemanticsProperties.Disabled))
        } finally {
            view.close()
        }
    }
}
