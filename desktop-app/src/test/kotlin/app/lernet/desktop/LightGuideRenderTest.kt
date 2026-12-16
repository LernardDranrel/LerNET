package app.lernet.desktop

import androidx.compose.foundation.background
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.UpdateState
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.ExpertDnsSettings
import app.lernet.desktop.expert.ExpertEditReceipt
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertPhase
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.EdgeLight
import app.lernet.engine.policy.EdgeLink
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.QuickFeedback
import app.lernet.engine.policy.QuickResult
import app.lernet.engine.policy.VpnAction
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.policy.edgeLights
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.ui.controls.ConnectionPowerButton
import app.lernet.ui.controls.DnsIpv4Field
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentTabs
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NetworkLever
import app.lernet.ui.controls.NetworkLeverLamp
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.controls.QuickConnectionPanel
import app.lernet.ui.controls.QuickPanelReading
import app.lernet.ui.controls.QuickSource
import app.lernet.ui.controls.ReleaseCheckPanel
import app.lernet.ui.controls.RoutePresentation
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

/** The fixture renders production widgets without a window, controller or network service. */
@OptIn(ExperimentalComposeUiApi::class)
class LightGuideRenderTest {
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
                    accessibleName = "Постоянный туннель",
                    stateLabel = "ДЕРЖИМ",
                    lamp = NetworkLeverLamp.ERROR,
                    lampDescription = "Нет ответа",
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
        val expertise = ExpertUiState(
            saved = NetworkPolicy(), phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = ExpertTunnelHealth.ERROR, appliedRevision = 0, reducedMotion = true,
            networkReason = "Сервер доступен, прикладная проверка не получила ответа.",
        )
        val expert = scene(1180, 650) {
            Column(Modifier.fillMaxSize()) {
                DesktopModeTabs(
                    true, {}, workspaceStatus(expertise, TunnelSnapshot(), DesktopUiState(StoredState())),
                    reducedMotion = true, showBrand = true,
                )
                Box(Modifier.weight(1f)) {
                    DesktopExpert(expertise, onIntent = {}, showSidebarBrand = false)
                }
            }
        }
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

