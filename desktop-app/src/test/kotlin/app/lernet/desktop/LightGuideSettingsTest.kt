package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.UpdateState
import app.lernet.desktop.expert.DesktopExpert
import app.lernet.desktop.expert.DesktopExpertChrome
import app.lernet.desktop.expert.ExpertDnsSettings
import app.lernet.desktop.expert.ExpertEditReceipt
import app.lernet.desktop.expert.ExpertIntent
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.desktop.protection.SimpleTunnelGuard
import app.lernet.engine.compile.XhttpMode
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.ui.controls.DnsIpv4Field
import app.lernet.ui.controls.ReleaseCheckPanel
import com.google.common.truth.Truth.assertThat
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class LightGuideSettingsTest : LightGuideFixture() {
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
                        DesktopExpert(
                            state.value,
                            {},
                            chrome = DesktopExpertChrome(showSidebarBrand = false),
                        )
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
            selectCustomServer(desktop, output)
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
                Settings(
                    controller.state.collectAsState().value.saved,
                    controller,
                    DesktopSettingActions({}),
                )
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
            Box(Modifier.fillMaxSize().padding(22.dp)) {
                Settings(
                    controller.state.collectAsState().value.saved,
                    controller,
                    DesktopSettingActions({}),
                )
            }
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

    private fun selectCustomServer(desktop: ImageComposeScene, output: File) {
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
    }
}
