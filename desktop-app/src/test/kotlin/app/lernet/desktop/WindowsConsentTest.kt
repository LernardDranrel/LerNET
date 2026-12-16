package app.lernet.desktop

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.semantics.SemanticsProperties
import app.lernet.engine.RunMode
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.QuickSwitch
import app.lernet.ui.controls.InstrumentAuxKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class WindowsConsentTest : WindowsConsentFixture() {
    @Test fun aVpnPowerCommandCannotStartAProxyWhenElevationWasDeclined() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = false
        try {
            val f = Fixture()
            f.controller.use { controller ->
                controller.modes.switchMode(null, RunMode.FULL_VPN)
                assertEquals("FULL_VPN", f.saved.mode)
                controller.connect()
                withTimeout(12_000) { controller.state.first { !it.busy } }
                assertEquals(TunnelStatus.STOPPED, f.tunnel.status)
                assertEquals(0, f.launches.size)
                assertNull(controller.state.value.localProxy)
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun theTrayAndPowerButtonOfferRightsOrOneProxySessionWithoutChangingVpnPreferences() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = false
        try {
            val f = Fixture()
            f.controller.use { controller ->
                var elevations = 0
                controller.modes.switchMode(null, RunMode.FULL_VPN)
                fun offer(): WindowsSelection {
                    controller.connect()
                    return checkNotNull(controller.startRequest.value)
                }
                val dialog: @Composable ColumnScope.() -> Unit = {
                    val pending by controller.startRequest.collectAsState()
                    pending?.let { WindowsStartReview(it, controller) { elevations++ } }
                }
                val view = scene(632, 740, dialog)
                try {
                    val declined = offer()
                    shot(view, "windows-proxy-choice-150")
                    press(view, "Отмена")
                    val requested = offer()
                    controller.confirmStart(declined)
                    assertSame(requested, controller.startRequest.value)
                    press(view, "Запросить права")
                    assertNull(controller.startRequest.value)
                    assertEquals(1, elevations)
                    assertFalse(controller.approveElevation(requested))
                    val changed = offer()
                    controller.choices.select("b")
                    controller.confirmStart(changed)
                    assertNull(controller.startRequest.value)
                    assertEquals("b", f.saved.selectedProfileId)
                    assertTrue(f.launches.isEmpty())

                    val prompt = offer()
                    val short = scene(414, 368, dialog)
                    try {
                        shot(short, "windows-proxy-choice-short-150")
                        val key = tagged(short, "one_session_proxy")
                        assertTrue(key.boundsInWindow.height >= key.size.height - 1f)
                        assertTrue(key.boundsInWindow.bottom < 368f)
                    } finally {
                        short.close()
                    }
                    press(view, "Включить прокси")
                    controller.confirmStart(prompt)
                    f.ready(1)
                    assertNotNull(controller.state.value.localProxy)
                    assertEquals("b", controller.liveSession.runningProfileId())
                    assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
                    assertEquals("FULL_VPN", f.store.load().mode)
                    assertEquals(1, elevations)
                } finally {
                    view.close()
                }
            }
            val markers = DesktopSessionMarks(f.dir)
            assertFalse(markers.resumeWanted)
            assertFalse(markers.expertResumeWanted)
            assertFalse(markers.previousSessionCrashed)
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun aFolderPowerCommandMustExposeAProxyOverrideBeforeChangingTheMember() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = true
        try {
            val f = Fixture(mixedFolder = true)
            f.controller.use { controller ->
                val view = scene(587, 562) {
                    val pending by controller.startRequest.collectAsState()
                    pending?.let { WindowsStartReview(it, controller) { error("Unnecessary UAC") } }
                }
                try {
                    controller.connect()
                    val first = checkNotNull(controller.startRequest.value)
                    assertFalse(first.needsElevation)
                    assertEquals("a", first.profile.id)
                    assertEquals("b", f.saved.selectedProfileId)
                    assertTrue(f.launches.isEmpty())
                    shot(view, "windows-proxy-folder-150")
                    press(view, "Отмена")
                    assertEquals("b", f.store.load().selectedProfileId)
                    controller.connect()
                    controller.confirmStart(first)
                    assertTrue(f.launches.isEmpty())
                    press(view, "Включить прокси")
                    f.ready(1)
                    assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
                    assertEquals("a", controller.liveSession.runningProfileId())
                    assertEquals("base", f.store.load().selectedFolderId)
                    controller.disconnect()
                } finally {
                    view.close()
                }
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun aQuickSourceCannotQuietlyTurnADeviceVpnIntoAnAppProxy() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = true
        try {
            val f = Fixture(mixedFolder = true)
            f.controller.use { controller ->
                controller.choices.select("b")
                controller.connect()
                f.ready(1)
                val original = checkNotNull(f.process.captureRunningLaunch())
                assertEquals(RunMode.FULL_VPN, controller.liveSession.runningMode())
                val result = withTimeout(25_000) { controller.choices.quickSelect("a", false) }
                assertSame(original, f.process.captureRunningLaunch())
                assertEquals("b", f.store.load().selectedProfileId)
                assertEquals(1, f.launches.size)
                assertTrue(result is QuickResult.Refused)
                controller.disconnect()
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun quickPanelExplainsTheActualTrafficChangeAndRechecksTheSourceOnAccept() = runBlocking {
        val prior = WindowsElevation.overrideForTests
        WindowsElevation.overrideForTests = true
        try {
            val f = Fixture(mixedFolder = true)
            val picker = QuickSwitch(this)
            f.controller.use { controller ->
                controller.choices.select("b")
                controller.connect()
                f.ready(1)
                val original = checkNotNull(f.process.captureRunningLaunch())
                val view = workspace(390, 530) {
                    val ui by controller.state.collectAsState()
                    DesktopQuickPanel(
                        ui,
                        controller,
                        DesktopQuickReading("Подключено", expert = false, link = EdgeLink.HEALTHY),
                        picker,
                        {},
                        {},
                    )
                }
                try {
                    suspend fun choose() {
                        toggle(view, "quick_search_open")
                        toggle(view, "quick_profile_a")
                        withTimeout(12_000) { while (findTag(view, "quick_mode_change") == null) delay(25) }
                        assertTrue(picker.feedback.value?.pending == true)
                        assertSame(original, f.process.captureRunningLaunch())
                        assertEquals("b", f.store.load().selectedProfileId)
                    }
                    suspend fun result() = withTimeout(25_000) {
                        picker.feedback.mapNotNull { it?.result }.first()
                    }
                    choose()
                    shot(view, "windows-quick-proxy-150")
                    press(view, "Отмена")
                    assertEquals(QuickResult.Cancelled, result())
                    assertSame(original, f.process.captureRunningLaunch())
                    choose()
                    controller.modes.switchMode(null, RunMode.PROXY)
                    press(view, "Включить прокси")
                    assertTrue(result() is QuickResult.Refused)
                    assertSame(original, f.process.captureRunningLaunch())
                    assertEquals(1, f.launches.size)
                    controller.modes.switchMode(null, RunMode.FULL_VPN)
                    choose()
                    press(view, "Включить прокси")
                    assertEquals(QuickResult.Connected, result())
                    f.ready(2)
                    assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
                    assertEquals("a", f.store.load().selectedProfileId)
                } finally {
                    view.close()
                    controller.disconnect()
                }
            }
        } finally {
            WindowsElevation.overrideForTests = prior
        }
    }

    @Test fun pendingElevationAndCancellationDoNotStopOrDetachTheCurrentMonitor() = useSession(elevated = false) {
        val active = process.captureRunningLaunch()
        val access = requireNotNull(controller.state.value.localProxy)
        var requests = 0
        val scene = scene(520, 800) {
            val ui by controller.state.collectAsState()
            SettingsRunMode(ui.saved, controller, { requests++ }, ui.localProxy, locked = false)
        }
        try {
            draw(scene)
            press(scene, "Полный VPN")
            assertEquals("FULL_VPN", saved.mode)
            assertEquals(0, requests)
            shot(scene, "windows-mode-permission-150")
            press(scene, "Запросить права")
            shot(scene, "windows-mode-elevation-150")
            press(scene, "Отмена")
            assertEquals(0, requests)
            press(scene, "Запросить права")
            press(scene, "Запросить")
            assertEquals(1, requests)
            assertEquals("FULL_VPN", store.load().mode)
            assertSame(active, process.captureRunningLaunch())
            assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
            assertTrue(access == controller.state.value.localProxy)
            assertNull(controller.modes.offerModeApply())
            val before = readings.get()
            withTimeout(10_000) { while (readings.get() <= before) delay(50) }
            press(scene, "Прокси")
            assertEquals("PROXY", store.load().mode)
            assertEquals(1, launches.size)
        } finally {
            scene.close()
        }
    }

    @Test fun anOldQuickRowCannotSwitchAfterTheCassetteHasChanged() = useSession {
        val origin = saved
        controller.library.rename("b", "Другой")
        val declined = controller.choices.quickSelect("b", false, shown = origin)
        assertTrue(declined is QuickResult.Refused)
        assertEquals(1, launches.size)
        assertEquals("a", controller.liveSession.runningProfileId())
    }

    @Test fun changingTheSourceShowsBothCassettesAndRetiresTheOldAnswer() = useSession {
        val selected = mutableListOf<WindowsSelection>()
        val name = "Запасной маршрут для рабочих встреч на другом берегу"
        controller.library.rename("b", name)
        controller.modes.switchMode(null, RunMode.FULL_VPN)
        for (scale in listOf(100, 125)) {
            val view = scene(702, 560, scale) {
                val ui by controller.state.collectAsState()
                val live by process.state.collectAsState()
                val activate = confirmedProfileSelection(ui.saved, live, controller) { selected += it }
                InstrumentAuxKey({ activate("b", false) }) { Text("Выбрать резерв") }
            }
            try {
                press(view, "Выбрать резерв")
                fun visible(tag: String) = tagged(view, tag).config[SemanticsProperties.Text].map { it.text }
                assertTrue(visible("source_before").containsAll(listOf("Прокси", "Основной")))
                assertTrue(visible("source_after").containsAll(listOf("VPN", name)))
                shot(view, "windows-source-cassettes-$scale")
                val old = buttonAction(view, "Сменить")
                controller.library.rename("b", "Обновлённый резерв")
                if (scale == 100) old()
                draw(view)
                assertTrue(selected.isEmpty())
                tagged(view, "source_change_expired")
                shot(view, "windows-source-expired-$scale")
                press(view, "Закрыть")
                press(view, "Выбрать резерв")
                old()
                assertTrue(selected.isEmpty())
                press(view, "Сменить")
                assertEquals("Обновлённый резерв", selected.single().profile.name)
                selected.clear()
                assertEquals("a", controller.liveSession.runningProfileId())
                assertEquals(1, launches.size)
                controller.library.rename("b", name)
            } finally {
                view.close()
            }
        }
    }

    @Test fun modeAndSourceDialogsCarryTheApprovedMemberThroughRealDesktopButtons() = useSession {
        controller.modes.switchMode(null, RunMode.FULL_VPN)
        val selected = mutableListOf<WindowsSelection>()
        val scene = scene(690, 790) {
            val ui by controller.state.collectAsState()
            val live by process.state.collectAsState()
            val activate = confirmedProfileSelection(ui.saved, live, controller) { selected += it }
            InstrumentAuxKey({ activate("base", true) }) { Text("Выбрать папку") }
            InstrumentAuxKey({ activate("b", false) }) { Text("Выбрать резерв") }
            val request = controller.modes.offerModeApply()
            if (request != null) PendingModeChange(controller, request.source.mode, request)
        }
        try {
            shot(scene, "windows-mode-pending-150")
            press(scene, "Выбрать папку")
            shot(scene, "windows-boost-source-change-150")
            press(scene, "Отмена")
            assertTrue(selected.isEmpty())
            press(scene, "Выбрать резерв")
            press(scene, "Сменить")
            assertEquals("b", selected.single().profile.id)
            assertNull(selected.single().folder)
            press(scene, "Применить сейчас")
            shot(scene, "windows-mode-confirm-150")
            press(scene, "Отмена")
            assertEquals(RunMode.PROXY, controller.liveSession.runningMode())
            press(scene, "Применить сейчас")
            press(scene, "Включить")
            ready(2)
            assertEquals(RunMode.FULL_VPN, controller.liveSession.runningMode())
            assertFalse(controller.choices.select(selected.single()))
            assertEquals("a", controller.liveSession.runningProfileId())
        } finally {
            scene.close()
        }
    }
}
