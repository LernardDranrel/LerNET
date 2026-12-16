package app.lernet.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.DesktopExpertChrome
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.LeverReading
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NetworkLever
import app.lernet.ui.controls.NetworkLeverLamp
import app.lernet.ui.controls.PowerReading
import app.lernet.ui.controls.RoutePresentation
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class LightGuideRenderTest : LightGuideFixture() {
    @Test
    fun receiverBankLatchesOneKeyAndReleasesItsNeighbourWithoutMovingTheSockets() {
        val keys = listOf("Пульт", "Маршруты", "Выходы", "Проверка", "События")
        val selected = mutableStateOf(keys.first())
        val commands = mutableListOf<String>()
        val panel = scene(560, 84) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                InstrumentTabs(keys, selected.value, { it }, {
                    commands += it
                    selected.value = it
                })
            }
        }
        val output = File("build/light-guide-preview/radio-motion").apply { mkdirs() }
        fun frame(ms: Int) = panel.render(ms * 1_000_000L).use { image ->
            requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
        }
        try {
            frame(0)
            val sockets = keys.map { tag(panel, it).boundsInRoot }
            val resting = frame(40)
            output.resolve("00.png").writeBytes(resting)
            tag(panel, "Маршруты").config[SemanticsActions.OnClick].action!!.invoke()
            val travel = (0..10).map { i ->
                val bytes = frame(50 + i * 20)
                output.resolve("${(i + 1).toString().padStart(2,'0')}.png").writeBytes(bytes)
                bytes.contentHashCode()
            }
            assertThat(travel.distinct().size).isAtLeast(4)
            assertThat(keys.filter { tag(panel, it).config[SemanticsProperties.Selected] }).containsExactly("Маршруты")
            assertThat(keys.map { tag(panel, it).boundsInRoot }).isEqualTo(sockets)
            tag(panel, "Маршруты").config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(commands).containsExactly("Маршруты")
            assertThat(RoutePresentation.restore("CANVAS")).isEqualTo(RoutePresentation.MAP)
        } finally {
            panel.close()
        }
    }

    @Test
    fun powerKeepsItsBoundsAndStatusColours() {
        val state = mutableStateOf(VpnStatus.OFF)
        var commands = 0
        val scene = scene(340, 310) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                DemoPower(state.value, compact = true, onClick = { commands++ })
            }
        }
        try {
            scene.render(0).close()
            val bounds = node(scene, "Круглая кнопка VPN").boundsInRoot
            for ((index, status) in listOf(
                VpnStatus.OFF, VpnStatus.STARTING, VpnStatus.CHECKING,
                VpnStatus.ONLINE, VpnStatus.NO_REPLY, VpnStatus.STOPPING, VpnStatus.STOP_FAILED,
            ).withIndex()) {
                state.value = status
                val image = bitmap(capture(scene, index * 1_000L))
                val control = node(scene, "Круглая кнопка VPN")
                assertThat(control.boundsInRoot).isEqualTo(bounds)
                assertThat(control.config.getOrNull(SemanticsProperties.StateDescription)).isEqualTo(status.text)
                assertThat(control.config.getOrNull(SemanticsProperties.Disabled) != null)
                    .isEqualTo(status.action == VpnAction.WAIT)
                assertThat(containsColor(image, control.boundsInRoot, vpnColor(status.tone))).isTrue()
            }
            assertThat(commands).isEqualTo(0)
            node(scene, "Круглая кнопка VPN").config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(commands).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun draggingGripDoesNotChangeTheAcknowledgedLamp() {
        val requests = mutableListOf<Boolean>()
        val focus = FocusRequester()
        val scene = scene(290, 280) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                NetworkLever(
                    checked = true,
                    onCheckedChange = requests::add,
                    reading = LeverReading(
                        accessibleName = "Постоянный туннель",
                        stateLabel = "ДЕРЖИМ",
                        lamp = NetworkLeverLamp.ERROR,
                        lampDescription = "Нет ответа",
                    ),
                    reducedMotion = true,
                    modifier = Modifier.focusRequester(focus),
                )
            }
        }
        try {
            val before = bitmap(capture(scene, 0))
            val control = node(scene, "Постоянный туннель")
            val bounds = control.boundsInRoot
            assertThat(control.config.getOrNull(SemanticsProperties.ToggleableState)).isEqualTo(ToggleableState.On)
            val lampX = (bounds.center.x + 32.1f).toInt()
            val lampY = (bounds.top + 33f).toInt()
            val litPixel = Color(before.getRGB(lampX, lampY))
            assertThat(litPixel.red - litPixel.green).isAtLeast(.12f)
            val start = Offset(bounds.center.x, bounds.top + 44f)
            var time = 860L
            fun pointer(type: PointerEventType, point: Offset, down: Boolean = false) {
                time += 17
                scene.sendPointerEvent(type, point, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = down))
                scene.render(time * 1_000_000L).close()
            }
            pointer(PointerEventType.Move, start)
            pointer(PointerEventType.Press, start, true)
            for (shift in 4..22 step 2) pointer(PointerEventType.Move, start + Offset(0f, shift.toFloat()), true)
            val middle = bitmap(capture(scene, time))
            assertThat(middle.getRGB(lampX, lampY)).isEqualTo(before.getRGB(lampX, lampY))
            assertThat(
                (32..95).any { dy ->
                    val y = bounds.top.toInt() + dy
                    middle.getRGB(bounds.center.x.toInt(), y) != before.getRGB(bounds.center.x.toInt(), y)
                }
            ).isTrue()
            assertThat(requests).isEmpty()
            time += 720
            pointer(PointerEventType.Release, start + Offset(0f, 22f))
            assertThat(requests).isEmpty()
            pointer(PointerEventType.Move, start)
            pointer(PointerEventType.Press, start, true)
            for (shift in 4..55 step 3) pointer(PointerEventType.Move, start + Offset(0f, shift.toFloat()), true)
            pointer(PointerEventType.Release, start + Offset(0f, 55f))
            assertThat(requests).containsExactly(false)
            assertThat(node(scene, "Постоянный туннель").config.getOrNull(SemanticsProperties.ToggleableState))
                .isEqualTo(ToggleableState.On)
            focus.requestFocus()
            scene.sendKeyEvent(KeyEvent(key = Key.DirectionDown, type = KeyEventType.KeyDown))
            assertThat(requests).containsExactly(false)
            scene.sendKeyEvent(KeyEvent(key = Key.DirectionDown, type = KeyEventType.KeyUp))
            assertThat(requests).containsExactly(false, false)
        } finally {
            scene.close()
        }
    }

    @Test
    fun modeStaysCentredAndUnverifiedExpertHealthDoesNotTurnTheHeaderGreen() {
        val mode = mutableStateOf(false)
        val state = ExpertUiState(saved = NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true)
        val header = workspaceStatus(state, TunnelSnapshot(TunnelStatus.STOPPED), DesktopUiState(StoredState()))
        assertThat(header.tone).isEqualTo(StatusTone.HOLD)
        assertThat(header.text).contains("проверяем")
        val scene = scene(860, 100) {
            DesktopModeTabs(mode.value, { mode.value = it }, header, reducedMotion = true, showBrand = true)
        }
        try {
            scene.render(0).close()
            val segment = node(scene, "Режим работы").boundsInRoot
            assertThat(segment.center.x).isWithin(.6f).of(430f)
            val expert = nodes(scene).first {
                it.config.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == "Эксперт" } == true &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null
            }
            expert.config[SemanticsActions.OnClick].action!!.invoke()
            scene.render(500_000_000).close()
            assertThat(mode.value).isTrue()
            assertThat(node(scene, "Режим работы").boundsInRoot).isEqualTo(segment)
        } finally {
            scene.close()
        }
    }

    @Test
    fun headerShowsEitherTheWholeStatusOrAFocusableNamedLamp() {
        val caption = "Отключено"
        // The 670-pixel desktop window leaves 656 logical pixels inside its native frame.
        for ((width, scale) in listOf(656 to 150, 760 to 100)) {
            var clicks = 0
            val header = scene(width, 120) {
                InstrumentAppearance(scale, true) {
                    CompositionLocalProvider(LocalDesktopHeaderActions provides DesktopHeaderActions({}, {}, {})) {
                        DesktopModeTabs(false, {}, WorkspaceStatus(caption), true, { clicks++ }, showBrand = true)
                    }
                }
            }
            try {
                header.render(0).close()
                val lamp = tag(header, "workspace_status")
                val text = lamp.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                assertThat(lamp.config[SemanticsProperties.ContentDescription]).containsExactly(caption)
                assertThat(lamp.boundsInRoot.right).isAtMost(tag(header, "inspector_toggle").boundsInRoot.left)
                if (scale == 150) {
                    assertThat(text).isEmpty()
                    assertThat(lamp.boundsInRoot.width).isWithin(1f).of(32f)
                    lamp.config[SemanticsActions.RequestFocus].action!!.invoke()
                    header.render(50_000_000L).close()
                    assertThat(tag(header, "workspace_status").config[SemanticsProperties.Focused]).isTrue()
                    assertThat(
                        nodes(header).any {
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { value -> value.text == caption }
                        }
                    ).isTrue()
                } else {
                    assertThat(text).containsExactly(caption)
                }
                tag(header, "workspace_status").config[SemanticsActions.OnClick].action!!.invoke()
                assertThat(clicks).isEqualTo(1)
            } finally {
                header.close()
            }
        }
    }

    @Test
    fun renderTheNativeControlsAtDesktopAndCompactSizes() {
        val statuses = listOf(VpnStatus.OFF, VpnStatus.CHECKING, VpnStatus.ONLINE, VpnStatus.NO_REPLY)
        val windows = scene(1000, 545) {
            Column(Modifier.fillMaxSize()) {
                DesktopModeTabs(false, {}, reducedMotion = true, showBrand = true)
                Row(Modifier.fillMaxSize().padding(25.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    statuses.forEach { status ->
                        Surface(
                            modifier = Modifier.weight(1f),
                            color = LightGuide.panel,
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(15.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                DemoPower(status)
                                Text(status.text, color = vpnColor(status.tone), style = MaterialTheme.typography.titleMedium)
                                DemoLever(status)
                            }
                        }
                    }
                }
            }
        }
        val compact = scene(400, 460) {
            Column(
                Modifier.fillMaxSize().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Рабочий профиль", style = MaterialTheme.typography.titleLarge)
                DemoPower(VpnStatus.ONLINE, compact = true)
                Text("Подключено", color = LightGuide.success, style = MaterialTheme.typography.titleMedium)
                DemoLever(VpnStatus.NO_REPLY)
                Text("Туннель держим", color = LightGuide.hold, style = MaterialTheme.typography.titleMedium)
            }
        }
        val expert = expertScene()
        try {
            val output = File("build/light-guide-preview").apply { mkdirs() }
            output.resolve("windows-controls.png").writeBytes(capture(windows, 0))
            recordFrame("windows-controls.png", windows)
            output.resolve("compact-controls.png").writeBytes(capture(compact, 0))
            recordFrame("compact-controls.png", compact)
            output.resolve("windows-expert.png").writeBytes(capture(expert, 0))
            recordFrame("windows-expert.png", expert)
        } finally {
            windows.close()
            compact.close()
            expert.close()
        }
    }

    private fun expertScene(): ImageComposeScene {
        val expertise = ExpertUiState(
            saved = NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = ExpertTunnelHealth.ERROR, appliedRevision = 0, reducedMotion = true,
            networkReason = "Сервер доступен, прикладная проверка не получила ответа.",
        )
        return scene(1180, 650) {
            Column(Modifier.fillMaxSize()) {
                DesktopModeTabs(
                    true, {}, workspaceStatus(expertise, TunnelSnapshot(), DesktopUiState(StoredState())),
                    reducedMotion = true, showBrand = true,
                )
                Box(Modifier.weight(1f)) {
                    DesktopExpert(
                        expertise,
                        onIntent = {},
                        chrome = DesktopExpertChrome(showSidebarBrand = false),
                    )
                }
            }
        }
    }
}

