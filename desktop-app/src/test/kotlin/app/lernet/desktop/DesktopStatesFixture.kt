package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.LinkCheck
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.LinkJudge
import app.lernet.engine.policy.RecheckJitter
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.CoreFailureWords
import app.lernet.engine.text.HomeWords
import app.lernet.review.recordFrame
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.rules.TestRule

/** Every basic-mode state of the Windows window, wide and narrow, saved to build/ux-states/ for the review. */
@OptIn(ExperimentalComposeUiApi::class)
internal abstract class DesktopStatesFixture {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    protected fun sample(): StoredState {
        fun profile(id: String, name: String, group: String?) = StoredProfile(
            id, name, "VLESS",
            listOf(
                StoredOutbound(
                    "o-$id", "proxy", "vless",
                    """{"type":"vless","tag":"proxy","server":"$id.example.net","server_port":443,""" +
                        """"uuid":"00000000-0000-4000-8000-000000000000"}"""
                )
            ),
            "o-$id", groupId = group
        )
        return StoredState(
            groups = listOf(StoredGroup("work", "Работа", autoSwap = true), StoredGroup("home", "Дом")),
            profiles = listOf(
                profile("nl", "Нидерланды", "work"), profile("de", "Германия", "work"),
                profile("fi", "Финляндия", "home"), profile("solo", "Личный", null)
            ),
            rules = listOf(
                StoredRule("r1", "grp_work", sortIndex = 0, title = "Рабочие сайты", domainSuffixes = listOf("corp.example")),
                StoredRule(
                    "r2",
                    "grp_work",
                    sortIndex = 1,
                    title = "Банки напрямую",
                    action = "DIRECT",
                    domainSuffixes = listOf("bank.example")
                ),
            ),
            selectedProfileId = "nl",
        )
    }

    // The same data as the phone's HomeStatesScreenshotTest: 38 ms to the server, 142 ms through the VPN.
    protected val goodProbes = mapOf(
        "nl" to ProbeResult(latencyMs = 38, tunnelLatencyMs = 142, tunnelMessage = "Работает"),
        "de" to ProbeResult(
            latencyMs = 51,
            tunnelMessage = LinkCheck.notMeasured(LinkCheck.Plan.ON_SWITCH)!!
        ),
        "fi" to ProbeResult(latencyMs = null, message = "нет ответа"),
    )