    @Test
    fun expertDnsShowsTheInvalidPartAndWaitsForDraftAcknowledgement() {
        val settings = PolicyDnsSettings(PolicyDnsMode.SYSTEM, "10.20.30.53")
        val initial = ExpertUiState(saved = NetworkPolicy(dns = settings), reducedMotion = true)
        val state = mutableStateOf(initial)
        val intended = mutableListOf<ExpertIntent>()
        var dismissals = 0
        val desktop = scene(1080, 665) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(Modifier.fillMaxSize()) {
                    DesktopModeTabs(true, {}, reducedMotion = true, showBrand = true)
                    Box(Modifier.weight(1f)) {
                        DesktopExpert(state.value, {}, showSidebarBrand = false)
                    }
                }
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .46f)))
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    ExpertDnsSettings(state.value, intended::add) { dismissals++ }
                }
            }
        }
        try {
            val output = File("build/light-guide-preview").apply { mkdirs() }
            output.resolve("windows-dns-system.png").writeBytes(capture(desktop, 0))
            recordFrame("windows-dns-system.png", desktop)
            val custom = nodes(desktop).first {
                it.config.getOrNull(SemanticsActions.OnClick) != null &&
                    it.config.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == "Свой сервер" } == true
            }
            val sourcePosition = custom.boundsInRoot
            custom.config[SemanticsActions.OnClick].action!!.invoke()
            output.resolve("windows-dns-form.png").writeBytes(capture(desktop, 650))
            recordFrame("windows-dns-form.png", desktop)
            val currentSourcePosition = nodes(desktop).first {
                it.config.getOrNull(SemanticsActions.OnClick) != null &&
                    it.config.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == "Свой сервер" } == true
            }.boundsInRoot
            assertThat(currentSourcePosition.top).isWithin(2f).of(sourcePosition.top)
            val first = tag(desktop, "dns_ipv4_0")
            first.config[SemanticsActions.InsertTextAtCursor].action!!.invoke(AnnotatedString("224.20.30.53"))
            output.resolve("windows-dns-invalid.png").writeBytes(capture(desktop, 1300))
            recordFrame("windows-dns-invalid.png", desktop)
            val error = tag(desktop, "dns_ipv4_hint").config.getOrNull(SemanticsProperties.Text)
            assertThat(error?.single()?.text).isEqualTo("Первая часть должна быть от 1 до 223.")
            assertThat(tag(desktop, "expert_dns_save").config.getOrNull(SemanticsProperties.Disabled)).isNotNull()
            assertThat(intended).isEmpty()

            tag(desktop, "dns_ipv4_0").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("172"))
            capture(desktop, 1950)
            assertThat(tag(desktop, "expert_dns_path_target").config.getOrNull(SemanticsProperties.Text)?.single()?.text)
                .isEqualTo("172.20.30.53")
            tag(desktop, "expert_dns_save").config[SemanticsActions.OnClick].action!!.invoke()
            capture(desktop, 2600)
            val policy = (intended.single() as ExpertIntent.EditPolicy).policy
            assertThat(policy.dns).isEqualTo(PolicyDnsSettings(PolicyDnsMode.CUSTOM, "172.20.30.53"))
            assertThat(state.value.saved).isEqualTo(initial.saved)
            assertThat(dismissals).isEqualTo(0)
            assertThat(tag(desktop, "expert_dns_save").config.getOrNull(SemanticsProperties.Disabled)).isNotNull()
            state.value = state.value.copy(draft = policy)
            capture(desktop, 3000)
            assertThat(dismissals).isEqualTo(0)
            state.value = state.value.copy(
                editReceipt = ExpertEditReceipt(
                    requireNotNull((intended.single() as ExpertIntent.EditPolicy).requestId), null
                )
            )
            capture(desktop, 3250)
            assertThat(dismissals).isEqualTo(1)
        } finally {
            desktop.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun octetInkFollowsThePointerBeforeTheAddressIsCommitted() {
        val address = mutableStateOf("192.0.2.128")
        val edits = mutableListOf<String>()
        val scene = scene(460, 220) {
            Box(Modifier.fillMaxSize().padding(16.dp)) {
                DnsIpv4Field(address.value, {
                    edits.add(it)
                    address.value = it
                }, true)
            }
        }
        try {
            val before = bitmap(capture(scene, 0))
            val drum = tag(scene, "dns_ipv4_3").boundsInRoot
            val anchor = drum.center
            val cx = anchor.x.toInt()
            val cy = anchor.y.toInt()
            fun engraved(image: BufferedImage, x: Int, y: Int) = (image.getRGB(x, y) shr 8 and 255) > 180
            val ink = (cy - 10..cy + 10).flatMap { y ->
                (cx - 21..cx + 21).filter { x -> engraved(before, x, y) }.map { x -> x to y }
            }
            assertThat(ink.size).isGreaterThan(35)
            var time = 600L
            fun pointer(type: PointerEventType, travelY: Int, down: Boolean = false) {
                time += 17
                scene.sendPointerEvent(
                    type, anchor + Offset(0f, travelY.toFloat()), timeMillis = time,
                    buttons = PointerButtons(isPrimaryPressed = down)
                )
                scene.render(time * 1_000_000L).close()
            }
            pointer(PointerEventType.Move, 0)
            pointer(PointerEventType.Press, 0, true)
            for (shift in 2..12 step 2) pointer(PointerEventType.Move, shift, true)
            val moving = bitmap(capture(scene, time))
            // Match the engraved numeral in both images. A spinning rim around stationary type fails here.
            val shift = (-14..14).maxBy { dy -> ink.count { (x, y) -> engraved(moving, x, y + dy) } }
            assertThat(shift).isGreaterThan(2)
            assertThat(edits).isEmpty()
            time += 500
            for (travel in 14..34 step 2) pointer(PointerEventType.Move, travel, true)
            pointer(PointerEventType.Release, 34)
            capture(scene, time)
            assertThat(edits).containsExactly("192.0.2.129")
            scene.sendPointerEvent(PointerEventType.Scroll, anchor, scrollDelta = Offset(0f, -1f), timeMillis = time + 500)
            capture(scene, time + 520)
            assertThat(address.value).isEqualTo("192.0.2.130")
            tag(scene, "dns_ipv4_3").config[SemanticsActions.SetProgress].action!!.invoke(255f)
            capture(scene, time + 1020)
            tag(scene, "dns_ipv4_3").config[SemanticsActions.RequestFocus].action!!.invoke()
            scene.sendKeyEvent(KeyEvent(key = Key.DirectionUp, type = KeyEventType.KeyDown))
            assertThat(address.value).isEqualTo("192.0.2.255")
            scene.sendKeyEvent(KeyEvent(key = Key.DirectionDown, type = KeyEventType.KeyDown))
            assertThat(address.value).isEqualTo("192.0.2.254")
        } finally {
            scene.close()
        }
    }

    @Test fun customProbeIsAnExplicitChoiceOnWindowsAndSurvivesReopening() {
        val store = DesktopStore(Files.createTempDirectory("lernet-probe-choice"))
        store.save(StoredState(autostart = false))
        val controller = DesktopController(store, SimpleTunnelGuard({ error("firewall") }, { error("adapter") }, { error("DHCP") }))
        val scene = scene(520, 768) {
            Box(Modifier.fillMaxSize().padding(20.dp)) {
                Settings(controller.state.collectAsState().value.saved, controller, {})
            }
        }
        val out = File("build/reports/ui/studio").apply { mkdirs() }
        fun press(key: String) {
            tag(scene, key).config[SemanticsActions.OnClick].action!!.invoke()
        }
        fun enter(text: String) {
            tag(scene, "settings_health_url").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text))
        }
        try {
            capture(scene, 0)
            press("settings_open_recovery")
            capture(scene, 500)
            enter("http://check.test/insecure")
            out.resolve("windows-settings-probe-invalid.png").writeBytes(capture(scene, 1050))
            recordFrame("windows-settings-probe-invalid.png", scene)
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "settings_health_save" }).isFalse()
            enter("first.example/short")
            capture(scene, 1300)
            assertThat(tag(scene, "settings_health_save").config.contains(SemanticsActions.OnClick)).isTrue()
            enter("check.test:8443/ready")
            out.resolve("windows-settings-probe-choice.png").writeBytes(capture(scene, 1650))
            recordFrame("windows-settings-probe-choice.png", scene)
            assertThat(store.load().healthUrl).isEqualTo(HealthEndpoint.DEFAULT)
            press("settings_health_save")
            capture(scene, 2250)
            assertThat(store.load().healthUrl).isEqualTo("https://check.test:8443/ready")
            press("settings_health_reset")
            capture(scene, 2750)
            press("settings_health_cancel")
            capture(scene, 3250)
            assertThat(store.load().healthUrl).isEqualTo("https://check.test:8443/ready")
            press("effect_open_logging")
            capture(scene, 3800)
            assertThat(tag(scene, "settings_share_log").config.contains(SemanticsActions.OnClick)).isTrue()
            press("settings_back")
            capture(scene, 4400)
            assertThat(tag(scene, "settings_health_url").config.contains(SemanticsActions.SetText)).isTrue()
            press("settings_back")
            capture(scene, 4950)
            assertThat(tag(scene, "settings_search").config.contains(SemanticsActions.SetText)).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun releaseNotesAreLocalAndAnUnreadablePreferenceIsVisibleAtNarrowWidth() {
        val out = File("build/reports/ui/studio").apply { mkdirs() }
        val release = ClientRelease(
            "1.6.1",
            "https://example.test/",
            "Обновлены схемы и история соединений.",
            emptyList()
        )
        val state = UpdateState(
            automatic = false,
            message = "Основная версия LerNET · v1.6.1. Проверка не обновляет эту сборку.",
            published = release, preferenceError = true
        )
        var requests = 0
        val scene = scene(340, 620) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                ReleaseCheckPanel(state) { requests++ }
            }
        }
        try {
            capture(scene, 0)
            tag(scene, "settings_release_notes").config[SemanticsActions.OnClick].action!!.invoke()
            out.resolve("windows-settings-release-info.png").writeBytes(capture(scene, 500))
            recordFrame("windows-settings-release-info.png", scene)
            assertThat(requests).isEqualTo(0)
            assertThat(
                nodes(scene, false).any {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == release.notes } == true
                }
            ).isTrue()
            tag(scene, "settings_updates_now").config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(requests).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    @Test fun settingsSwitchesKeepTheirBoundsAndSaveIndependently() {
        val store = DesktopStore(Files.createTempDirectory("lernet-settings-keys"))
        store.save(StoredState(autostart = false))
        val controller = DesktopController(store, SimpleTunnelGuard({ error("firewall") }, { error("adapter") }, { error("DHCP") }))
        val scene = scene(750, 775) {
            Box(Modifier.fillMaxSize().padding(22.dp)) { Settings(controller.state.collectAsState().value.saved, controller, {}) }
        }
        val out = File("build/light-guide-preview").apply { mkdirs() }
        fun press(key: String) {
            tag(scene, key).config[SemanticsActions.OnClick].action!!.invoke()
        }
        try {
            capture(scene, 0)
            press("settings_open_defaults")
            val off = capture(scene, 550)
            val first = tag(scene, "settings_xmux_single").boundsInRoot
            val second = tag(scene, "settings_tls_fragment").boundsInRoot
            assertThat(first.height).isAtLeast(44f)
            assertThat(second.top).isAtLeast(first.bottom)
            fun photo(state: String, data: ByteArray) {
                out.resolve("windows-transport-$state.png").writeBytes(data)
                val rows = bitmap(data).getSubimage(
                    first.left.toInt(), first.top.toInt(), first.width.toInt(),
                    (second.bottom - first.top).toInt()
                )
                ImageIO.write(rows, "png", out.resolve("windows-switch-$state.png"))
            }
            photo("off", off)
            press("settings_xmux_single")
            val single = bitmap(capture(scene, 1100))
            val idle = bitmap(off)
            fun socket(frame: BufferedImage, row: Rect) =
                frame.getRGB(row.left.toInt(), row.top.toInt(), 62, row.height.toInt(), null, 0, 62)
            assertThat(socket(single, first).contentEquals(socket(idle, first))).isFalse()
            assertThat(socket(single, second).contentEquals(socket(idle, second))).isTrue()
            press("settings_tls_fragment")
            val on = capture(scene, 1650)
            photo("on", on)
            assertThat(tag(scene, "settings_xmux_single").boundsInRoot).isEqualTo(first)
            assertThat(tag(scene, "settings_tls_fragment").boundsInRoot).isEqualTo(second)
            assertThat(store.load().xmuxChannels).isEqualTo(XhttpMode.SINGLE_CHANNEL)
            assertThat(store.load().tlsRecordFragment).isTrue()
            press("settings_xmux_single")
            assertThat(store.load().xmuxChannels).isEqualTo(XhttpMode.DEFAULT_CHANNELS)
            assertThat(store.load().tlsRecordFragment).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }

    private fun scene(width: Int, height: Int, content: @Composable () -> Unit) =
        ImageComposeScene(width, height, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize(), color = LightGuide.background, content = content)
            }
        }

    @Test
    fun aNewSessionWithTheSameCassettesUsesTheLatestRenderedChoice() {
        val session = mutableStateOf(1)
        val rows = listOf(QuickSource("a", "Основной"), QuickSource("b", "Резерв"))
        val picked = mutableListOf<Int>()
        val window = scene(370, 460) {
            val shown = session.value
            val reading = QuickPanelReading("Подключено", "Сеанс $shown", null, EdgeLink.HEALTHY)
            QuickConnectionPanel(reading, rows, { picked += shown }, {})
        }
        fun review(frame: Long) {
            Snapshot.sendApplyNotifications()
            capture(window, frame)
        }
        try {
            review(0)
            review(350)
            session.value = 2
            review(700)
            review(1050)
            check(
                nodes(window, merged = false).any {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Сеанс 2" } == true
                }
            )
            check(tag(window, "quick_profile_b").config[SemanticsActions.OnClick].action!!.invoke())
            assertThat(picked).containsExactly(2)
        } finally {
            window.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun shortcutSearchBeforeTheFirstClickAndEscapeLeaveTheCurrentSourceAlone() {
        var closed = 0
        val window = scene(370, 460) {
            QuickConnectionPanel(
                QuickPanelReading("Подключено", null, "Резерв", EdgeLink.HEALTHY),
                listOf(QuickSource("a", "Основной")),
                { error("Unrequested choice") }, { closed++ }
            )
        }
        var time = 0L
        fun frame() {
            Snapshot.sendApplyNotifications()
            capture(window, time)
            time += 350
        }
        fun press(key: Key, ctrl: Boolean = false) {
            window.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown, isCtrlPressed = ctrl))
            window.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp, isCtrlPressed = ctrl))
            frame()
            frame()
        }
        fun searching() = nodes(window, merged = false).any {
            it.config.getOrNull(SemanticsProperties.TestTag) == "quick_search"
        }
        try {
            frame()
            frame()
            assertThat(searching()).isFalse()
            press(Key.F, ctrl = true)
            assertThat(searching()).isTrue()
            press(Key.Escape)
            assertThat(searching()).isFalse()
            assertThat(closed).isEqualTo(0)
            press(Key.Escape)
            assertThat(closed).isEqualTo(1)
        } finally {
            window.close()
        }
    }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun aLongSiblingNumberAndTheRefusedChoiceRemainReadableInAShortWindow() {
        val label = "Санкт-Петербург · Междугородняя линия"
        val first = QuickSource("a", "$label · №1", group = "Работа")
        val second = QuickSource("b", "$label · №2", group = "Работа")
        val feedback = mutableStateOf<QuickFeedback?>(null)
        val picks = mutableListOf<String>()
        val window = scene(348, 496) {
            InstrumentAppearance(150, true) {
                QuickConnectionPanel(
                    QuickPanelReading("Подключено", null, "Резерв", EdgeLink.HEALTHY, feedback.value),
                    listOf(first, second), {
                        picks += it.id
                        feedback.value = QuickFeedback(it.name, QuickResult.Refused("Выход не отвечает"))
                    }, {}
                )
            }
        }
        var time = 0L
        fun frame(name: String? = null) {
            Snapshot.sendApplyNotifications()
            val data = capture(window, time)
            time += 600L
            if (name != null) {
                File("build/reports/ui/quick").apply { mkdirs() }.resolve("$name.png").writeBytes(data)
                recordFrame("$name.png", window)
            }
        }
        fun complete(title: String) {
            val text = nodes(window, merged = false).first {
                it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == title } == true
            }
            val result = mutableListOf<TextLayoutResult>()
            check(text.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(result))
            val layout = result.single()
            val measured = layout.multiParagraph
            assertWithMessage("$title · ${layout.size} / ${measured.width} × ${measured.height}, end ${layout.getLineRight(0)}")
                .that(layout.hasVisualOverflow).isFalse()
            assertThat(layout.isLineEllipsized(layout.lineCount - 1)).isFalse()
            assertThat(layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)).isEqualTo(title.length)
        }
        try {
            frame()
            frame("windows-quick-siblings")
            complete(first.name)
            check(tag(window, "quick_search_open").config[SemanticsActions.OnClick].action!!.invoke())
            frame()
            val enter = tag(window, "quick_search").config[SemanticsActions.SetText].action!!
            check(enter(AnnotatedString("Работа №2")))
            frame("windows-quick-sibling-search")
            complete(second.name)
            window.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            window.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            frame()
            frame("windows-quick-sibling-refused")
            assertThat(picks).containsExactly("b")
            complete("Переход на «${second.name}»")
            complete("Сейчас · Резерв")
            check(tag(window, "quick_hide_notice").config[SemanticsActions.OnClick].action!!.invoke())
            frame()
            complete("Резерв")
            assertThat(nodes(window).none { it.config.getOrNull(SemanticsProperties.TestTag) == "quick_hide_notice" }).isTrue()
            check(tag(window, "quick_profile_b").config[SemanticsActions.OnClick].action!!.invoke())
            frame()
            complete("Выход не отвечает")
            assertThat(picks).containsExactly("b", "b")
        } finally {
            window.close()
        }
    }

    @Test fun quickPanelAndEdgeRenderAtTheirActualWindowSizes() {
        val dir = File("build/reports/ui/quick").apply { mkdirs() }
        val sources = listOf(QuickSource("office", "Работа", folder = true)) +
            (1..300).map {
                QuickSource(
                    "p$it", if (it == 1) "Основной" else "Дежурный резерв · регион $it",
                    group = "Работа", selected = it == 1
                )
            }
        val panel = scene(370, 500) {
            QuickConnectionPanel(
                QuickPanelReading("Нет ответа через VPN", "До сервера · 24 мс", "Основной", EdgeLink.LOST),
                sources, {}, {},
            )
        }
        try {
            dir.resolve("windows-quick-library.png").writeBytes(capture(panel, 0))
            recordFrame("windows-quick-library.png", panel)
        } finally {
            panel.close()
        }
        for ((name, background) in listOf("light" to Color(0xFFF1EFEA), "dark" to LightGuide.background)) {
            val marker = scene(96, 116) {
                Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.CenterStart) { EdgeMarker("Нет ответа") {} }
            }
            try {
                dir.resolve("windows-edge-$name.png").writeBytes(capture(marker, 0))
            } finally {
                marker.close()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun floatingMarkerReceivesPointerInputDuringItsFourSecondFade() = runTest {
        val dir = File("build/reports/ui/quick").apply { mkdirs() }
        val links = MutableStateFlow(EdgeLink.LOST)
        val light = mutableStateOf(EdgeLight.Hidden)
        edgeLights(links, flowOf(false)) { testScheduler.currentTime }.onEach { light.value = it }.launchIn(backgroundScope)
        var opens = 0
        val overlay = scene(96, 116) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                if (light.value.visible) EdgeMarker("Нет ответа", light.value) { opens++ }
            }
        }
        try {
            for (ms in listOf(11_999L, 12_000L, 14_000L, 15_000L, 16_000L, 17_000L, 17_999L, 18_000L)) {
                advanceTimeBy(ms - testScheduler.currentTime)
                runCurrent()
                if (ms == 14_000L) {
                    links.value = EdgeLink.HEALTHY
                    runCurrent()
                }
                dir.resolve("windows-edge-$ms.png").writeBytes(capture(overlay, ms))
                recordFrame("windows-edge-$ms.png", overlay)
                if (ms == 16_000L) {
                    val point = Offset(24f, 58f)
                    overlay.sendPointerEvent(
                        PointerEventType.Press,
                        point,
                        timeMillis = ms + 480,
                        buttons = PointerButtons(isPrimaryPressed = true)
                    )
                    overlay.sendPointerEvent(PointerEventType.Release, point, timeMillis = ms + 510, buttons = PointerButtons())
                    capture(overlay, ms + 550)
                    assertThat(opens).isEqualTo(1)
                }
            }
        } finally {
            overlay.close()
        }
    }

    @Test fun exchangingAProfileAndFolderKeepsTheLastPrintedLabelOfTheOutgoingCassette() {
        data class Label(val id: String, val name: String, val detail: String, val folder: Boolean = false)
        val source = mutableStateOf(Label("a", "Первый черновик", "Исходная подпись"))
        val scene = scene(440, 290) {
            val label = source.value
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ProfileSelector(
                    label.name, label.detail, "Сменить", {}, sourceId = label.id,
                    folder = label.folder, latencyMs = if (label.folder) 31 else 12, verified = true
                )
            }
        }
        var now = 0L
        fun advance(frames: Int) = repeat(frames) {
            Snapshot.sendApplyNotifications()
            now += 16_000_000L
            scene.render(now).close()
        }
        fun checkLabel(vararg expected: String) {
            val texts = nodes(scene, merged = false).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            expected.forEach { assertThat(texts).contains(it) }
        }
        fun save(name: String) {
            scene.render(now).use { image ->
                val destination = File("build/cassette-label-review").apply { mkdirs() }.resolve("$name.png")
                requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { destination.writeBytes(it.bytes) }
                recordFrame(destination.name, scene)
            }
        }
        try {
            advance(6)
            source.value = Label("a", "Офисный шлюз", "Папка · Студия")
            advance(3)
            checkLabel("КОНФИГ", "Офисный шлюз", "Папка · Студия", "12 мс")
            save("cassette-profile-seated")
            source.value = Label("group", "Работа", "По задержке", folder = true)
            advance(4)
            checkLabel("КОНФИГ", "Офисный шлюз", "Папка · Студия", "Смена…")
            save("cassette-profile-leaving")
            advance(4)
            save("cassette-profile-travel")
            advance(30)
            source.value = Label("group", "Работа и резерв", "По стабильности", folder = true)
            advance(3)
            checkLabel("ПАПКА", "Работа и резерв", "По стабильности", "31 мс")
            save("cassette-folder-seated")
            source.value = Label("a", "Офисный шлюз", "Папка · Студия")
            advance(4)
            checkLabel("ПАПКА", "Работа и резерв", "По стабильности", "Смена…")
            save("cassette-folder-leaving")
            advance(4)
            save("cassette-folder-travel")
            advance(30)
            checkLabel("КОНФИГ", "Офисный шлюз", "Папка · Студия", "12 мс")
        } finally {
            scene.close()
        }
    }

    @Test fun rapidCassetteChangesKeepTelemetryWithTheSeatedProfile() {
        val source = mutableStateOf(1)
        val reduced = mutableStateOf(false)
        val scene = scene(520, 270) {
            val id = source.value
            ProfileSelector(
                "Профиль $id", "VLESS", "Выбрать кассету", {},
                sourceId = id.toString(), latencyMs = id * 17L, activeExit = "Выход $id", verified = true,
                reducedMotion = reduced.value
            )
        }
        fun labels() = nodes(scene, merged = false).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        fun telemetry() = nodes(scene, merged = false).single {
            it.config.getOrNull(SemanticsProperties.TestTag) == "source_telemetry"
        }.boundsInRoot
        fun frame(ms: Int) = scene.render(ms * 1_000_000L).close()
        try {
            for (ms in 0..96 step 16) frame(ms)
            val lcd = telemetry()
            val actions = nodes(scene).filter { it.config.contains(SemanticsActions.OnClick) }
            assertThat(actions.map { it.config.getOrNull(SemanticsProperties.TestTag) }).containsExactly("home_profile_change")
            assertThat(labels()).contains("17 мс")
            source.value = 2
            for (ms in 112..160 step 16) frame(ms)
            assertThat(labels()).contains("Смена…")
            assertThat(labels()).doesNotContain("34 мс")
            source.value = 3
            for (ms in 176..880 step 16) frame(ms)
            assertThat(labels()).containsAtLeast("Профиль 3", "51 мс", "Выход 3")
            assertThat(telemetry()).isEqualTo(lcd)
            reduced.value = true
            source.value = 4
            for (ms in 896..944 step 16) frame(ms)
            assertThat(labels()).containsAtLeast("Профиль 4", "68 мс", "Выход 4")
            assertThat(labels()).doesNotContain("Смена…")
        } finally {
            scene.close()
        }
    }

    private fun capture(scene: ImageComposeScene, startMs: Long): ByteArray {
        repeat(3) { scene.render((startMs + it * 150) * 1_000_000).close() }
        return scene.render((startMs + 450) * 1_000_000).use { image ->
            requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
        }
    }

    private fun bitmap(bytes: ByteArray) = ImageIO.read(ByteArrayInputStream(bytes))

    private fun containsColor(image: BufferedImage, rect: Rect, color: Color): Boolean {
        val rgb = color.toArgb()
        for (y in rect.top.toInt() until rect.bottom.toInt()) {
            for (x in rect.left.toInt() until rect.right.toInt()) {
                if (image.getRGB(x, y) == rgb) return true
            }
        }
        return false
    }

    private fun nodes(scene: ImageComposeScene, merged: Boolean = true): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(if (merged) it.rootSemanticsNode else it.unmergedRootSemanticsNode) }
    }

    private fun node(scene: ImageComposeScene, label: String) = nodes(scene).first {
        label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    private fun tag(scene: ImageComposeScene, name: String) =
        nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == name }
}

@Composable
private fun DemoPower(status: VpnStatus, compact: Boolean = false, onClick: () -> Unit = {}) {
    ConnectionPowerButton(
        action = "Круглая кнопка VPN",
        status = status.text,
        signal = vpnColor(status.tone),
        lit = status != VpnStatus.OFF,
        pending = status.isAwaitingResult,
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
    NetworkLever(status != VpnStatus.OFF, {}, "Постоянный туннель", word, lamp, status.text, reducedMotion = true)
}
