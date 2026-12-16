package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.parse.ImportCoordinator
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
import app.lernet.engine.text.ImportWords
import app.lernet.engine.text.SettingsWords
import app.lernet.engine.text.StatusWords
import app.lernet.review.recordFrame
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.SettingPanel
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule

/** Every basic-mode state of the Windows window, wide and narrow, saved to build/ux-states/ for the review. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopStatesRenderTest {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    private fun sample(): StoredState {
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

    @Test
    fun importingWhileOfflineKeepsTheVpnStatusOff() {
        val stopped = TunnelSnapshot(TunnelStatus.STOPPED)
        val importing = DesktopUiState(archiveBusy = true)
        val both = importing.copy(connectionWork = ConnectionWork.PREPARING)
        assertThat(both.copy(connectionWork = ConnectionWork.IDLE).busy).isTrue()
        assertThat(both.copy(archiveBusy = false).busy).isTrue()
        assertThat(both.copy(connectionWork = ConnectionWork.IDLE, archiveBusy = false).busy).isFalse()
        val cancelling = both.copy(connectionWork = ConnectionWork.STOPPING, archiveBusy = false)
        assertThat(cancelling.busy).isTrue()
        assertThat(cancelling.vpnStatus(stopped)).isEqualTo(VpnStatus.STOPPING)
        assertThat(workspaceStatus(null, stopped, importing).text).isEqualTo(StatusWords.OFF)
        assertThat(workspaceStatus(null, stopped, importing.copy(connectionWork = ConnectionWork.PREPARING)).text)
            .isEqualTo(StatusWords.CONNECTING)
    }

    // The same data as the phone's HomeStatesScreenshotTest: 38 ms to the server, 142 ms through the VPN.
    private val goodProbes = mapOf(
        "nl" to ProbeResult(latencyMs = 38, tunnelLatencyMs = 142, tunnelMessage = "Работает"),
        "de" to ProbeResult(
            latencyMs = 51,
            tunnelMessage = LinkCheck.notMeasured(LinkCheck.FullPath.ON_SWITCH)!!
        ),
        "fi" to ProbeResult(latencyMs = null, message = "нет ответа"),
    )

    private fun theme(content: @Composable () -> Unit) = @Composable {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
            Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) { content() }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private fun render(
        name: String,
        width: Int,
        height: Int,
        state: StoredState = sample(),
        preview: DesktopScreenPreview,
        expectedPower: VpnStatus? = null,
        revealFailure: Boolean = false,
        copyDetail: String? = null,
        setup: (DesktopController) -> Unit = {},
    ) {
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
                    DesktopScreen(controller, {}, {}, preview = preview, showSidebarBrand = false, topChrome = {
                        DesktopModeTabs(
                            false,
                            {},
                            status = status.takeIf { preview.page != null && preview.page != "PROFILES" },
                            reducedMotion = true,
                            showBrand = true
                        )
                    })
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
                controller.sessionTrail.record(VpnStatus.ONLINE, "nl", 1L, 120_000L, 2_400_000L)
                repeat(4) {
                    scene.render(t).close()
                    t += 40_000_000L
                }
                val meter = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "session_meter" }.boundsInRoot
                assertThat(meter.height).isAtLeast(48f)
                assertThat(meter.width).isAtLeast(145f)
                assertThat(meter.bottom).isAtMost(height - 76f)
            }
            if (revealFailure) {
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
            }
            scene.render(t).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
                recordFrame("$name.png", scene)
                if (expectedPower != null) {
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
            }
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
        } finally {
            scene.close()
            controller.close()
            WindowsElevation.overrideForTests = null
        }
    }

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    private fun texts(scene: ImageComposeScene): List<String> = nodes(scene)
        .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }

    @Test
    @OptIn(InternalComposeUiApi::class)
    fun droppingProfileThenFolderInDockUpdatesStoredSourceAndCassette() {
        val store = DesktopStore(Files.createTempDirectory("lernet-cassette-drag"))
        store.save(sample().copy(mode = "PROXY", autostart = false))
        val controller = DesktopController(store)
        val scene = ImageComposeScene(
            1240, 800, Density(1f),
            content = theme {
                DesktopScreen(controller, {
                }, {}, preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)), reducedMotion = true)
            }
        )
        try {
            var time = 0L
            fun paint() {
                time += 17
                scene.render(time * 1_000_000L).close()
            }
            fun tag(key: String) = nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            fun drag(tagName: String) {
                repeat(6) { paint() }
                val start = tag(tagName).boundsInRoot.center
                val end = tag("home_profile_line").boundsInRoot.center
                fun pointer(
                    type: PointerEventType,
                    point: Offset,
                    pressed: Boolean
                ) {
                    scene.sendPointerEvent(
                        type, point, timeMillis = time,
                        buttons = PointerButtons(isPrimaryPressed = pressed)
                    )
                    paint()
                }
                pointer(PointerEventType.Move, start, false)
                pointer(PointerEventType.Press, start, true)
                for (step in 1..28) {
                    pointer(
                        PointerEventType.Move,
                        start + (end - start) * (step / 28f),
                        true
                    )
                }
                pointer(PointerEventType.Release, end, false)
                repeat(28) { paint() }
            }
            fun labelText() = tag("home_profile_details").config[SemanticsProperties.Text].map { it.text }
            drag("library_profile_de")
            assertThat(store.load().selectedProfileId).isEqualTo("de")
            assertThat(labelText()).contains("Германия")
            drag("library_folder_home")
            assertThat(store.load().selectedFolderId).isEqualTo("home")
            assertThat(labelText()).contains("Дом")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    private val off = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED), { it.copy(probes = goodProbes) })
    private val connecting = DesktopScreenPreview(
        TunnelSnapshot(TunnelStatus.STARTING, "Запускаем VPN"),
        { it.copy(connectionWork = ConnectionWork.PREPARING, message = "Запускаем VPN", probes = goodProbes) }
    )
    private val connected = DesktopScreenPreview(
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
    private val refused = "dial tcp 203.0.113.5:443: connect: connection refused"
    private val failed = DesktopScreenPreview(
        TunnelSnapshot(TunnelStatus.FAILED, refused),
        { it.copy(probes = goodProbes, connectionError = ConnectionError(CoreFailureWords.title(refused))) }
    )
    private fun holding(): DesktopScreenPreview {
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
    private val heldProbes = goodProbes + ("nl" to ProbeResult(latencyMs = 38, tunnelMessage = "Нет ответа", pathMeasured = true))
    private val jammed = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"), {
        it.copy(
            probes = heldProbes, reachability = TunnelReachability.NO_REPLY, hold = LinkHold.JAMMED,
            healthMessage = LinkJudge.holdMessage(LinkHold.JAMMED)
        )
    })
    private val silent = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"), {
        it.copy(
            probes = heldProbes, reachability = TunnelReachability.NO_REPLY, hold = LinkHold.ALL_SILENT,
            healthMessage = LinkJudge.holdMessage(
                LinkHold.ALL_SILENT,
                RecheckJitter.label(94_000)
            )
        )
    })
    private val budgetWait = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING, "Подключено"), {
        it.copy(
            probes = goodProbes + ("nl" to ProbeResult(latencyMs = 38, checking = true, budgetWaitMs = 42_000)),
            healthMessage = "VPN отвечает · 142 мс", reachability = TunnelReachability.VERIFIED, tunnelLatencyMs = 142
        )
    })
    private val errorBar = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.FAILED, "VPN не запустился"), {
        it.copy(
            probes = goodProbes, message = "Сервер не принял подключение. Проверьте конфиг или выберите другой.",
            connectionError = ConnectionError("Сервер не принял подключение. Проверьте конфиг или выберите другой.", "nl")
        )
    })

    @Test fun jammedWide() = render("win-hold-jammed-wide", 1440, 900, preview = jammed)

    @Test fun silentWide() = render("win-hold-silent-wide", 1440, 900, preview = silent)

    @Test fun silentNarrow() = render("win-hold-silent-1024", 1024, 720, preview = silent)

    @Test fun budgetWaitWide() = render("win-budget-wait-wide", 1440, 900, preview = budgetWait)

    @Test fun errorBarWide() = render("win-error-bar-wide", 1440, 900, preview = errorBar)

    @Test fun deletedBar() = render("win-deleted-bar", 1440, 900, preview = off) {
        val shelf = it.state.value.saved
        it.delete(DesktopProfileRemoval(shelf.profiles.single { row -> row.id == "solo" }, shelf))
    }

    @Test fun journalTechnical() = render("win-journal-1024", 1024, 720, preview = connected.copy(page = "DIAGNOSTICS"))

    @Test fun offWide() = render("win-off-wide", 1440, 900, preview = off)

    @Test fun offNarrow() = render("win-off-1024", 1024, 720, preview = off)

    @Test fun off1100() = render("win-off-1100", 1100, 760, preview = off)

    @Test fun connectingWide() = render("win-connecting-wide", 1440, 900, preview = connecting)

    @Test fun connectedWide() = render("win-connected-wide", 1440, 900, preview = connected)

    @Test fun checkingPowerIsAmber() = render(
        "win-checking", 1024, 720,
        preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING)), expectedPower = VpnStatus.CHECKING
    )

    @Test fun timeoutPowerIsRed() = render(
        "win-no-reply", 1024, 720,
        preview =
        DesktopScreenPreview(TunnelSnapshot(TunnelStatus.RUNNING), { it.copy(reachability = TunnelReachability.NO_REPLY) }),
        expectedPower = VpnStatus.NO_REPLY
    )

    @Test fun atlasTransitionsAtTheSameViewport() {
        val running = TunnelSnapshot(TunnelStatus.RUNNING)
        val cases = listOf(
            Triple("checking", VpnStatus.CHECKING, DesktopScreenPreview(running)),
            Triple("timeout", VpnStatus.NO_REPLY, DesktopScreenPreview(running, { it.copy(reachability = TunnelReachability.NO_REPLY) })),
            Triple("offline", VpnStatus.WAITING_NETWORK, DesktopScreenPreview(running, { it.copy(waitingForNetwork = true) })),
            Triple("stopping", VpnStatus.STOPPING, DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPING))),
            Triple(
                "stopFailed", VpnStatus.STOP_FAILED,
                DesktopScreenPreview(
                    TunnelSnapshot(
                        TunnelStatus.FAILED, failure = TunnelFailure.STOP_UNCONFIRMED
                    )
                )
            ),
        )
        for ((key, expected, state) in cases) {
            render("atlas-profile-$key", 1440, 900, preview = state, expectedPower = expected)
        }
        render("atlas-profile-folderSource", 1440, 900, state = sample().copy(selectedFolderId = "work"), preview = off)
        val permission = "Windows не разрешила открыть сетевой адаптер VPN."
        render(
            "atlas-permission", 1440, 900,
            preview = DesktopScreenPreview(
                TunnelSnapshot(TunnelStatus.FAILED, permission, failure = TunnelFailure.TUN_PERMISSION),
                { it.copy(connectionError = ConnectionError(permission, "nl")) }
            )
        )
    }

    @Test fun connectedNarrow() = render("win-connected-1024", 1024, 720, preview = connected)

    // As the phone's holding fixture: one branch this platform skips («Ещё 1» under the report).
    private fun withSkipped() = sample().let {
        it.copy(
            rules = it.rules +
                StoredRule("r3", "grp_work", sortIndex = 2, title = "Блокнот на работе", apps = listOf("com.example.notes"))
        )
    }

    @Test fun holdingWide() = render("win-holding-wide", 1440, 900, withSkipped(), holding())

    @Test fun holdingNarrow() = render("win-holding-1024", 1024, 720, withSkipped(), holding())

    @Test fun failedWide() = render("win-error-wide", 1440, 900, preview = failed)

    @Test fun failedNarrow() = render("win-error-1024", 1024, 720, preview = failed)

    @Test fun laptopShelfFitsTheDefaultNamesAndKeepsManualResizing() {
        val settings = WorkspacePaneSettings()
        val laptop = DesktopPaneWidths(1024.dp, settings)
        assertThat(laptop.library.value).isAtLeast(250f)
        assertThat((1024.dp - laptop.library - 10.dp - laptop.contentPadding * 2).value).isAtLeast(566f)
        laptop.resize(left = true, proposed = 218.dp)
        assertThat(DesktopPaneWidths(1024.dp, settings).library.value).isEqualTo(218f)
        assertThat(DesktopPaneWidths(1440.dp, settings).library.value).isEqualTo(218f)
    }

    @Test fun jumpToFailureOnSmallLaptop() =
        render("win-error-explained", 1024, 720, preview = failed, revealFailure = true)

    @Test fun aConnectionFailureHidesSecretsInTheDetailsAndTheirCopy() {
        val raw = "dial tcp feed.test:443 · https://sample:private-marker@feed.test/list/private-marker"
        render(
            "win-error-details", 1024, 720,
            preview = DesktopScreenPreview(
                TunnelSnapshot(TunnelStatus.FAILED, raw),
                { it.copy(connectionError = ConnectionError("Ошибка запроса · token=private-marker")) }
            ),
            revealFailure = true, copyDetail = "dial tcp feed.test:443 · https://feed.test/***"
        )
    }

    /** The pair of the phone's proxy-connected-full: the same note under the config line. */
    @Test fun proxyConnected() = render("win-proxy-connected-wide", 1440, 900, sample().copy(mode = "PROXY"), connected)

    @Test fun noConfigs() = render("win-no-configs", 1280, 800, StoredState(), off)

    @Test fun rules() = render("win-rules", 1440, 900, preview = off.copy(page = "ROUTES"))

    @Test fun journal() = render("win-journal", 1440, 900, preview = connected.copy(page = "DIAGNOSTICS"))

    @Test fun settings() = render("win-settings", 1440, 900, preview = off.copy(page = "SETTINGS"))

    @Test fun settingsNarrow() = render("win-settings-1024", 1024, 720, preview = off.copy(page = "SETTINGS"))

    /** The TLS fingerprint field from the resilience branch, on the «Удалённый сервер» page of the config editor. */
    @Test
    fun editorFingerprint() {
        val tlsJson = """{"type":"vless","tag":"proxy","server":"nl.example.net","server_port":443,""" +
            """"uuid":"00000000-0000-4000-8000-000000000000","tls":{"enabled":true,"server_name":"www.example.com",""" +
            """"utls":{"enabled":true,"fingerprint":"chrome"}}}"""
        val profile = StoredProfile("nl", "Нидерланды", "VLESS", listOf(StoredOutbound("o-nl", "proxy", "vless", tlsJson)), "o-nl")
        val state = StoredState(profiles = listOf(profile), selectedProfileId = "nl")
        val dir = Files.createTempDirectory("lernet-editor")
        DesktopStore(dir).save(state)
        val controller = DesktopController(DesktopStore(dir))
        val scene = ImageComposeScene(
            860, 760, Density(1f),
            content = theme {
                DesktopProfileEditor(
                    profile,
                    controller.state.value.saved,
                    controller,
                    {},
                    embedded = true,
                    startPage = ProfileProperty.SERVER
                )
            }
        )
        try {
            var t = 0L
            repeat(3) {
                scene.render(t).close()
                t += 500_000_000L
            }
            scene.render(t).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-editor-fingerprint.png").writeBytes(bytes)
                recordFrame("win-editor-fingerprint.png", scene)
            }
            assertThat(texts(scene).joinToString("\n")).contains("Отпечаток TLS")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun journalSelectionUsesOneCloseAndReturnsToTheRequest() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-inspector-journal")))
        val history = listOf(
            LiveConnection(
                "a", "office.example", "192.0.2.1:443", "", "rule", listOf("direct"),
                20, 40, "", "tcp"
            )
        )
        try {
            for (width in listOf(760, 1440)) {
                val docked = width == 1440
                val expanded = mutableStateOf(false)
                val host = DesktopInspectorHost { expanded.value = true }
                val scene = ImageComposeScene(
                    width, 830, Density(1f),
                    content = theme {
                        CompositionLocalProvider(LocalDesktopInspector provides host) {
                            Row(Modifier.fillMaxSize()) {
                                Column(Modifier.weight(1f)) {
                                    Diagnostics(
                                        TunnelSnapshot(TunnelStatus.RUNNING),
                                        CoreDiagnostics(connections = history),
                                        history,
                                        controller
                                    )
                                }
                                DesktopInspector("Сеанс", emptyList(), null, expanded.value, { expanded.value = false }, docked, 320.dp)
                            }
                        }
                    }
                )
                fun render() = repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render().close()
                }
                fun actions(text: String) = nodes(scene).filter { node ->
                    node.config.getOrNull(SemanticsActions.OnClick) != null &&
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text }
                }
                try {
                    render()
                    val caller = actions("office.example").single()
                    caller.config[SemanticsActions.RequestFocus].action!!.invoke()
                    render()
                    caller.config[SemanticsActions.OnClick].action!!.invoke()
                    render()
                    val close = actions("Закрыть").single()
                    assertThat(close.config.getOrNull(SemanticsProperties.TestTag) == "panel_close").isEqualTo(!docked)
                    close.config[SemanticsActions.OnClick].action!!.invoke()
                    render()
                    assertThat(actions("Закрыть")).isEmpty()
                    assertThat(actions("office.example").single().config.getOrNull(SemanticsProperties.Focused)).isTrue()
                } finally {
                    scene.close()
                }
            }
        } finally {
            controller.close()
        }
    }

    @Test
    fun journalWithRows() {
        val dir = Files.createTempDirectory("lernet-journal")
        DesktopStore(dir).save(sample())
        val controller = DesktopController(DesktopStore(dir))
        val now = System.currentTimeMillis()
        val history = listOf(
            LiveConnection(
                "1", "mail.corp.example", "10.0.0.1:443", "chrome.exe", "rule", listOf("proxy"),
                12_000, 480_000, "", "tcp", lastSeenAt = now
            ),
            LiveConnection(
                "2", "bank.example", "10.0.0.2:443", "msedge.exe", "rule", listOf("direct"), 3_000, 52_000, "", "tcp",
                lastSeenAt = now - 4_000
            ),
            LiveConnection(
                "3", "ads.example", "10.0.0.3:443", "Telegram.exe", "rule", listOf("block"), 0, 0, "", "tcp",
                active = false, lastSeenAt = now - 9_000
            ),
            LiveConnection(
                "4", "api.example", "10.0.0.4:443", "", "final", listOf("proxy"), 900, 4_100, "", "udp",
                lastSeenAt = now - 15_000
            ),
        )
        val scene = ImageComposeScene(
            1180, 760, Density(1f),
            content = theme {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Diagnostics(
                        TunnelSnapshot(TunnelStatus.RUNNING), CoreDiagnostics(connections = history), history, controller,
                        initialSelectedId = "1"
                    )
                }
            }
        )
        try {
            var t = 0L
            repeat(3) {
                scene.render(t).close()
                t += 500_000_000L
            }
            scene.render(t).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-journal-rows.png").writeBytes(bytes)
                recordFrame("win-journal-rows.png", scene)
            }
            val all = texts(scene)
            assertThat(all).contains("mail.corp.example")
            // «TCP» допустим только в карточке выбранной строки (как «Вид связи» на телефоне), не в самом списке.
            assertThat(all).contains("Вид связи")
            listOf("Exception", "null.").forEach { word -> assertThat(all.filter { word in it }).isEmpty() }
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun fullChecksRequireFreshConsentAfterAConnectionAndRepeatedNoticesCanBeReadAgain() {
        val dir = Files.createTempDirectory("lernet-probe-confirm")
        val store = DesktopStore(dir)
        store.save(sample().copy(mode = "PROXY"))
        val controller = DesktopController(store)
        val tunnel = mutableStateOf(TunnelSnapshot(TunnelStatus.STOPPED))
        val scene = ImageComposeScene(
            670, 590, Density(1f, 1.35f),
            content = theme {
                DesktopScreen(
                    controller, {}, {},
                    preview = DesktopScreenPreview(
                        tunnel = tunnel.value, runningProfileId = "nl".takeIf { tunnel.value.status == TunnelStatus.RUNNING }
                    ),
                    reducedMotion = true
                )
            }
        )
        fun render() = repeat(8) {
            Snapshot.sendApplyNotifications()
            scene.render().close()
        }
        fun tap(name: String) {
            val control = nodes(scene).firstOrNull {
                it.config.getOrNull(SemanticsActions.OnClick)?.action != null &&
                    (
                        it.config.getOrNull(SemanticsProperties.TestTag) == name ||
                            it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { word -> word.text == name }
                        )
            }
            checkNotNull(control) { "Не найдено: $name" }.config[SemanticsActions.OnClick].action!!.invoke()
            render()
        }
        fun capture(name: String) {
            scene.render().use { image ->
                image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                    File("build/ux-states").apply { mkdirs() }.resolve("windows-$name.png").writeBytes(data.bytes)
                    recordFrame("windows-$name.png", scene)
                }
            }
        }
        try {
            render()
            tap("home_link_check_full")
            assertThat(texts(scene)).contains(LinkCheck.FULL_CONFIRM_TITLE)
            capture("full-probe-consent-135")
            tunnel.value = TunnelSnapshot(TunnelStatus.RUNNING)
            render()
            assertThat(texts(scene)).doesNotContain(LinkCheck.FULL_CONFIRM_TITLE)
            tunnel.value = TunnelSnapshot(TunnelStatus.STOPPED)
            render()
            assertThat(texts(scene)).doesNotContain(LinkCheck.FULL_CONFIRM_TITLE)
            tap("home_link_check_full")
            tap("Отмена")
            assertThat(controller.state.value.probes).isEmpty()
            val message = "Кассета изменилась. Откройте её заново перед удалением."
            repeat(2) { n ->
                controller.showMessage(message)
                render()
                assertThat(texts(scene)).contains(message)
                if (n == 0) capture("notice-135")
                tap("Закрыть")
                assertThat(texts(scene)).doesNotContain(message)
            }
        } finally {
            scene.close()
            controller.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun subscriptionIsInspectableWithoutMountingItAndOpensItsOwnIndependentCopy() {
        val store = DesktopStore(Files.createTempDirectory("lernet-inspect-subscription"))
        val source = "https://provider.example/private-token"
        val initial = sample()
        store.save(
            initial.copy(
                mode = "PROXY", autostart = false, crashGuard = false,
                groups = initial.groups.map { if (it.id == "work") it.copy(subscriptionUrl = source) else it },
                profiles = initial.profiles.map { if (it.groupId == "work") it.copy(subscriptionUrl = source) else it }
            )
        )
        val controller = DesktopController(
            store, networkSignature = { "fixture" }, physicalConnected = { true },
            coreExecutable = { error("Offline review") }, readDiagnostics = { CoreDiagnostics() },
            importer = ImportCoordinator { _, _ -> error("No external HTTP") }
        )
        val scene = ImageComposeScene(
            1240, 800, Density(1f),
            content = theme {
                DesktopScreen(controller, {}, {}, preview = DesktopScreenPreview(), reducedMotion = true)
            }
        )
        try {
            fun render() = repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render().close()
            }
            fun node(tag: String) = nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            fun waitFor(tag: String): SemanticsNode {
                val deadline = System.nanoTime() + 10_000_000_000L
                while (node(tag) == null && System.nanoTime() < deadline) {
                    Thread.sleep(8)
                    render()
                }
                return requireNotNull(node(tag)) { tag }
            }
            fun click(tag: String) {
                check(waitFor(tag).config[SemanticsActions.OnClick].action!!.invoke())
                render()
            }
            render()
            click("library_manage_de")
            assertThat(node("library_profile_edit")).isNull()
            assertThat(texts(scene)).doesNotContain("Удалить конфиг")
            click("library_subscription_profile")
            assertThat(node("profile_name")).isNull()
            click("cfg-subscription-copy")
            click("message_action")
            val field = waitFor("profile_name")
            assertThat(field.config[SemanticsProperties.EditableText].text).contains("Германия")
            assertThat(texts(scene).joinToString()).doesNotContain("private-token")
            val after = store.load()
            assertThat(after.selectedProfileId).isEqualTo("nl")
            assertThat(after.profiles.size).isEqualTo(initial.profiles.size + 1)
            assertThat(after.profiles.last().subscriptionUrl).isNull()
            assertThat(after.profiles.last().groupId).isNull()
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            click("profile_cancel")
            click("library_manage_de")
            click("library_profile_copy")
            waitFor("library_open_copy")
            val recent = store.load()
            assertThat(recent.profiles.size).isEqualTo(after.profiles.size + 1)
            assertThat(recent.selectedProfileId).isEqualTo("nl")
            click("library_open_copy")
            val newest = waitFor("profile_name")
            check(newest.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Своя копия")))
            render()
            waitFor("profile_save")
            val deadline = System.nanoTime() + 10_000_000_000L
            while (node("profile_save")?.config?.contains(SemanticsProperties.Disabled) == true &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(8)
                render()
            }
            click("profile_save")
            val saved = store.load()
            assertThat(saved.profiles.last().id).isEqualTo(recent.profiles.last().id)
            assertThat(saved.profiles.last().name).isEqualTo("Своя копия")
            assertThat(saved.profiles.dropLast(1)).isEqualTo(after.profiles)
            assertThat(saved.selectedProfileId).isEqualTo("nl")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun editorAndSettingsOpenInsideTheWorkspaceAndNarrowPanelsKeepTheirOwnEdges() {
        val dir = Files.createTempDirectory("lernet-workspace-frame")
        val store = DesktopStore(dir)
        val state = sample()
        val dns = """{"servers":[{"type":"tls","tag":"main","server":"192.0.2.53","server_port":853},""" +
            """{"type":"udp","tag":"backup","server":"192.0.2.54"}],"final":"main"}"""
        store.save(
            state.copy(
                mode = "PROXY",
                profiles = state.profiles.map { if (it.id == "nl") it.copy(dnsJson = dns, dnsPolicy = "PROFILE") else it }
            )
        )
        val controller = DesktopController(store)
        try {
            for (width in listOf(1280, 690)) {
                val scene = ImageComposeScene(
                    width, 800, Density(1f),
                    content = theme {
                        CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                            DesktopScreen(
                                controller, {}, {}, preview = DesktopScreenPreview(), showSidebarBrand = false,
                                topChrome = { DesktopModeTabs(false, {}, reducedMotion = true, showBrand = true) }
                            )
                        }
                    }
                )
                fun frame() {
                    repeat(6) {
                        Snapshot.sendApplyNotifications()
                        scene.render().close()
                    }
                }
                fun click(id: String) {
                    val node = nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                        ?: nodes(scene).firstOrNull { n ->
                            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == id } &&
                                n.config.getOrNull(SemanticsActions.OnClick) != null
                        }
                    checkNotNull(node) { "Не найдено: $id" }.config[SemanticsActions.OnClick].action!!
                        .invoke()
                    frame()
                }
                fun type(field: String, value: String) {
                    val node = nodes(scene).first {
                        (
                            it.config.getOrNull(SemanticsProperties.TestTag) == field ||
                                field in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                            ) &&
                            it.config.getOrNull(SemanticsActions.SetText) != null
                    }
                    check(node.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
                    frame()
                }
                fun capture(name: String) {
                    scene.render().use { image ->
                        image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                            File("build/ux-states").apply { mkdirs() }.resolve("workspace-$width-$name.png").writeBytes(data.bytes)
                            recordFrame("workspace-$width-$name.png", scene)
                        }
                    }
                }
                try {
                    frame()
                    if (width < 780) {
                        click("library_open")
                        assertThat(texts(scene)).contains("Работа")
                        capture("library")
                    }
                    click("library_manage_nl")
                    capture("service")
                    click("Изменить конфиг")
                    assertThat(texts(scene)).contains("Свойства профиля")
                    capture("editor")
                    for (page in ProfileProperty.entries.drop(1)) {
                        click("profile_open_" + page.screenId)
                        assertThat(texts(scene)).contains(page.title)
                        capture(page.screenId)
                        click("‹")
                    }
                    assertThat(texts(scene)).contains("Закрыть")
                    type("profile_name", "Не сохранено")
                    click("top_settings")
                    assertThat(texts(scene)).contains("Выйти из редактора?")
                    capture("editor-keep")
                    click("Продолжить правку")
                    assertThat(
                        nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "profile_name" }
                            .config[SemanticsProperties.EditableText].text
                    ).isEqualTo("Не сохранено")
                    click("top_settings")
                    click("Выйти")
                    assertThat(controller.state.value.saved.profiles.first().name).isEqualTo("Нидерланды")
                    capture("settings")
                    for (page in SettingPanel.entries) {
                        click("settings_open_" + page.screenId)
                        capture("settings-" + page.screenId)
                        if (page == SettingPanel.LOGGING) {
                            type(SettingsWords.JOURNAL_LIMIT, "7")
                            click(SettingsWords.APPLY)
                            assertThat(texts(scene)).contains(SettingsWords.JOURNAL_CONFIRM_TITLE)
                            capture("settings-journal-confirm")
                            click("Отмена")
                            assertThat(controller.state.value.saved.journalMaxMb).isEqualTo(state.journalMaxMb)
                            if (width == 690) {
                                val blocked = Files.createDirectory(store.workDirectory().resolve("session.log"))
                                try {
                                    controller.tunnel.logDiagnostic("проверка записи")
                                    frame()
                                    assertThat(texts(scene).any { it.startsWith("Часть журнала не удалось записать") }).isTrue()
                                    capture("settings-journal-incomplete")
                                } finally {
                                    Files.delete(blocked)
                                }
                            }
                        }
                        if (page == SettingPanel.APPEARANCE) {
                            click("Механика органов управления")
                            click("home_profile_change")
                            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "dns_ipv4_3" }).isTrue()
                            capture("settings-practice")
                            click("Готово")
                        }
                        click("settings_back")
                    }
                    assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
                } finally {
                    scene.close()
                }
            }
        } finally {
            controller.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun importDialog() {
        val scene = ImageComposeScene(
            720, 640, Density(1f),
            content = theme {
                ImportDialog(
                    StoredState(), {}, download = { error("Offline review") },
                    save = { _, _, _ -> error("Read only") }, restore = { _, _ -> error("Read only") }
                )
            }
        )
        try {
            var clock = 0L
            repeat(2) {
                scene.render(clock).close()
                clock += 500_000_000L
            }
            scene.render(clock).use { image ->
                val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
                File("build/ux-states").apply { mkdirs() }.resolve("win-import.png").writeBytes(bytes)
                recordFrame("win-import.png", scene)
            }
            val shown = texts(scene)
            assertThat(shown).contains(ImportWords.NAME)
            assertThat(shown).contains(ImportWords.FROM_QR)
            assertThat(shown).contains(ImportWords.CHIP_VLESS)
        } finally {
            scene.close()
        }
    }
}
