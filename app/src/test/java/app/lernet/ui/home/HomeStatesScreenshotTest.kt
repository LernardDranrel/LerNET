package app.lernet.ui.home

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.ConnectionCause
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.EngineCleanup
import app.lernet.engine.FailoverBanner
import app.lernet.engine.RunMode
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.LinkHold
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunIdentity
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.StatusWords
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.settings.AppSettings
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.LocalWorkspaceStatus
import app.lernet.ui.nav.SessionInspectorDrawer
import app.lernet.ui.nav.StatusStrip
import app.lernet.ui.nav.VpnSectionBar
import app.lernet.ui.nav.stripStatus
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every home state on a phone, saved for the review in build/reports/ui/states/. Tall variants show the whole scroll. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeStatesScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun profile(id: String, name: String) = Profile(
        id = id, name = name, createdAtEpochMs = 0, updatedAtEpochMs = 0, source = ProfileSource.VLESS,
        selectedOutboundId = "main", outbounds = emptyList(), subscriptionUrl = null, lastRefreshEpochMs = null,
    )

    private val nl = profile("nl", "Нидерланды")
    private val de = profile("de", "Германия")
    private val fi = profile("fi", "Финляндия")
    private val solo = profile("solo", "Личный")

    // The same data as DesktopStatesRenderTest (Windows), so the pairs of screenshots compare honestly.
    private val group = Group("work", "Работа", listOf("nl", "de"), autoFailover = true)
    private val home = Group("home", "Дом", listOf("fi"))

    private fun base(snapshot: ConnectionSnapshot, probes: Map<String, ProfileProbe> = emptyMap()) = HomeUiState(
        snapshot = snapshot, activeProfile = nl, profiles = listOf(nl, de, fi, solo), groups = listOf(group, home),
        engineAvailable = true, loading = false, probes = probes,
    )

    /** «Сервер: отвечает · 38 мс», «Интернет через VPN: работает · 142 мс» — on both platforms. */
    private val good = mapOf("nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelMs = 142, tunnelChecked = true))

    private fun render(name: String, state: HomeUiState) {
        var sampleTime = System.currentTimeMillis()
        val meter = SessionTrail { sampleTime }
        rule.setContent {
            LerNetTheme {
                val snapshot = state.snapshot
                val readings = state.selectedPathEvidence().readings(snapshot.waitingForNetwork)
                SessionInspectorDrawer("Проверка пути", readings, onReport = null, onJournal = {}) {
                    CompositionLocalProvider(LocalWorkspaceStatus provides stripStatus(snapshot, state.activeProfile?.name, null)) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                                HomeScreen(
                                    state = state,
                                    onIntent = {},
                                    navigation = HomeNavigation(
                                        HomeLibraryNavigation({}, onOpenRoutes = {}),
                                        onOpenSettings = {},
                                        onOpenDiag = {},
                                        onOpenExpert = {},
                                        onOpenNetwork = {},
                                    ),
                                    readings = HomeReadings({}, sessionTrail = meter),
                                )
                            }
                            if (state.profiles.isNotEmpty()) {
                                VpnSectionBar(
                                    Dest.Home,
                                    canOpenRules = homeRouteOwnerId(state) != null
                                ) {}
                            }
                        }
                    }
                }
            }
        }
        if (name == "phone-connected" || name == "phone-connected-full") {
            rule.runOnIdle {
                sampleTime = System.currentTimeMillis() - 1_000
                val s = state.snapshot
                meter.record(
                    VpnStatus.ONLINE, "nl", 1L,
                    s.uplinkTotal - s.uplinkBps, s.downlinkTotal - s.downlinkBps
                )
                sampleTime += 1_000
                meter.record(VpnStatus.ONLINE, "nl", 1L, s.uplinkTotal, s.downlinkTotal)
            }
            rule.onNodeWithTag("session_meter").assertIsDisplayed()
            if (name == "phone-connected") rule.onNodeWithText("↓ 50 КБ/с").assertIsDisplayed()
        }
        save(name)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val file = File("build/reports/ui/states/$name.png")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val texts = texts()
        val outsideDns = texts(excludeDns = true)
        listOf("TCP", "HTTPS").forEach { word -> assertThat(outsideDns.filter { word in it }).isEmpty() }
        listOf("B/s", "KiB", "Exception", "null.", "хоп").forEach { word ->
            assertThat(texts.filter { word in it }.map { "$name: $it" }).isEmpty()
        }
        // One action per state: «Выключить VPN» replaces the «Отключить» caption, «Повторить» replaces «Подключить».
        if ("Выключить VPN" in texts) assertThat(texts.filter { it == "Отключить" }.map { "$name: $it" }).isEmpty()
        if ("Повторить" in texts) assertThat(texts.filter { it == "Подключить" }.map { "$name: $it" }).isEmpty()
    }

    private fun texts(excludeDns: Boolean = false): List<String> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> =
            if (excludeDns && node.config.getOrNull(SemanticsProperties.TestTag) == "profile_dns_plan") {
                emptyList()
            } else {
                listOf(node) + node.children.flatMap(::flatten)
            }
        return flatten(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-mdpi")
    fun aConfirmedReplyOutweighsAnOldHopFailureButNeverAConfirmedTunnelOutage() {
        val online = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "nl", reachability = TunnelReachability.VERIFIED
        )
        val snapshot = mutableStateOf(online.copy(channel = ChannelHealth.HOP_LOST))
        var openings = 0
        rule.setContent {
            LerNetTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                    HomeScreen(
                        base(snapshot.value, good),
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                            onOpenExpert = {},
                            onCheckSite = { openings++ },
                        ),
                        HomeReadings({}),
                    )
                }
            }
        }
        val tool = rule.onNodeWithTag("site_check_open").assertIsDisplayed()
        val menu = rule.onNodeWithTag("home_console_menu").assertIsDisplayed()
        assertThat(tool.fetchSemanticsNode().boundsInRoot.right).isAtMost(menu.fetchSemanticsNode().boundsInRoot.left)
        tool.performTouchInput { click(center) }
        assertThat(openings).isEqualTo(1)
        for (channel in listOf(ChannelHealth.HOP_LOST, ChannelHealth.HOP_DOWN, ChannelHealth.DATA_STALLED)) {
            rule.runOnIdle { snapshot.value = online.copy(channel = channel) }
            rule.onAllNodesWithText(VpnStatus.ONLINE.text)[0].assertIsDisplayed()
        }
        save("android-home-site-320-150")
        rule.runOnIdle { snapshot.value = online.copy(channel = ChannelHealth.TUNNEL_DEAD) }
        rule.onAllNodesWithText(VpnStatus.NO_REPLY.text)[0].assertIsDisplayed()
        rule.runOnIdle { snapshot.value = snapshot.value.copy(waitingForNetwork = true) }
        rule.onAllNodesWithText(VpnStatus.WAITING_NETWORK.text)[0].assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w720dp-h360dp-land-mdpi")
    fun aShortPhoneKeepsThePowerAndFolderInReachAtLargeType() = checkLandscapePanel("android-home-land-150")

    @Test
    @Config(qualifiers = "w600dp-h320dp-land-mdpi")
    fun aSmallLandscapePhoneKeepsThePowerInReachAtLargeType() = checkLandscapePanel("android-home-land-600-150")

    private fun checkLandscapePanel(name: String) {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val idle = base(ConnectionSnapshot.idle()).copy(
            groups = listOf(group.copy(connection = policy), home),
            settings = AppSettings(selectedFolderId = "work", activeProfileId = "nl")
        )
        val intents = mutableListOf<HomeIntent>()
        var changes = 0
        var checks = 0
        rule.setContent {
            LerNetTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                            HomeScreen(
                                idle,
                                { intents.add(it) },
                                HomeNavigation(
                                    HomeLibraryNavigation(
                                        { changes++ },
                                        onOpenConfig = {},
                                        onOpenRoutes = {},
                                    ),
                                    onOpenSettings = {},
                                    onOpenDiag = {},
                                    onOpenExpert = {},
                                    onOpenNetwork = {},
                                    onCheckSite = { checks++ },
                                ),
                                HomeReadings({}),
                            )
                        }
                        VpnSectionBar(Dest.Home, canOpenRules = true) {}
                    }
                }
            }
        }
        save(name)
        val power = rule.onNodeWithTag("console_socket", useUnmergedTree = true)
        val bounds = power.fetchSemanticsNode().boundsInRoot
        assertThat(bounds.width).isAtLeast(92f)
        assertThat(bounds.height).isWithin(1f).of(bounds.width)
        val control = rule.onNodeWithTag("console_action", true).fetchSemanticsNode()
        assertThat(control.boundsInRoot.height).isWithin(1f).of(control.size.height.toFloat())
        power.performTouchInput { click(center) }
        rule.runOnIdle { assertThat(intents).containsExactly(HomeIntent.ToggleConnect) }
        rule.onNodeWithTag("home_profile_change").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        rule.runOnIdle {
            assertThat(changes).isEqualTo(1)
            assertThat(checks).isEqualTo(0)
        }
    }

    @Test
    fun off() = render("phone-off", base(ConnectionSnapshot.idle()))

    @Test fun inspectorShowsACompletedDirectFailureOnTheMountedCassette() {
        render("phone-off-tested", base(ConnectionSnapshot.idle(), mapOf("nl" to ProfileProbe(reachable = false))))
        rule.onNode(hasTestTag("session_inspector") and hasClickAction()).performTouchInput { click(center) }
        rule.onNodeWithText("Сервер не отвечает").assertIsDisplayed()
        rule.onNodeWithTag("evidence_Сервер VPN").performTouchInput { click(center) }
        rule.onNodeWithText("При последней прямой проверке выбранного конфига ответ не получен.").assertIsDisplayed()
        save("phone-inspector-tested-failure")
    }

    @Test
    fun connecting() = render(
        "phone-connecting",
        base(ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTING, activeProfileId = "nl"))
    )

    @Test fun checkingAtAtlasViewport() = renderAtlasTransition("checking", VpnStatus.CHECKING)

    @Test fun timeoutAtAtlasViewport() = renderAtlasTransition("timeout", VpnStatus.NO_REPLY) {
        it.copy(reachability = TunnelReachability.NO_REPLY)
    }

    @Test fun offlineAtAtlasViewport() = renderAtlasTransition("offline", VpnStatus.WAITING_NETWORK) {
        it.copy(waitingForNetwork = true)
    }

    @Test fun stoppingAtAtlasViewport() = renderAtlasTransition("stopping", VpnStatus.STOPPING) {
        it.copy(cleanup = EngineCleanup.STOPPING)
    }

    @Test fun failedStopAtAtlasViewport() = renderAtlasTransition("stopFailed", VpnStatus.STOP_FAILED) {
        it.copy(cleanup = EngineCleanup.UNCONFIRMED)
    }

    private fun renderAtlasTransition(
        key: String,
        expected: VpnStatus,
        change: (ConnectionSnapshot) -> ConnectionSnapshot = { it }
    ) {
        val running = ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, activeProfileId = "nl")
        render("atlas-profile-$key", base(change(running), good))
        rule.onAllNodesWithText(expected.text, substring = true)[0].assertIsDisplayed()
    }

    @Test
    fun connected() = render(
        "phone-connected",
        base(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38,
                reachability = TunnelReachability.VERIFIED,
                uplinkBps = 2048, downlinkBps = 51_200, uplinkTotal = 120_000, downlinkTotal = 2_400_000
            ),
            mapOf("nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelMs = 142, tunnelChecked = true)),
        )
    )

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun connectedWholeScroll() = render(
        "phone-connected-full",
        base(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38,
                reachability = TunnelReachability.VERIFIED
            ),
            good,
        )
    )

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun offWholeScroll() = render("phone-off-full", base(ConnectionSnapshot.idle(), good))

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun connectingWholeScroll() = render(
        "phone-connecting-full",
        base(ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTING, activeProfileId = "nl"), good)
    )

    @Test fun holdingOnPhone() = showFailover("phone-holding")

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun holdingWholeScroll() = showFailover("phone-holding-full")

    private fun showFailover(name: String) {
        val now = System.currentTimeMillis()
        val report = FailoverReport(
            "Работа",
            listOf(
                // The same attempts as the Windows pair (DesktopStatesRenderTest.holding).
                FailoverAttempt("Нидерланды", "сервер отвечает, но трафик через него не идёт", now - 60_000),
                FailoverAttempt("Германия", "нет ответа · время истекло", now - 30_000)
            ),
            "30 с"
        )
        render(
            name,
            base(
                ConnectionSnapshot.idle().copy(
                    state = ConnectionState.RECONNECTING,
                    activeProfileId = "nl", tried = report
                )
            ).copy(skippedRules = listOf("Блокнот на работе"))
        )
    }

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun jammedWholeScroll() = render(
        "phone-hold-jammed-full",
        base(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38,
                hold = LinkHold.JAMMED
            ),
            mapOf("nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelChecked = true)),
        )
    )

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun allSilentWholeScroll() = render(
        "phone-hold-silent-full",
        base(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38,
                hold = LinkHold.ALL_SILENT, nextCheckAtMs = System.currentTimeMillis() + 95_000
            ),
            mapOf("nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelChecked = true)),
        )
    )

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun aVerifiedReserveGetsItsOwnCountdownBeforeTheSourceChanges() {
        val deadline = System.nanoTime() / 1_000_000L + 53_000L
        val live = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "de", hold = LinkHold.JAMMED,
            reserveNotBeforeMs = deadline
        )
        val ready = base(live).copy(
            activeProfile = de, settings = AppSettings(selectedFolderId = "work", activeProfileId = "de")
        )
        assertThat(live.vpnStatus).isEqualTo(VpnStatus.RESERVE_WAIT)
        assertThat(live.copy(waitingForNetwork = true).vpnStatus).isEqualTo(VpnStatus.WAITING_NETWORK)
        render("phone-reserve-interval", ready)
        rule.onNodeWithText("Резерв ответил").assertIsDisplayed()
        rule.onNodeWithText("Смена через", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("console_socket", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun aWorkingReplacementIsVisibleAtOnceOnAShortPhone() {
        val live = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38,
            reachability = TunnelReachability.VERIFIED, banner = FailoverBanner("Германия", "Нидерланды", "Работа")
        )
        val ready = base(live, good).copy(settings = AppSettings(selectedFolderId = "work", activeProfileId = "nl"))
        render("phone-reserve-active", ready)
        rule.onNodeWithText("Работает резерв").assertIsDisplayed()
        rule.onNodeWithTag("console_socket", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("home_reserve").performTouchInput { click(center) }
        rule.onNodeWithText("Резерв отвечает").assertIsDisplayed()
        rule.onNodeWithTag("home_failover_dismiss").assertIsDisplayed()
        save("phone-reserve-details")
    }

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun budgetWaitWholeScroll() = render(
        "phone-budget-wait-full",
        base(
            ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38),
            mapOf("nl" to ProfileProbe(running = true, tcpMs = 38, reachable = true, budgetWaitMs = 42_000)),
        )
    )

    @Test
    @Config(qualifiers = "w320dp-h596dp-xhdpi")
    fun theVpnTabOpensTheActualOwnerWhileKeepingTheCassetteInspectable() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val idle = base(ConnectionSnapshot.idle()).copy(
            groups = listOf(group.copy(connection = policy), home),
            settings = AppSettings(selectedFolderId = "work", activeProfileId = "nl")
        )
        val state = mutableStateOf(idle)
        val intents = mutableListOf<HomeIntent>()
        var opened = 0
        val owner = mutableStateOf<ExpertControl?>(
            ExpertControl(PultStatus.WORKING, false, 17) { opened++ }
        )
        rule.setContent {
            LerNetTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides
                        Density(density.density, 1.5f)
                ) {
                    HomeScreen(
                        state.value,
                        { intents.add(it) },
                        HomeNavigation(
                            HomeLibraryNavigation({}, onOpenConfig = {}, onOpenRoutes = {}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                            onOpenExpert = {},
                            onOpenNetwork = {},
                        ),
                        HomeReadings({}),
                        expertControl = owner.value,
                    )
                }
            }
        }
        rule.onNodeWithText("Своя схема работает").assertIsDisplayed()
        rule.onNodeWithTag("home_profile_change").assertDoesNotExist()
        rule.onNodeWithTag("console_socket").assertDoesNotExist()
        save("android-home-expert-owner-320")
        rule.onNodeWithTag("open-expert-console").performScrollTo().performClick()
        rule.runOnIdle { assertThat(opened).isEqualTo(1) }
        rule.onNodeWithText("Boost · не запущен").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("home_profile_details").performScrollTo().performClick()
        rule.onNodeWithText("Обычный режим · не запущен").assertIsDisplayed()
        rule.onNodeWithTag("cassette_close").performClick()
        rule.runOnIdle {
            assertThat(intents).isEmpty()
            state.value = idle.copy(activeProfile = null, profiles = emptyList(), groups = emptyList())
        }
        rule.onNodeWithTag("home_no_configs").assertExists()
        rule.onNodeWithTag("open-expert-console").performScrollTo().performClick()
        save("android-empty-expert-owner-320")
        rule.runOnIdle {
            assertThat(opened).isEqualTo(2)
            owner.value = null
            state.value = idle
        }
        rule.onNodeWithTag("open-expert-console").assertDoesNotExist()
        rule.onNodeWithTag("console_socket").assertExists()
        rule.onNodeWithTag("home_profile_change").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Boost · при старте").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertThat(intents).isEmpty() }
    }

    @Test fun aRestoredSimpleSessionSupersedesTheFailedStartUnlessTheExpertTunStillExists() {
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED, activeProfileId = "nl",
            reachability = TunnelReachability.VERIFIED
        )
        val failed = ExpertRuntimeState(
            saved = NetworkPolicy(),
            phase = ExpertSessionPhase.FAILED,
            desiredEnabled = true,
        )
        rule.setContent {
            LerNetTheme {
                val restored = stripStatus(session, nl.name, failed)
                val unconfirmed = stripStatus(session, nl.name, failed.copy(tun = TunIdentity("held")))
                Text("${restored.tone} · ${restored.text} / ${unconfirmed.tone}")
            }
        }
        val normal = StatusWords.connected(nl.name, session.dnsOk)
        rule.onNodeWithText("OK · $normal / BAD").assertIsDisplayed()
    }

    /** The strip above every secondary screen in the hold states added by the resilience branch. */
    @Test
    fun holdStrips() {
        val snapshots = listOf(
            ConnectionSnapshot.idle().copy(state = ConnectionState.CONNECTED, activeProfileId = "nl", dnsOk = true),
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl",
                hold = LinkHold.JAMMED
            ),
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl",
                hold = LinkHold.ALL_SILENT
            ),
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.RECONNECTING, activeProfileId = "nl",
                tried = FailoverReport("Работа", emptyList(), "30 с")
            ),
        )
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(
                            Dp(12f)
                        ),
                    ) {
                        snapshots.forEach { snap ->
                            StatusStrip(stripStatus(snap, "Нидерланды", null), onClick = {})
                        }
                    }
                }
            }
        }
        save("phone-strips-hold")
        val texts = texts()
        assertThat(texts).contains("Ответы задерживаются · держим подключение")
        assertThat(texts).contains("Серверы не отвечают · проверим снова")
        assertThat(texts).contains("Нет связи · ищем выход")
    }

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun failedWholeScroll() = render(
        "phone-error-full",
        base(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.FAILED, activeProfileId = "nl",
                cause = ConnectionCause.DialFailure("dial tcp 203.0.113.5:443: connect: connection refused")
            ),
            // The same checks as the Windows pair (win-error-wide): the server answered the last check.
            mapOf("nl" to ProfileProbe(tcpMs = 38, reachable = true))
        )
    )

    @Test
    fun failedTimeout() {
        render(
            "phone-error-timeout",
            base(
                ConnectionSnapshot.idle().copy(
                    state = ConnectionState.FAILED, activeProfileId = "nl", cause = ConnectionCause.DialTimeout(15)
                )
            )
        )
        rule.onNodeWithTag("home_problem").performTouchInput { click(center) }
        rule.onNodeWithText("Повторить").assertIsDisplayed()
        save("phone-error-explained")
    }

    @Test
    @Config(qualifiers = "w390dp-h2000dp-xxhdpi")
    fun proxyConnectedWholeScroll() = render(
        "phone-proxy-connected-full",
        base(
            ConnectionSnapshot.idle().copy(
                state = ConnectionState.CONNECTED, activeProfileId = "nl", serverTcpMs = 38,
                mode = RunMode.PROXY
            ),
            mapOf("nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelMs = 142, tunnelChecked = true)),
        ).copy(
            settings = AppSettings(mode = RunMode.PROXY),
            proxyAccess = LocalProxyAccess(2080, "lernet-a1b2", "Xk29-fixture-password-7")
        )
    )

    @Test
    fun noConfigs() = render("phone-no-configs", HomeUiState(engineAvailable = true, loading = false))

    @Test
    fun drawer() {
        // The drawer has an endless animation; time is advanced by hand so the rule does not wait for it to stop.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box {
                        ConfigDrawer(
                            DrawerCatalog(
                                // The same configs, folders and checks as the Windows column (DesktopStatesRenderTest.goodProbes).
                                profiles = listOf(nl, de, fi, solo),
                                groups = listOf(group, home),
                                activeProfileId = "nl",
                                probes = mapOf(
                                    "nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelMs = 142, tunnelChecked = true),
                                    "de" to ProfileProbe(tcpMs = 51, reachable = true),
                                    "fi" to ProfileProbe(tcpMs = null, reachable = false)
                                ),
                            ),
                            actions = idleDrawerActions,
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.onNodeWithTag("library_expand_work", useUnmergedTree = true).performClick()
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithText(nl.name).assertIsDisplayed()
        save("phone-drawer")
    }

    @Test
    fun drawerWithSubscription() {
        rule.mainClock.autoAdvance = false
        val subUrl = "https://example.com/sub"
        val sg = profile("sg", "Сингапур").copy(subscriptionUrl = subUrl)
        val jp = profile("jp", "Токио").copy(subscriptionUrl = subUrl)
        val sub = Group("sub", "Подписка · example.com", listOf("sg", "jp"), autoFailover = true, subscriptionUrl = subUrl)
        rule.setContent {
            LerNetTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box {
                        ConfigDrawer(
                            DrawerCatalog(
                                listOf(nl, de, fi, solo, sg, jp),
                                groups = listOf(group, home, sub),
                                activeProfileId = "nl",
                                probes = mapOf(
                                    "nl" to ProfileProbe(tcpMs = 38, reachable = true, tunnelMs = 142, tunnelChecked = true),
                                    "de" to ProfileProbe(tcpMs = 51, reachable = true),
                                    "fi" to ProfileProbe(tcpMs = null, reachable = false),
                                    "sg" to ProfileProbe(tcpMs = 64, reachable = true),
                                    "jp" to ProfileProbe(tcpMs = 91, reachable = true),
                                ),
                            ),
                            actions = idleDrawerActions,
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        // Expand subscription folder so configs show in the VPN drawer shot.
        rule.onNodeWithTag("library_expand_sub", useUnmergedTree = true).performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText(sg.name).assertIsDisplayed()
        save("phone-drawer-subscription")
    }
}