@Composable
private fun DemoPower(status: VpnStatus, compact: Boolean = false, onClick: () -> Unit = {}) {
    ConnectionPowerButton(
        PowerReading(
            action = "Круглая кнопка VPN",
            status = status.text,
            signal = vpnColor(status.tone),
            lit = status != VpnStatus.OFF,
            pending = status.isAwaitingResult,
        ),
        enabled = status.action != VpnAction.WAIT,
        diameter = if (compact) 166.dp else 148.dp,
        reducedMotion = true,
        onClick = onClick,
    )
}

@Composable
private fun DemoLever(status: VpnStatus) {
    val lamp = when (status) {
        VpnStatus.OFF -> NetworkLeverLamp.OFF
        VpnStatus.ONLINE -> NetworkLeverLamp.HEALTHY
        VpnStatus.NO_REPLY -> NetworkLeverLamp.ERROR
        else -> NetworkLeverLamp.PENDING
    }
    val word = when (lamp) {
        NetworkLeverLamp.OFF -> "ВЫКЛ"
        NetworkLeverLamp.PENDING -> "ПРОВЕРКА"
        NetworkLeverLamp.HEALTHY -> "ВКЛ"
        NetworkLeverLamp.ERROR -> "ДЕРЖИМ"
    }
    NetworkLever(
        status != VpnStatus.OFF,
        {},
        LeverReading(
            accessibleName = "Постоянный туннель",
            stateLabel = word,
            lamp = lamp,
            lampDescription = status.text,
        ),
        reducedMotion = true,
    )
}