    protected fun theme(content: @Composable () -> Unit) = @Composable {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
            Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) { content() }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    protected fun render(
        target: RenderTarget,
        state: StoredState = sample(),
        preview: DesktopScreenPreview,
        expectedPower: VpnStatus? = null,
        revealFailure: Boolean = false,
        copyDetail: String? = null,
        setup: (DesktopController) -> Unit = {},
    ) {
        val (name, width, height) = target
        // An administrator window: VPN mode, as on the phone (on Linux the token check says «not elevated»).
        WindowsElevation.overrideForTests = true
        val dir = Files.createTempDirectory("lernet-states")
        DesktopStore(dir).save(state)
        val controller = DesktopController(DesktopStore(dir))
        setup(controller)
        // The strip shows the same status as the real window (G1), computed from the same preview state.
        val stripUi = preview.ui?.invoke(controller.state.value) ?: controller.state.value
        val status = workspaceStatus(null, preview.tunnel ?: TunnelSnapshot(TunnelStatus.STOPPED), stripUi)
        val copies = mutableListOf<String>()
        val scene = ImageComposeScene(
            width, height, Density(1f),
            content = theme {
                CompositionLocalProvider(LocalUserCopy provides { line -> copies.add(line) }) {
                    // As the app: mode strip in the right column; no strip status over the basic home.
                    DesktopScreen(
                        controller,
                        DesktopNavigation({}, onOpenNetwork = {}),
                        preview = preview,
                        appearance = DesktopAppearance(
                            showSidebarBrand = false,
                            topChrome = {
                                DesktopModeTabs(
                                    false,
                                    {},
                                    status = status.takeIf { preview.page != null && preview.page != "PROFILES" },
                                    reducedMotion = true,
                                    showBrand = true
                                )
                            },
                        ),
                    )
                }
            }
        )
        try {
            var t = 0L
            repeat(4) {
                scene.render(t).close()
                t += 500_000_000L
            }
            if (name in setOf("win-connected-wide", "win-connected-1024")) {
                controller.trafficLog.sessionTrail.record(VpnStatus.ONLINE, "nl", 1L, 120_000L, 2_400_000L)
                repeat(4) {
                    scene.render(t).close()
                    t += 40_000_000L
                }
                val meter = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "session_meter" }.boundsInRoot
                assertThat(meter.height).isAtLeast(48f)
                assertThat(meter.width).isAtLeast(145f)
                assertThat(meter.bottom).isAtMost(height - 76f)
            }
            if (revealFailure) t = reveal(scene, t, copyDetail, copies)
            scene.render(t).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
                recordFrame("$name.png", scene)
                if (expectedPower != null) verifyPower(scene, bytes, expectedPower)
            }
            verifyText(scene, name, preview)
        } finally {
            scene.close()
            controller.close()
            WindowsElevation.overrideForTests = null
        }
    }

    protected fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    protected fun texts(scene: ImageComposeScene): List<String> = nodes(scene)
        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }

    protected val off = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED), { it.copy(probes = goodProbes) })
    protected val connecting = DesktopScreenPreview(
        TunnelSnapshot(TunnelStatus.STARTING, "Запускаем VPN"),
        { it.copy(connectionWork = ConnectionWork.PREPARING, message = "Запускаем VPN", probes = goodProbes) }
    )
    protected val connected = DesktopScreenPreview(
        TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"),
        {
            it.copy(
                probes = goodProbes,
                healthMessage = "VPN отвечает · 142 мс",
                reachability = TunnelReachability.VERIFIED,
                tunnelLatencyMs = 142
            )
        },
        runningProfileId = "nl"
    )

    // The phone's failedWholeScroll: the server refused the connection; the raw line is behind «Подробнее».
    protected val refused = "dial tcp 203.0.113.5:443: connect: connection refused"
    protected val failed = DesktopScreenPreview(
        TunnelSnapshot(TunnelStatus.FAILED, refused),
        { it.copy(probes = goodProbes, connectionError = ConnectionError(CoreFailureWords.title(refused))) }
    )
    protected fun holding(): DesktopScreenPreview {
        val now = System.currentTimeMillis()
        val report = FailoverReport(
            "Работа",
            listOf(
                FailoverAttempt("Нидерланды", "сервер отвечает, но трафик через него не идёт", now - 60_000),
                FailoverAttempt("Германия", "нет ответа · время истекло", now - 30_000)
            ),
            "30 с"
        )
        return DesktopScreenPreview(
            TunnelSnapshot(TunnelStatus.RECONNECTING),
            { it.copy(tried = report, healthMessage = "Нет связи", reachability = TunnelReachability.NO_REPLY, probes = heldProbes) }
        )
    }

    // While held, the live check through the VPN has no answer: no «работает · 128 мс» in these previews.
    protected val heldProbes = goodProbes + ("nl" to ProbeResult(latencyMs = 38, tunnelMessage = "Нет ответа", pathMeasured = true))
    protected val jammed = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"), {
        it.copy(
            probes = heldProbes, reachability = TunnelReachability.NO_REPLY, hold = LinkHold.JAMMED,
            healthMessage = LinkJudge.holdMessage(LinkHold.JAMMED)
        )
    })
    protected val silent = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"), {
        it.copy(
            probes = heldProbes, reachability = TunnelReachability.NO_REPLY, hold = LinkHold.ALL_SILENT,
            healthMessage = LinkJudge.holdMessage(
                LinkHold.ALL_SILENT,
                RecheckJitter.label(94_000)
            )
        )
    })
    protected val budgetWait = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"), {
        it.copy(
            probes = goodProbes + ("nl" to ProbeResult(latencyMs = 38, checking = true, budgetWaitMs = 42_000)),
            healthMessage = "VPN отвечает · 142 мс", reachability = TunnelReachability.VERIFIED, tunnelLatencyMs = 142
        )
    })
    protected val errorBar = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.FAILED, "VPN не запустился"), {
        it.copy(
            probes = goodProbes, message = "Сервер не принял подключение. Проверьте конфиг или выберите другой.",
            connectionError = ConnectionError("Сервер не принял подключение. Проверьте конфиг или выберите другой.", "nl")
        )
    })

    // As the phone's holding fixture: one branch this platform skips («Ещё 1» under the report).
    protected fun withSkipped() = sample().let {
        it.copy(
            rules = it.rules +
                StoredRule("r3", "grp_work", sortIndex = 2, title = "Блокнот на работе", apps = listOf("com.example.notes"))
        )
    }

    @OptIn(InternalComposeUiApi::class)
    private fun reveal(scene: ImageComposeScene, start: Long, copyDetail: String?, copies: List<String>): Long {
        var t = start
        fun tag(key: String) = nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        val spot = tag("home_problem").boundsInRoot.center
        fun frame() {
            t += 32_000_000L
            scene.render(t).close()
        }
        fun send(type: PointerEventType, down: Boolean) {
            scene.sendPointerEvent(
                type, spot, timeMillis = t / 1_000_000,
                buttons = PointerButtons(isPrimaryPressed = down)
            )
            frame()
        }
        send(PointerEventType.Move, false)
        send(PointerEventType.Press, true)
        send(PointerEventType.Release, false)
        repeat(30) { frame() }
        assertThat(tag("connection_error_card").boundsInRoot.height).isGreaterThan(65f)
        if (copyDetail != null) {
            fun activate(caption: String) {
                val button = nodes(scene).first {
                    it.config.getOrNull(SemanticsActions.OnClick)?.action != null &&
                        it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { word -> word.text == caption }
                }
                check(button.config[SemanticsActions.OnClick].action!!.invoke())
                repeat(6) { frame() }
            }
            assertThat(texts(scene)).doesNotContain(copyDetail)
            activate(HomeWords.DETAILS)
            assertThat(copies).isEmpty()
            activate("Скопировать")
            assertThat(copies).containsExactly(copyDetail)
            assertThat(texts(scene)).contains(copyDetail)
            assertThat(texts(scene).joinToString()).doesNotContain("private-marker")
        }
        return t
    }

    private fun verifyPower(scene: ImageComposeScene, bytes: ByteArray, expectedPower: VpnStatus) {
        val power = nodes(scene).single { it.config.getOrNull(SemanticsProperties.StateDescription) == expectedPower.text }
        val bounds = power.boundsInRoot
        val rendered = ImageIO.read(bytes.inputStream())
        val accent = vpnColor(expectedPower.tone).toArgb()
        var matching = 0
        for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
            for (x in bounds.left.toInt() until bounds.right.toInt()) {
                if (rendered.getRGB(x, y) == accent) matching++
            }
        }
        assertThat(matching).isGreaterThan(3)
    }

    private fun verifyText(scene: ImageComposeScene, name: String, preview: DesktopScreenPreview) {
        val all = texts(scene)
        val dns = nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "profile_dns_plan" }
        fun subtree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::subtree)
        val dnsNodeIds = dns?.let(::subtree).orEmpty().map { it.id }.toSet()
        val outsideDns = nodes(scene).filterNot { it.id in dnsNodeIds }.flatMap {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty()
        }
        assertThat(outsideDns.filter { "TCP" in it.text }).isEmpty()
        listOf("Канал HTTP", "B/s", "хоп", "Required value", "Exception", "null.", "sing-box JSON", "VPN/TUN").forEach { word ->
            assertThat(all.filter { word in it }.map { "$name: $it" }).isEmpty()
        }
        if (preview.page == null) {
            // The state is written once on the home: under the button only.
            val states = listOf(
                "Отключено", "Подключено", "Подключаемся…", "Нет связи · ищем выход", "Не удалось подключиться",
                "Готово к подключению"
            )
            // The strip on top repeats the state on purpose (G1); the home itself writes it once.
            states.forEach { s -> assertThat(all.count { it == s }).isAtMost(2) }
            // One action per state: while holding only «Выключить VPN», never a second «Отключить» caption.
            if ("Нет связи · ищем выход" in all) {
                assertThat(all.filter { it == "Отключить" }.map { "$name: $it" }).isEmpty()
                assertThat(all.count { it == "Выключить VPN" }).isEqualTo(1)
            }
        }
    }

    protected data class RenderTarget(val name: String, val width: Int, val height: Int)
}
