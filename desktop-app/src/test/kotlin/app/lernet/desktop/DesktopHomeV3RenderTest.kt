package app.lernet.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.ui.controls.EndpointObservation
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopHomeV3RenderTest : HomeRenderFixture() {
    @Test
    fun `path inspector uses only the source and stage that were measured`() {
        val saved = StoredState(selectedProfileId = "office")
        val state = DesktopUiState(
            saved = saved,
            probes = mapOf(
                "office" to ProbeResult(message = "Соединение отклонено", noResponse = true),
                "reserve" to ProbeResult(latencyMs = 37),
            )
        )
        assertThat(state.inspectorEndpoint(null)).isEqualTo(EndpointObservation.NoAnswer("Соединение отклонено"))
        assertThat(state.inspectorEndpoint("reserve")).isEqualTo(EndpointObservation.Answer(37))
        assertThat(state.inspectorEndpoint("unknown")).isNull()
        val swapped = state.copy(saved = saved.copy(selectedProfileId = "reserve"))
        assertThat(swapped.inspectorEndpoint(null)).isEqualTo(EndpointObservation.Answer(37))

        fun observation(probe: ProbeResult) = state.copy(probes = mapOf("office" to probe)).inspectorEndpoint(null)
        assertThat(observation(ProbeResult())).isNull()
        assertThat(observation(ProbeResult(message = "Подключение изменилось · повторите проверку"))).isNull()
        assertThat(observation(ProbeResult(message = "Нет выбранного сервера"))).isNull()
        assertThat(observation(ProbeResult(checking = true))).isEqualTo(EndpointObservation.Checking)
        assertThat(observation(ProbeResult(budgetWaitMs = 500))).isEqualTo(EndpointObservation.Checking)
        assertThat(observation(ProbeResult(latencyMs = 126, latencyIsEndToEnd = true))).isNull()
        assertThat(observation(ProbeResult(checking = true, latencyIsEndToEnd = true))).isNull()
        val udp = ProbeResult(message = "UDP-конфиг заранее не проверить", directCheckUnavailable = true)
        assertThat(observation(udp)).isNull()
        assertThat(configCheckLine(udp)?.tone).isEqualTo(ConfigCheckWords.Tone.NEUTRAL)
    }

    @Test fun linkCardTracksTheRunningMemberAndDistinguishesZeroFromMissingCounters() {
        val selected = sample().copy(mode = "PROXY", selectedFolderId = "work")
        val store = DesktopStore(Files.createTempDirectory("lernet-link-card"))
        store.save(selected)
        val state = mutableStateOf(VpnStatus.ONLINE)
        val attempt = mutableStateOf(8L)
        val probe = mutableStateOf(ProbeResult(latencyMs = 37))
        var now = 100_000L
        val samples = SessionTrail { now }
        fun sample(up: Long, down: Long) {
            now += 1_000
            samples.record(state.value, "de", attempt.value, up, down)
        }
        sample(0, 0)
        sample(2_048L, 3_072L)
        DesktopController(store).use { controller ->
            val scene = linkScene(controller, selected, state, attempt, probe, samples)
            try {
                fun find(node: SemanticsNode, predicate: (SemanticsNode) -> Boolean): SemanticsNode? =
                    if (predicate(node)) node else node.children.firstNotNullOfOrNull { find(it, predicate) }
                fun node(predicate: (SemanticsNode) -> Boolean) = checkNotNull(
                    scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode, predicate) }
                )
                fun body(): String {
                    settle(scene)
                    fun collect(node: SemanticsNode): List<String> =
                        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::collect)
                    return collect(node { it.config.getOrNull(SemanticsProperties.TestTag) == "home_link_card" }).joinToString(" ")
                }
                val first = body()
                assertThat(first).contains("↑ 2 КБ/с ↓ 3 КБ/с")
                assertThat(first).contains("Интернет через прокси")
                assertThat(first).contains("отвечает · 37 мс")
                assertThat(first).doesNotContain("751 мс")
                assertThat(first).contains("Проверить выход")
                assertThat(first).doesNotContain("Полная проверка")
                val scroll = node {
                    it.config.contains(SemanticsActions.ScrollBy) &&
                        it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
                }
                checkNotNull(scroll.config[SemanticsActions.ScrollBy].action).invoke(0f, 10_000f)
                shot(scene, "windows-home-link-proxy-narrow")
                sample(2_048L, 3_072L)
                assertThat(body()).contains("↑ 0 Б/с ↓ 0 Б/с")
                samples.interruptSample()
                assertThat(body()).doesNotContain("Б/с")
                sample(2_048L, 4_096L)
                assertThat(body()).doesNotContain("Б/с")
                sample(2_048L, 5_120L)
                assertThat(body()).contains("↑ 0 Б/с ↓ 1 КБ/с")
                probe.value = ProbeResult(latencyIsEndToEnd = true, tunnelLatencyMs = 1486L, liveAttempt = attempt.value)
                assertThat(body()).contains("1486 мс")
                attempt.value++
                assertThat(body()).doesNotContain("1486 мс")
                assertThat(body()).doesNotContain("Б/с")
                probe.value = ProbeResult(message = "Кассета изменилась")
                assertThat(body()).doesNotContain("нет ответа")
                probe.value = ProbeResult(noResponse = true)
                assertThat(body()).contains("нет ответа")
                state.value = VpnStatus.WAITING_NETWORK
                assertThat(body()).doesNotContain("нет ответа")
                assertThat(body()).doesNotContain("19 мс")
                assertThat(body()).contains("Ждём сеть")
                assertThat(body()).doesNotContain("Проверить выход")
                assertThat(body()).contains("Когда сеть вернётся")
                shot(scene, "windows-home-link-waiting")
            } finally {
                scene.close()
            }
        }
    }

    @Test fun theLiveProxyOpensWithThePasswordMaskedAndClosesWhenCredentialsRotate() {
        val selected = sample().copy(mode = "PROXY")
        val first = LocalProxyAccess(2080, "test", "synthetic-password")
        val access = mutableStateOf<LocalProxyAccess?>(first)
        var copied = ""
        val capture: (String) -> Boolean = {
            copied = it
            true
        }
        val store = DesktopStore(Files.createTempDirectory("lernet-proxy-details"))
        store.save(selected)
        DesktopController(store).use { controller ->
            val scene = ImageComposeScene(
                716, 730, Density(1f, 1.25f),
                content = theme {
                    CompositionLocalProvider(LocalUserCopy provides capture) {
                        ProfileHome(
                            controller,
                            HomeConnection(
                                selected,
                                tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                                vpn = VpnStatus.ONLINE,
                                probes = emptyMap(),
                                tunnelLatencyMs = null,
                                trace = TraceSnapshot(),
                            ),
                            evidence = HomeEvidence(
                                localProxy = access.value,
                                tried = null,
                                diagnostics = CoreDiagnostics(),
                            ),
                            navigation = HomeCommands(onOpenRules = {}),
                            library = HomeLibraryActions(onImport = {}, reducedMotion = true),
                        )
                    }
                }
            )
            try {
                settle(scene)
                clickTag(scene, "home_proxy_access")
                shot(scene, "windows-home-proxy-access")
                assertThat(texts(scene).joinToString()).doesNotContain(first.password)
                clickTag(scene, "proxy_copy_password")
                assertThat(copied).isEqualTo(first.password)
                assertThat(texts(scene).joinToString()).doesNotContain(first.password)
                clickTag(scene, "proxy_reveal")
                assertThat(texts(scene).joinToString()).contains(first.password)
                access.value = LocalProxyAccess(2080, "test", "replacement")
                settle(scene)
                assertThat(texts(scene).joinToString()).doesNotContain(first.password)
                assertThat(texts(scene)).doesNotContain("Текущий прокси")
                clickTag(scene, "home_proxy_access")
                assertThat(texts(scene).joinToString()).doesNotContain("replacement")
                clickTag(scene, "home_proxy_done")
                access.value = null
                settle(scene)
                assertThat(texts(scene)).doesNotContain("Доступ к прокси")
            } finally {
                scene.close()
            }
        }
    }

    @Test fun aVerifiedReserveGetsItsOwnCountdownWithoutHidingStopOrTheActiveExit() {
        val selected = sample().copy(selectedProfileId = "de", selectedFolderId = "work")
        val store = DesktopStore(Files.createTempDirectory("lernet-home-reserve"))
        store.save(selected)
        val deadline = System.nanoTime() / 1_000_000L + 53_000L
        val status = mutableStateOf(VpnStatus.RESERVE_WAIT)
        val due = mutableStateOf<Long?>(deadline)
        DesktopController(store).use { controller ->
            val scene = ImageComposeScene(
                690, 710, Density(1f, 1.25f),
                content = theme {
                    ProfileHome(
                        controller,
                        HomeConnection(
                            selected,
                            tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                            vpn = status.value,
                            probes = emptyMap(),
                            tunnelLatencyMs = null,
                            trace = TraceSnapshot(),
                            runningProfileId = selected.selectedProfileId,
                        ),
                        evidence = HomeEvidence(
                            localProxy = null,
                            tried = null,
                            diagnostics = CoreDiagnostics(),
                            reserveNotBeforeMs = due.value,
                        ),
                        navigation = HomeCommands(onOpenRules = {}),
                        library = HomeLibraryActions(onImport = {}, reducedMotion = true),
                        session = homeSessionReadings(controller, pathReading = PathReading.Waiting(49)),
                    )
                }
            )
            try {
                shot(scene, "windows-home-reserve-interval")
                assertThat(texts(scene)).contains("Резерв ответил")
                assertThat(texts(scene).any { it.startsWith("Смена через") }).isTrue()
                assertThat(texts(scene)).doesNotContain("Проверим через 49 с")
                nodeWithTag(scene, "console_socket")
                status.value = VpnStatus.WAITING_NETWORK
                settle(scene)
                assertThat(texts(scene)).doesNotContain("Резерв ответил")
                assertThat(texts(scene).any { it.startsWith("Смена через") }).isFalse()
                status.value = VpnStatus.RESERVE_WAIT
                due.value = 0L
                settle(scene)
                assertThat(texts(scene)).contains("Готовим смену")
                status.value = VpnStatus.ONLINE
                settle(scene)
                assertThat(texts(scene)).doesNotContain("Готовим смену")
            } finally {
                scene.close()
            }
        }
    }

    @Test fun changingAWorkingExitKeepsItsOwnNoticeUntilDismissed() {
        val selected = sample().copy(selectedFolderId = "work")
        val store = DesktopStore(Files.createTempDirectory("lernet-home-replacement"))
        store.save(selected)
        val shown = DesktopReplacement("nl", "Германия", "Нидерланды", "Работа")
        val change = mutableStateOf<DesktopReplacement?>(shown)
        val status = mutableStateOf(VpnStatus.CHECKING)
        val running = mutableStateOf("nl")
        var dismissed: DesktopReplacement? = null
        DesktopController(store).use { controller ->
            val scene = ImageComposeScene(
                690, 710, Density(1f, 1.25f),
                content = theme {
                    ProfileHome(
                        controller,
                        HomeConnection(
                            selected,
                            tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                            vpn = status.value,
                            probes = emptyMap(),
                            tunnelLatencyMs = null,
                            trace = TraceSnapshot(),
                            runningProfileId = running.value,
                        ),
                        evidence = HomeEvidence(
                            localProxy = null,
                            tried = null,
                            diagnostics = CoreDiagnostics(),
                            replacement = change.value,
                        ),
                        navigation = HomeCommands(onOpenRules = {}),
                        library = HomeLibraryActions(onImport = {}, reducedMotion = true),
                        session = homeSessionReadings(
                            controller,
                            dismissReplacement = {
                                dismissed = it
                                change.value = null
                            },
                        ),
                    )
                }
            )
            try {
                settle(scene)
                assertThat(texts(scene)).contains("Смена конфига")
                assertThat(texts(scene)).doesNotContain("Работает резерв")
                status.value = VpnStatus.ONLINE
                running.value = "de"
                settle(scene)
                assertThat(texts(scene)).doesNotContain("Резерв отвечает")
                assertThat(texts(scene)).doesNotContain("Работает резерв")
                running.value = "nl"
                shot(scene, "windows-home-reserve-active")
                assertThat(texts(scene)).containsAtLeast(
                    "Работает резерв", "Резерв отвечает", "Папка «Работа» · Германия → Нидерланды"
                )
                tapReplacement(scene)
                assertThat(dismissed).isSameInstanceAs(shown)
                assertThat(texts(scene)).doesNotContain("Резерв отвечает")
                assertThat(texts(scene)).doesNotContain("Работает резерв")
                assertThat(texts(scene)).contains("Подключено")
            } finally {
                scene.close()
            }
        }
    }

    private fun tapReplacement(scene: ImageComposeScene) {
        fun button() = nodeWithTag(scene, "home_failover_dismiss")
        val spot = nodeWithTag(scene, "home_reserve").boundsInRoot
        assertThat(spot.height).isAtLeast(48f)
        var time = 2_000_000_000L
        fun frame() {
            time += 32_000_000L
            scene.render(time).close()
        }
        fun tap(type: PointerEventType, down: Boolean = false) {
            scene.sendPointerEvent(
                type, spot.center, timeMillis = time / 1_000_000, buttons = PointerButtons(isPrimaryPressed = down)
            )
            frame()
        }
        tap(PointerEventType.Move)
        tap(PointerEventType.Press, true)
        tap(PointerEventType.Release)
        repeat(30) { frame() }
        shot(scene, "windows-home-reserve-details")
        val bounds = button().boundsInRoot
        assertThat(bounds.height).isAtLeast(46f)
        scene.sendPointerEvent(PointerEventType.Move, bounds.center, timeMillis = 4_000)
        scene.sendPointerEvent(
            PointerEventType.Press, bounds.center, timeMillis = 4_020, buttons = PointerButtons(isPrimaryPressed = true)
        )
        scene.sendPointerEvent(PointerEventType.Release, bounds.center, timeMillis = 4_080)
        settle(scene)
    }

    @Test fun aScheduledCheckDoesNotHideTheUnderlyingNetworkOrAnActualReply() {
        val selected = sample()
        val path = mutableStateOf<PathReading?>(
            PathReading.Waiting(49)
        )
        val status = mutableStateOf(VpnStatus.CHECKING)
        val store = DesktopStore(Files.createTempDirectory("lernet-home-schedule"))
        store.save(selected)
        DesktopController(store).use { controller ->
            val scene = ImageComposeScene(
                690, 710, Density(1f, 1.25f),
                content = theme {
                    ProfileHome(
                        controller,
                        HomeConnection(
                            selected,
                            tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                            vpn = status.value,
                            probes = emptyMap(),
                            tunnelLatencyMs = null,
                            trace = TraceSnapshot(),
                        ),
                        evidence = HomeEvidence(localProxy = null, tried = null, diagnostics = CoreDiagnostics()),
                        navigation = HomeCommands(onOpenRules = {}),
                        library = HomeLibraryActions(onImport = {}, reducedMotion = true),
                        session = homeSessionReadings(controller, pathReading = path.value),
                    )
                }
            )
            try {
                shot(scene, "windows-home-path-deferred")
                assertThat(texts(scene)).containsAtLeast("Ждём проверки", "Проверим через 49 с")
                status.value = VpnStatus.WAITING_NETWORK
                settle(scene)
                assertThat(texts(scene)).doesNotContain("Проверим через 49 с")
                status.value = VpnStatus.RETRYING
                settle(scene)
                assertThat(texts(scene)).containsAtLeast("Пока нет ответа", "Проверим через 49 с")
                status.value = VpnStatus.ONLINE
                settle(scene)
                assertThat(texts(scene)).contains("Подключено")
                assertThat(texts(scene)).doesNotContain("Проверим через 49 с")
            } finally {
                scene.close()
            }
        }
    }

    private fun linkScene(
        controller: DesktopController,
        selected: StoredState,
        state: State<VpnStatus>,
        attempt: State<Long>,
        probe: State<ProbeResult>,
        samples: SessionTrail,
    ): ImageComposeScene = ImageComposeScene(
        408, 860, Density(1f, 1.5f),
        content = theme {
            ProfileHome(
                controller,
                HomeConnection(
                    selected,
                    tunnel = TunnelSnapshot(TunnelStatus.RUNNING, attemptId = attempt.value),
                    vpn = state.value,
                    probes = mapOf("nl" to ProbeResult(latencyMs = 751), "de" to probe.value),
                    tunnelLatencyMs = 19L,
                    trace = TraceSnapshot(),
                    runningProfileId = "de",
                ),
                evidence = HomeEvidence(
                    localProxy = null,
                    tried = null,
                    diagnostics = CoreDiagnostics(2_048L, 3_072L),
                ),
                navigation = HomeCommands(onOpenRules = {}),
                library = HomeLibraryActions(onImport = {}, reducedMotion = true),
                session = homeSessionReadings(controller, sessionTrail = samples),
            )
        }
    )
}
