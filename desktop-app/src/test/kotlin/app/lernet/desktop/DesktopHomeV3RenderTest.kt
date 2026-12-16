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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscriptionBook
import app.lernet.engine.boost.BoostAccess
import app.lernet.engine.boost.BoostActivity
import app.lernet.engine.boost.BoostAutoPlan
import app.lernet.engine.boost.BoostExclusion
import app.lernet.engine.boost.BoostFeedState
import app.lernet.engine.boost.BoostInstallation
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostPhase
import app.lernet.engine.boost.BoostPlan
import app.lernet.engine.boost.BoostServiceStatus
import app.lernet.engine.boost.BoostTraffic
import app.lernet.engine.boost.BoostTrafficCounts
import app.lernet.engine.boost.BoostTrafficSample
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.PathReading
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.engine.text.SettingsWords
import app.lernet.review.BoostInventoryReplay
import app.lernet.review.BoostVersionReplay
import app.lernet.review.BoostWatchReplay
import app.lernet.review.recordFrame
import app.lernet.review.recordPastChecks
import app.lernet.review.savedCandidate
import app.lernet.ui.controls.BoostSession
import app.lernet.ui.controls.EndpointObservation
import app.lernet.ui.controls.ExpertControl
import app.lernet.ui.controls.boostSignal
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

/** Mockup 03 / 10 on Windows: permanent config column, round button in the centre, cards with real data only. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopHomeV3RenderTest {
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
            val scene = ImageComposeScene(
                408, 860, Density(1f, 1.5f),
                content = theme {
                    ProfileHome(
                        selected, TunnelSnapshot(TunnelStatus.RUNNING, attemptId = attempt.value),
                        state.value, mapOf("nl" to ProbeResult(latencyMs = 751), "de" to probe.value),
                        19L, TraceSnapshot(), controller, {}, localProxy = null, tried = null,
                        diagnostics = CoreDiagnostics(2_048L, 3_072L), onOpenRules = {}, reducedMotion = true,
                        runningProfileId = "de", sessionTrail = samples
                    )
                }
            )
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
                            selected, TunnelSnapshot(TunnelStatus.RUNNING), VpnStatus.ONLINE,
                            emptyMap(), null, TraceSnapshot(), controller, {}, localProxy = access.value, tried = null,
                            diagnostics = CoreDiagnostics(), onOpenRules = {}, reducedMotion = true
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
                        selected, TunnelSnapshot(TunnelStatus.RUNNING), status.value, emptyMap(), null,
                        TraceSnapshot(), controller, {}, localProxy = null, tried = null, diagnostics = CoreDiagnostics(),
                        onOpenRules = {}, pathReading = PathReading.Waiting(49), reducedMotion = true,
                        runningProfileId = selected.selectedProfileId, reserveNotBeforeMs = due.value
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
                        selected, TunnelSnapshot(TunnelStatus.RUNNING), status.value, emptyMap(), null,
                        TraceSnapshot(), controller, {}, localProxy = null, tried = null, diagnostics = CoreDiagnostics(),
                        onOpenRules = {}, reducedMotion = true, runningProfileId = running.value, replacement = change.value,
                        dismissReplacement = {
                            dismissed = it
                            change.value = null
                        }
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
                        selected, TunnelSnapshot(TunnelStatus.RUNNING), status.value, emptyMap(), null,
                        TraceSnapshot(), controller, {}, localProxy = null, tried = null, diagnostics = CoreDiagnostics(),
                        onOpenRules = {}, pathReading = path.value, reducedMotion = true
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

    @Test fun theFolderCountAndItsMemberKeepWholeNamesEvenOnTheNarrowestShelf() {
        val store = DesktopStore(Files.createTempDirectory("lernet-shelf-scale"))
        store.save(sample())
        DesktopController(store).use { controller ->
            for (width in listOf(218, 254, 356)) {
                val settings = WorkspacePaneSettings().apply { libraryWidth = width.dp }
                val scene = ImageComposeScene(
                    1040, 758, Density(1f, 1.5f),
                    content = theme {
                        CompositionLocalProvider(LocalWorkspacePanes provides settings) {
                            DesktopScreen(controller, {}, {}, preview = DesktopScreenPreview(), reducedMotion = true)
                        }
                    }
                )
                try {
                    shot(scene, "windows-shelf-$width-150")
                    assertThat(texts(scene)).containsAtLeast("Нидерланды", "АВТО", "2 конфига")
                    fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
                    val unmerged = scene.semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
                    fun row(id: String) = unmerged.single { it.config.getOrNull(SemanticsProperties.TestTag) == id }
                    val name = all(row("library_profile_nl")).single {
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Нидерланды" } == true
                    }
                    val lines = mutableListOf<TextLayoutResult>()
                    check(name.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(lines))
                    fun verifyLine(label: TextLayoutResult) {
                        assertThat(label.lineCount).isEqualTo(1)
                        assertThat(label.getLineEnd(0, visibleEnd = true)).isEqualTo(label.layoutInput.text.length)
                        assertThat(label.didOverflowHeight || label.isLineEllipsized(0)).isFalse()
                        assertThat(label.getLineRight(0) - label.getLineLeft(0)).isAtMost(label.size.width + 1f)
                    }
                    verifyLine(lines.single())
                    val folder = row("library_folder_work")
                    for (node in all(folder)) {
                        val layout = mutableListOf<TextLayoutResult>()
                        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
                        layout.forEach(::verifyLine)
                    }
                    clickTag(scene, "library_folder_actions_work")
                    assertThat(texts(scene)).contains("Правила папки")
                    assertThat(store.load().selectedProfileId).isEqualTo("nl")
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test fun signInShowsTheRecoveryActionForTheAffectedWorkspaceOnly() {
        val store = DesktopStore(Files.createTempDirectory("lernet-sign-in-notice"))
        store.save(sample())
        DesktopController(store).use { controller ->
            var reviewed = 0
            controller.reportResume(ResumeIssue.SCHEME)
            val scene = ImageComposeScene(
                788, 570, Density(1f, 1.5f),
                content = theme {
                    DesktopScreen(
                        controller, {}, {}, preview = DesktopScreenPreview(), reducedMotion = true,
                        onReviewExpert = { reviewed++ }
                    )
                }
            )
            try {
                shot(scene, "windows-sign-in-scheme-150")
                assertThat(texts(scene).joinToString(" ")).contains(ResumeIssue.SCHEME.message)
                clickTag(scene, "review_expert_sign_in")
                assertThat(reviewed).isEqualTo(1)
                controller.reportResume(ResumeIssue.UNVERIFIED)
                settle(scene)
                assertThat(texts(scene).joinToString(" ")).contains(ResumeIssue.UNVERIFIED.message)
                assertThat(runCatching { nodeWithTag(scene, "review_expert_sign_in") }.isFailure).isTrue()
                controller.reportResume(null)
                settle(scene)
                assertThat(texts(scene).joinToString(" ")).doesNotContain(ResumeIssue.UNVERIFIED.message)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun browsingVpnWhileExpertOwnsTheTunnelShowsOneControlAndNoSecondSourceSwitch() {
        val store = DesktopStore(Files.createTempDirectory("lernet-expert-owner"))
        val initial = sample()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val saved = initial.copy(
            selectedFolderId = "work",
            groups = initial.groups.map { if (it.id == "work") it.copy(connection = policy) else it }
        )
        store.save(saved)
        val controller = DesktopController(store)
        var opened = 0
        val owner = mutableStateOf<ExpertControl?>(
            ExpertControl(PultStatus.WORKING, false, 17) { opened++ }
        )
        val content = theme {
            DesktopScreen(
                controller, {}, {}, preview = DesktopScreenPreview(), expertControl = owner.value,
                reducedMotion = true, topChrome = { DesktopModeTabs(false, {}, reducedMotion = true) }
            )
        }
        val scene = ImageComposeScene(1440, 900, Density(1f, 1.05f), content = content)
        try {
            fun absent(id: String) = assertThat(runCatching { nodeWithTag(scene, id) }.isFailure).isTrue()
            shot(scene, "windows-home-expert-owner")
            assertThat(nodeWithTag(scene, "library_folder_work").config[SemanticsProperties.Selected]).isFalse()
            assertThat(texts(scene)).containsAtLeast("Своя схема работает", "Ревизия схемы", "17", "Boost · не запущен")
            absent("home_profile_change")
            absent("console_socket")
            clickTag(scene, "open-expert-console")
            assertThat(opened).isEqualTo(1)
            clickTag(scene, "home_profile_details")
            assertThat(texts(scene)).contains("Обычный режим · не запущен")
            clickTag(scene, "cassette_close")
            scene.constraints = Constraints.fixed(560, 832)
            owner.value = ExpertControl(PultStatus.CHECKING, true, 17) { opened++ }
            settle(scene)
            // Resize the live session for continuity, render a real narrow surface for the review.
            val compact = ImageComposeScene(560, 832, Density(1f, 1.05f), content = content)
            try {
                shot(compact, "windows-home-expert-offline")
                assertThat(texts(compact)).contains("Своя схема · ждём сеть")
            } finally {
                compact.close()
            }
            assertThat(texts(scene)).contains("Своя схема · ждём сеть")
            clickTag(scene, "open-expert-console")
            assertThat(opened).isEqualTo(2)
            owner.value = null
            settle(scene)
            absent("open-expert-console")
            nodeWithTag(scene, "console_socket")
            nodeWithTag(scene, "home_profile_change")
            assertThat(texts(scene)).contains("Boost · при старте")
            assertThat(controller.state.value.saved.selectedFolderId).isEqualTo("work")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun folderKeyOpensTheActualReportWithoutStartingTheCore() {
        val dir = Files.createTempDirectory("lernet-home-boost")
        val initial = sample()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val selected = initial.copy(
            selectedFolderId = "work",
            groups = initial.groups.map { if (it.id == "work") it.copy(connection = policy) else it }
        )
        DesktopStore(dir).save(selected)
        val controller = DesktopController(DesktopStore(dir))
        val phase = mutableStateOf(VpnStatus.ONLINE)
        val content = theme {
            ProfileHome(
                selected, TunnelSnapshot(TunnelStatus.RUNNING), phase.value, emptyMap(), null, TraceSnapshot(),
                controller, {}, localProxy = null, tried = null, diagnostics = CoreDiagnostics(),
                onOpenRules = {}, onOpenLibrary = {}, onOpenConfig = {}, runningProfileId = "nl", reducedMotion = true
            )
        }
        val scene = ImageComposeScene(824, 765, Density(1f), content = content)
        fun resize(width: Int) {
            scene.constraints = Constraints.fixed(width, 765)
            settle(scene)
            assertThat(nodeWithTag(scene, "home_center").boundsInRoot.width).isWithin(1f).of(width.toFloat())
        }
        try {
            shot(scene, "windows-home-boost-not-running")
            assertThat(texts(scene)).contains("Boost · не запущен")
            clickTag(scene, "home_profile_details")
            shot(scene, "windows-home-folder-target")
            assertThat(texts(scene)).containsAtLeast("В редакторе откроется «Нидерланды»", "Выход · Нидерланды")
            resize(390)
            assertThat(texts(scene)).contains("В редакторе откроется «Нидерланды»")
            resize(824)
            assertThat(texts(scene)).contains("В редакторе откроется «Нидерланды»")
            clickTag(scene, "cassette_close")
            val network = BoostNetwork.identify("review", "Ethernet")
            val members = listOf("nl", "de").map { id ->
                val saved = selected.profiles.single { it.id == id }
                savedCandidate(id, requireNotNull(saved.selectedOutbound))
            }
            val plan = BoostPlan("work", emptyList(), members, "block", true, BoostAutoPlan("proxy", emptyList()))
            // A flow predating the attachment is deliberately ignored by Boost.
            val start by lazy { controller.boostRuntime.nowMs() }
            val feed = AtomicReference(BoostFeedState.LIVE)
            val outside = AtomicBoolean(true)
            controller.boostRuntime.attach(
                "test", plan,
                BoostAccess(
                    { true }, { true }, { network },
                    probe = { _, _ -> error("Unsolicited probe") }, select = { _, _ -> error("Unsolicited switch") },
                    traffic = {
                        if (outside.get()) {
                            BoostTrafficSample(
                                emptyList(),
                                omissions = mapOf(
                                    BoostExclusion.UDP_443 to start, BoostExclusion.OTHER_PORT to start,
                                )
                            )
                        } else {
                            BoostTrafficSample(
                                List(120) {
                                    BoostTraffic("id-$it", "video.example", "proxy", start, null, 24, 72)
                                },
                                feed.get()
                            )
                        }
                    }
                )
            )
            val initialLimit = System.nanoTime() + 8_000_000_000L
            while (controller.boostRuntime.activity.value.coverage?.exclusions?.size != 2 &&
                System.nanoTime() < initialLimit
            ) {
                Thread.sleep(10)
            }
            assertThat(controller.boostRuntime.activity.value.traffic).isEqualTo(BoostTrafficCounts())
            val before = ImageComposeScene(490, 702, Density(1f, 1.15f), content = content)
            try {
                settle(before)
                clickTag(before, "home_boost")
                clickTag(before, "boost_coverage_details")
                shot(before, "windows-home-boost-coverage")
                val report = texts(before).joinToString(" ")
                assertThat(report).contains("Есть UDP на порту 443")
                assertThat(report).contains("Есть соединения на других портах")
                assertThat(controller.boostRuntime.journal.observations.value).isEmpty()
            } finally {
                before.close()
            }
            outside.set(false)
            val limit = System.nanoTime() + 5_000_000_000L
            while (controller.boostRuntime.activity.value.traffic?.evaluated != 120L && System.nanoTime() < limit) Thread.sleep(10)
            assertThat(controller.boostRuntime.activity.value.traffic).isEqualTo(BoostTrafficCounts(120, 120))
            shot(scene, "windows-home-boost-observing")
            assertThat(texts(scene)).contains("Boost · 120/120")
            clickTag(scene, "home_boost")
            shot(scene, "windows-home-boost-report")
            val shown = texts(scene)
            assertThat(shown).contains("Папка · Работа")
            assertThat(shown).contains("1 ч · 120 из 120 с ответом")
            assertThat(shown.joinToString()).contains("Обычные ответы видны на графике.")
            assertThat(shown).containsAtLeast("Статистика Boost", "С ответом · 120   Без ответа · 0", "Проверок пока нет")
            assertThat(shown).doesNotContain("video.example")
            resize(390)
            assertThat(texts(scene)).containsAtLeast("Статистика Boost", "С ответом · 120   Без ответа · 0")
            resize(824)
            assertThat(texts(scene)).contains("Статистика Boost")
            // ImageComposeScene keeps its backing surface size when constraints change.
            val narrow = ImageComposeScene(390, 765, Density(1f), content = content)
            try {
                settle(narrow)
                clickTag(narrow, "home_boost")
                shot(narrow, "windows-home-boost-resized")
                assertThat(texts(narrow)).containsAtLeast("Статистика Boost", "С ответом · 120   Без ответа · 0")
            } finally {
                narrow.close()
            }
            fun awaitFeed(state: BoostFeedState) {
                feed.set(state)
                val until = System.nanoTime() + 8_000_000_000L
                while (controller.boostRuntime.activity.value.coverage?.feed != state && System.nanoTime() < until) Thread.sleep(10)
                assertThat(controller.boostRuntime.activity.value.coverage?.feed).isEqualTo(state)
            }
            awaitFeed(BoostFeedState.RESTORING)
            shot(scene, "windows-home-boost-interrupted")
            assertThat(texts(scene)).containsAtLeast("Восстанавливаем наблюдение", "До перерыва · с ответом 120 из 120")
            awaitFeed(BoostFeedState.LIVE)
            shot(scene, "windows-home-boost-resumed")
            assertThat(texts(scene)).contains("С ответом · 120   Без ответа · 0")
            clickTag(scene, "boost_report_settings")
            shot(scene, "windows-home-boost-settings")
            assertThat(texts(scene)).contains("Смена выхода по сервисам")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(controller.state.value.saved.groups.first().connection).isEqualTo(policy)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun anOfflineFolderChecksTheSavedExitBeforeCreditingThePreviousServer() {
        val dir = Files.createTempDirectory("lernet-home-boost-history")
        val initial = sample()
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val selected = initial.copy(
            selectedFolderId = "work",
            groups = initial.groups.map { if (it.id == "work") it.copy(connection = policy) else it }
        )
        DesktopStore(dir).save(selected)
        val controller = DesktopController(DesktopStore(dir), coreExecutable = { error("Offline report") })
        val retained = selected.profiles.single { it.id == "de" }
        recordPastChecks(
            controller.boostRuntime,
            "work",
            "nl",
            "de",
            requireNotNull(retained.selectedOutbound).singBoxJson
        )
        val scene = ImageComposeScene(
            620, 900, Density(1f),
            content = theme {
                ProfileHome(
                    selected, TunnelSnapshot(TunnelStatus.STOPPED), VpnStatus.OFF, emptyMap(), null, TraceSnapshot(),
                    controller, {}, localProxy = null, tried = null, diagnostics = CoreDiagnostics(),
                    onOpenRules = {}, onOpenLibrary = {}, onOpenConfig = {}, reducedMotion = true
                )
            }
        )
        try {
            settle(scene)
            clickTag(scene, "home_boost")
            assertThat(texts(scene)).containsAtLeast("Статистика Boost", "Нет подключения")
            val deadline = System.nanoTime() + 4_000_000_000L
            val past = "Нидерланды · прежняя версия 1"
            while (past !in texts(scene) && System.nanoTime() < deadline) settle(scene)
            shot(scene, "windows-boost-replaced-offline")
            assertThat(texts(scene)).containsAtLeast("Нидерланды", past, "3 / 5", "5 / 5", "Нет замеров")
            assertThat(texts(scene).joinToString()).doesNotContain("Выше доля ответов")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun activeDomainsRemainSearchableFromFolderSettingsAfterTheQueueShrinks() {
        val replay = BoostWatchReplay()
        replay.fillQueue()
        val scene = ImageComposeScene(480, 860, Density(1f, 1.15f), content = theme { replay.Dialog(settings = true) })
        try {
            settle(scene)
            assertThat(texts(scene)).contains("Найдено автоматически · 128")
            assertThat(texts(scene).joinToString()).doesNotContain("site-1.example")
            clickTag(scene, "boost_detected_services")
            assertThat(texts(scene)).contains("Найденные домены")
            assertThat(texts(scene)).contains("Сейчас · Берлин · На линии")
            shot(scene, "windows-boost-discovered")
            clickTag(scene, "boost_services_back")
            replay.finishQueue()
            settle(scene)
            assertThat(texts(scene)).contains("Найдено автоматически · 37")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun delayedChecksAndPassiveTotalsRemainDistinctDuringATrafficBurst() {
        val replay = BoostWatchReplay()
        replay.fillQueue()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            assertThat(texts(scene).joinToString()).contains("автопроверок · 1.")
            assertThat(texts(scene).joinToString()).doesNotContain("Снято с очереди")
            assertThat(texts(scene)).contains("С ответом · 0   Без ответа · 258")
            replay.finishQueue()
            settle(scene)
            assertThat(texts(scene).joinToString()).contains("Снято с очереди · 91.")
            assertThat(texts(scene)).contains("Сейчас · Берлин · На линии")
            shot(scene, "windows-boost-queue")
            clickTag(scene, "boost_report_service")
            assertThat(texts(scene)).contains("Сервисы и выходы")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun recentTrafficAppearsOnlyOnDemandAndARefreshIncludesTheDelayedReply() {
        val replay = BoostWatchReplay()
        replay.observeHosts()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        fun awaitScreen(title: String) {
            val until = System.nanoTime() + 2_000_000_000L
            while (title !in texts(scene) && System.nanoTime() < until) settle(scene)
            assertThat(texts(scene)).contains(title)
            assertThat(texts(scene).joinToString()).doesNotContain(".example")
        }
        fun awaitHost(text: String) {
            awaitScreen("Открываем список…")
            replay.finishInspection()
            settle(scene)
            assertThat(texts(scene).joinToString()).contains(text)
        }
        try {
            settle(scene)
            assertThat(texts(scene).joinToString()).doesNotContain(".example")
            val reveal = nodeWithTag(scene, "boost_recent_open").config[SemanticsActions.OnClick].action!!
            clickTag(scene, "boost_recent_open")
            awaitHost("video.example")
            assertThat(texts(scene)).containsAtLeast("С ответом · 0  Без ответа · 1", "media.example")
            assertThat(texts(scene).joinToString()).doesNotContain("private-")
            shot(scene, "windows-boost-recent-125")
            clickTag(scene, "boost_recent_unanswered")
            assertThat(texts(scene)).contains("video.example")
            assertThat(texts(scene)).doesNotContain("media.example")
            shot(scene, "windows-boost-recent-filtered-125")
            replay.lateReply()
            settle(scene)
            assertThat(texts(scene)).contains("С ответом · 0  Без ответа · 1")
            clickTag(scene, "boost_recent_refresh")
            awaitHost("media.example")
            assertThat(texts(scene)).doesNotContain("С ответом · 0  Без ответа · 1")
            assertThat(texts(scene)).contains("С ответом · 1  Без ответа · 0")
            clickTag(scene, "boost_recent_done")
            awaitScreen("Статистика Boost")
            reveal()
            settle(scene)
            replay.finishInspection()
            settle(scene)
            assertThat(texts(scene)).contains("Статистика Boost")
            assertThat(texts(scene).joinToString()).doesNotContain(".example")
            clickTag(scene, "boost_recent_open")
            awaitHost("video.example")
            replay.close()
            settle(scene)
            awaitScreen("Статистика Boost")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun graphOpensOnTheLastDayAfterTwoHoursOfQuiet() {
        val replay = BoostWatchReplay()
        replay.runQuarterHour()
        replay.waitTwoHours()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            assertThat(texts(scene)).contains("24 ч · 6 из 6 с ответом")
            assertThat(texts(scene).joinToString()).doesNotContain("media.test")
            shot(scene, "windows-boost-extended")
            clickTag(scene, "boost-traffic")
            assertThat(texts(scene)).containsAtLeast("С ответом · 6", "Минут с данными · 136 из 1440")
            shot(scene, "windows-boost-extended-day")
            check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(21f))
            settle(scene)
            clickTag(scene, "boost_minute_open")
            assertThat(texts(scene)).contains("За интервал с ответом · 6   Без ответа · 0")
            clickTag(scene, "boost_minute_${replay.trafficMinute}")
            assertThat(texts(scene)).contains("Берлин")
            shot(scene, "windows-boost-minutes-day-125")
            clickTag(scene, "boost_minutes_issues")
            assertThat(texts(scene)).containsAtLeast("Перерыв в наблюдении", "Часть замеров пропущена из-за нагрузки")
            assertThat(texts(scene)).doesNotContain("Берлин")
            assertThat(texts(scene).joinToString()).doesNotContain("media.test")
            shot(scene, "windows-boost-minutes-gaps-125")
            clickTag(scene, "boost_minutes_back")
            assertThat(texts(scene)).contains("С ответом · 6")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun graphInspectionTellsQuietMinutesFromMissingSamples() {
        val replay = BoostWatchReplay()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.25f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            clickTag(scene, "boost-traffic")
            fun select(index: Int, expected: String) {
                check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(index.toFloat()))
                settle(scene)
                assertThat(texts(scene).joinToString()).contains(expected)
            }
            check(!nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(Float.NaN))
            assertThat(texts(scene)).contains("Минут с данными · 1 из 60")
            select(11, "Счётчик работал")
            assertThat(texts(scene)).contains("Минут с данными · 1 из 5")
            shot(scene, "windows-boost-quiet-125")
            replay.runQuarterHour()
            settle(scene)
            assertThat(texts(scene)).contains("С ответом · 0")
            clickTag(scene, "boost_volume_live")
            assertThat(texts(scene)).contains("С ответом · 6")
            assertThat(texts(scene)).contains("Минут с данными · 16 из 60")
            select(3, "наблюдений нет")
            select(8, "Счётчик работал")
            assertThat(texts(scene)).contains("Минут с данными · 1 из 5")
            select(9, "был перерыв")
            shot(scene, "windows-boost-gap-125")
            select(10, "нагрузки")
            shot(scene, "windows-boost-limit-125")
            assertThat(texts(scene).joinToString()).doesNotContain("media.test")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test
    fun aFolderExplainsWhichSavedCassettesCanActuallyEnterBoost() {
        val replay = BoostInventoryReplay()
        val scene = ImageComposeScene(520, 926, Density(1f, 1.15f), content = theme { replay.Dialog() })
        fun awaitText(text: String) {
            val until = System.nanoTime() + 4_000_000_000L
            while (texts(scene).none { it.contains(text) } && System.nanoTime() < until) settle(scene)
            assertThat(texts(scene).joinToString()).contains(text)
        }
        try {
            settle(scene)
            awaitText("Подходят для Boost · 2 из 5")
            clickTag(scene, "boost_inventory")
            assertThat(texts(scene)).containsAtLeast(
                "Лиссабон", "Не выбран выход", "Зависит от другого выхода", "Этот тип выхода не подходит для Boost",
            )
            assertThat(texts(scene).joinToString()).doesNotContain("private")
            assertThat(texts(scene).joinToString()).doesNotContain("secret-other-hop")
            shot(scene, "windows-boost-candidates")
            clickTag(scene, "boost_inventory_back")
            replay.addReserve()
            awaitText("Подходят для Boost · 3 из 5")
            assertThat(texts(scene)).contains("Переподключить папку")
            shot(scene, "windows-boost-added-reserve")
            replay.replacePrimary()
            awaitText("Основной выход изменился")
            assertThat(texts(scene)).doesNotContain("Переподключить папку")
            assertThat(texts(scene).joinToString()).doesNotContain("Выход изменён или удалён из папки")
            shot(scene, "windows-boost-different-primary")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun anOpenReportStopsCreditingTheRunningExitImmediatelyAfterStop() {
        val replay = BoostVersionReplay()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.15f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            clickTag(scene, "folder-boost-statistics")
            assertThat(texts(scene)).containsAtLeast("Берлин", "93 мс")
            val previous = "Берлин · прежняя версия 1"
            assertThat(texts(scene)).doesNotContain(previous)
            replay.stopBeforeFinalEvent()
            val until = System.nanoTime() + 4_000_000_000L
            while (previous !in texts(scene) && System.nanoTime() < until) settle(scene)
            assertThat(texts(scene)).containsAtLeast("Нет подключения", previous, "93 мс")
            clickTag(scene, "boost-traffic")
            assertThat(texts(scene)).containsAtLeast(previous, "С ответом · 3")
            assertThat(texts(scene).joinToString()).doesNotContain("private-version")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun aSelectedGraphColumnRetainsItsExitNameWhenTheSubscriptionReplacesIt() {
        val replay = BoostVersionReplay()
        val scene = ImageComposeScene(520, 928, Density(1f, 1.15f), content = theme { replay.Dialog() })
        try {
            settle(scene)
            clickTag(scene, "folder-boost-statistics")
            clickTag(scene, "boost-traffic")
            check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(11f))
            settle(scene)
            replay.replace()
            settle(scene)
            shot(scene, "windows-boost-revision-held")
            assertThat(texts(scene)).containsAtLeast("С ответом · 3", "Берлин", "С ответом · 3   Без ответа · 0")
            assertThat(texts(scene)).doesNotContain("Берлин · прежняя версия 1")
            clickTag(scene, "boost_minute_open")
            clickTag(scene, "boost_minute_${replay.trafficMinute}")
            assertThat(texts(scene)).containsAtLeast("Берлин", "За интервал с ответом · 3   Без ответа · 0")
            assertThat(texts(scene)).doesNotContain("Берлин · прежняя версия 1")
            clickTag(scene, "boost_minutes_back")
            clickTag(scene, "boost_volume_live")
            shot(scene, "windows-boost-revisions")
            assertThat(texts(scene)).containsAtLeast(
                "С ответом · 9", "Берлин", "Берлин · прежняя версия 1",
                "С ответом · 6   Без ответа · 0", "С ответом · 3   Без ответа · 0"
            )
            assertThat(texts(scene).joinToString()).doesNotContain("private-version")
            check(nodeWithTag(scene, "boost-volume-bars").config[SemanticsActions.SetProgress].action!!.invoke(11f))
            settle(scene)
            assertThat(texts(scene)).containsAtLeast("С ответом · 9", "Берлин", "Берлин · прежняя версия 1")
            clickTag(scene, "boost_minute_open")
            clickTag(scene, "boost_minute_${replay.trafficMinute}")
            assertThat(texts(scene)).containsAtLeast("Берлин", "Берлин · прежняя версия 1", "За интервал с ответом · 9   Без ответа · 0")
            assertThat(texts(scene).joinToString()).doesNotContain("private-version")
            shot(scene, "windows-boost-minutes-revisions")
            clickTag(scene, "boost_minutes_back")
            clickTag(scene, "boost_volume_back")
            shot(scene, "windows-boost-table-revisions")
            assertThat(texts(scene)).containsAtLeast("Берлин", "Берлин · прежняя версия 1", "93 мс", "26 мс")
        } finally {
            scene.close()
            replay.close()
        }
    }

    @Test fun notificationAndDashboardUseTheSameServicePriorityEvenWithHealthyTraffic() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val ids = setOf("nl", "de")
        val activity = BoostActivity(
            "work", BoostNetwork.identify("wire", "PRIVATE"), traffic = BoostTrafficCounts(120, 120),
            installed = BoostInstallation(emptyList(), true, policy.boost.preferSameCountry, emptyMap(), ids),
        )
        val session = BoostSession("work", VpnStatus.ONLINE)
        val states = linkedMapOf<String, BoostServiceStatus>()
        fun add(phase: BoostPhase, label: String, notification: String) {
            states["PRIVATE-$phase"] = BoostServiceStatus("PRIVATE", phase)
            for (ordered in listOf(states.toMap(), states.entries.reversed().associate { it.toPair() })) {
                val current = activity.copy(services = ordered)
                val display = boostSignal("work", ids, policy, session, current)
                assertThat(display.label).isEqualTo(label)
                assertThat(display.opensReport).isTrue()
                assertThat(current.summary()).isEqualTo("Boost · $notification")
                assertThat(current.serviceSummary.description).isEqualTo(notification)
                assertThat(display.spoken).doesNotContain("PRIVATE")
            }
        }
        add(BoostPhase.RESERVE, "на резерве · 1", "на резерве 1")
        add(BoostPhase.DEGRADED, "проверка", "проверяем выходы")
        add(BoostPhase.NO_RESERVE, "нет резерва", "нет рабочего резерва")
        add(BoostPhase.BLOCKED, "нет выхода", "часть сервисов заблокирована")
        add(BoostPhase.SWITCH_ERROR, "сбой смены", "не удалось сменить выход")
    }

    @Test fun boostNeverUsesAnOldCounterAsProofOfAnotherSession() {
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val ids = setOf("nl", "de")
        val activity = BoostActivity(
            "work", BoostNetwork.identify("wire", "Линия"), traffic = BoostTrafficCounts(120, 118),
            installed = BoostInstallation(emptyList(), true, policy.boost.preferSameCountry, emptyMap(), ids)
        )
        fun reading(
            status: VpnStatus = VpnStatus.ONLINE,
            value: BoostActivity = activity
        ) = boostSignal(
            "work", ids, policy,
            BoostSession("work", status), value
        )
        assertThat(reading().spoken).isEqualTo("С ответом 118 из 120")
        assertThat(reading(value = activity.copy(folderId = "other")).label).isEqualTo("не запущен")
        assertThat(reading(VpnStatus.WAITING_NETWORK).label).isEqualTo("ждём сеть")
        for (status in listOf(VpnStatus.OFF, VpnStatus.FAILED, VpnStatus.WAITING_NETWORK)) {
            val disconnected = reading(status)
            assertThat(disconnected.opensReport).isTrue()
            assertThat(disconnected.label).isEqualTo(if (status == VpnStatus.WAITING_NETWORK) "ждём сеть" else "при старте")
            assertThat(disconnected.spoken).doesNotContain("118")
        }
        assertThat(reading(VpnStatus.STARTING).opensReport).isFalse()
        assertThat(reading(value = activity.copy(pauseReason = "пауза")).label).isEqualTo("пауза")
        assertThat(reading(value = activity.copy(services = mapOf("a" to BoostServiceStatus("de", BoostPhase.RESERVE)))).label)
            .isEqualTo("на резерве · 1")
        assertThat(reading(value = activity.copy(installed = activity.installed!!.copy(memberIds = setOf("nl")))).label)
            .isEqualTo("есть правки")
    }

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
                StoredRule("r3", "grp_work", sortIndex = 2, title = "Telegram с телефона", apps = listOf("org.telegram.messenger")),
            ),
            selectedProfileId = "nl",
        )
    }

    private fun theme(content: @Composable () -> Unit) = @Composable {
        MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
            Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) { content() }
        }
    }

    @Test
    fun `home has config column, centre button and real right cards`() {
        val dir = Files.createTempDirectory("lernet-home-v3")
        DesktopStore(dir).save(sample())
        val controller = DesktopController(DesktopStore(dir))
        val scene = ImageComposeScene(
            1440, 900, Density(1f),
            content = theme {
                DesktopScreen(controller, {}, {}, preview = DesktopScreenPreview(), topChrome = {
                    DesktopModeTabs(false, {}, reducedMotion = true)
                })
            }
        )
        try {
            shot(scene, "windows-v3-home")
            val all = texts(scene)
            listOf(
                "Конфиги · 4", "Работа", "Дом", "Отключено", "Правила", "Диагностика",
                "Разрез гнезда", "Схема", "Сеть", "Пропущенные условия"
            ).forEach { assertThat(all).contains(it) }
            assertThat(all).doesNotContain("Последние запросы")
            assertThat(all).doesNotContain("Режим подключения")
            assertThat(all.any { "Telegram с телефона" in it && "не работает" in it }).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun `holding shows what was tried, another folder and switch off`() {
        val dir = Files.createTempDirectory("lernet-home-hold")
        WindowsElevation.overrideForTests = true
        DesktopStore(dir).save(sample())
        val controller = DesktopController(DesktopStore(dir))
        val now = System.currentTimeMillis()
        val report = FailoverReport(
            "Работа",
            listOf(
                FailoverAttempt("Нидерланды", "сервер отвечает, но трафик через него не идёт", now - 60_000),
                FailoverAttempt("Германия", "нет ответа · время истекло", now - 30_000)
            ),
            "30 с"
        )
        val history = listOf(
            LiveConnection("1", "corp.example", "10.0.0.1:443", "chrome.exe", "rule", listOf("proxy"), 0, 0, "", "tcp", lastSeenAt = now),
            LiveConnection(
                "2", "bank.example",
                "10.0.0.2:443", "msedge.exe", "rule", listOf("direct"), 0, 0, "", "tcp", lastSeenAt = now - 1000
            )
        )
        val scene = ImageComposeScene(
            1124, 900, Density(1f),
            content = theme {
                Row(Modifier.fillMaxSize().padding(22.dp)) {
                    ProfileHome(
                        controller.state.value.saved, TunnelSnapshot(TunnelStatus.RUNNING),
                        VpnStatus.NO_CONFIG, emptyMap(), null, TraceSnapshot(),
                        controller, {}, localProxy = null,
                        tried = report, diagnostics = CoreDiagnostics(connections = history), onOpenLibrary = {},
                        onOpenRules = {}
                    )
                }
            }
        )
        try {
            shot(scene, "windows-v3-home-holding")
            val all = texts(scene)
            listOf("Нет связи · ищем выход", "В папке «Работа» пока нет замены", "Конфиг из другой папки", "Выключить VPN").forEach {
                assertThat(all).contains(it)
            }
            assertThat(all).contains(TrafficBoundary.WINDOWS_OFF.description)
            assertThat(all).contains("Если выключить VPN, LerNET прекратит попытки восстановить связь.")
        } finally {
            scene.close()
            controller.close()
            WindowsElevation.overrideForTests = null
        }
    }

    @Test
    fun holdingInProxyModeNeverClaimsVpnProtection() {
        val dir = Files.createTempDirectory("lernet-proxy-hold")
        DesktopStore(dir).save(sample().copy(mode = "PROXY"))
        val controller = DesktopController(DesktopStore(dir))
        val report = FailoverReport("Работа", listOf(FailoverAttempt("Берлин", "Нет ответа", 0)), null)
        val scene = ImageComposeScene(
            820, 980, Density(1f),
            content = theme {
                Row(Modifier.fillMaxSize().padding(16.dp)) {
                    ProfileHome(
                        controller.state.value.saved, TunnelSnapshot(TunnelStatus.RUNNING),
                        VpnStatus.NO_CONFIG, emptyMap(), null, TraceSnapshot(),
                        controller, {}, localProxy = null,
                        tried = report, diagnostics = CoreDiagnostics(), onOpenLibrary = {}, onOpenRules = {}
                    )
                }
            }
        )
        try {
            shot(scene, "windows-recovery-proxy")
            val all = texts(scene)
            assertThat(all).contains(TrafficBoundary.PROXY.description)
            assertThat(all).contains("Выключить прокси")
            assertThat(all).doesNotContain("Выключить VPN")
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun `settings carry the mode and the copyable proxy`() {
        val dir = Files.createTempDirectory("lernet-settings-proxy")
        DesktopStore(dir).save(sample().copy(mode = "PROXY"))
        val controller = DesktopController(DesktopStore(dir))
        val scene = ImageComposeScene(
            1124, 900, Density(1f),
            content = theme {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Settings(
                        controller.state.value.saved,
                        controller,
                        {},
                        localProxy = LocalProxyAccess(2080, "lernet-a1b2", "Xk29-fixture-password-7")
                    )
                }
            }
        )
        try {
            shot(scene, "windows-v3-settings-proxy")
            clickTag(scene, "settings_open_runtime")
            assertThat(texts(scene)).contains(SettingsWords.MODE_PROXY)
            clickTag(scene, "settings_back")
            assertThat(nodeWithTag(scene, "settings_open_runtime").config.getOrNull(SemanticsProperties.Focused)).isTrue()
            clickTag(scene, "settings_open_proxy")
            listOf(
                "127.0.0.1:2080", SettingsWords.LOGIN + " · lernet-a1b2", "Копировать адрес",
                "Копировать ссылку с паролем"
            ).forEach { assertThat(texts(scene)).contains(it) }
            assertThat(texts(scene).any { it.contains("Xk29-fixture-password-7") }).isFalse()
            shot(scene, "windows-v3-settings-proxy-detail")
            clickTag(scene, "proxy_reveal")
            assertThat(texts(scene).any { it.contains("Xk29-fixture-password-7") }).isTrue()
            clickTag(scene, "proxy_reveal")
            assertThat(texts(scene).any { it.contains("Xk29-fixture-password-7") }).isFalse()
        } finally {
            scene.close()
            controller.close()
        }
    }

    private fun settle(scene: ImageComposeScene) = repeat(5) {
        Snapshot.sendApplyNotifications()
        scene.render().close()
    }

    private fun nodeWithTag(scene: ImageComposeScene, tag: String): SemanticsNode {
        fun find(node: SemanticsNode): SemanticsNode? = if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) {
            node
        } else {
            node.children.firstNotNullOfOrNull(::find)
        }
        val node = scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode) }
        return checkNotNull(node) { tag }
    }

    private fun clickTag(scene: ImageComposeScene, tag: String) {
        nodeWithTag(scene, tag).config[SemanticsActions.OnClick].action!!.invoke()
        settle(scene)
    }

    private fun shot(scene: ImageComposeScene, name: String) {
        var t = 0L
        repeat(4) {
            scene.render(t).close()
            t += 500_000_000L
        }
        scene.render(t).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }

    private fun texts(scene: ImageComposeScene): List<String> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
    }

    @Test
    fun `vpn sidebar keeps config column with subscription folder`(): Unit = subscriptionShelf(false)

    @Test
    fun aPendingReviewOnTheShelfOpensTheLocalRecordWithoutSwitchingSources(): Unit = subscriptionShelf(true)

    private fun subscriptionShelf(review: Boolean) {
        val subUrl = "https://example.com/sub"
        fun profile(id: String, name: String, group: String?, subscriptionUrl: String? = null) = StoredProfile(
            id, name, "VLESS",
            listOf(
                StoredOutbound(
                    "o-$id", "proxy", "vless",
                    """{"type":"vless","tag":"proxy","server":"$id.example.net","server_port":443,""" +
                        """"uuid":"00000000-0000-4000-8000-000000000000"}"""
                )
            ),
            "o-$id", groupId = group, subscriptionUrl = subscriptionUrl,
        )
        val state = StoredState(
            groups = listOf(
                StoredGroup("work", "Работа", autoSwap = true),
                StoredGroup("sub", "Подписка · example.com", autoSwap = true, subscriptionUrl = subUrl),
            ),
            profiles = listOf(
                profile("nl", "Нидерланды", "work"),
                profile("de", "Германия", "work"),
                profile("sg", "Сингапур", "sub", subUrl),
                profile("jp", "Токио", "sub", subUrl),
            ),
            selectedProfileId = "nl",
        )
        val dir = Files.createTempDirectory("lernet-vpn-sub")
        DesktopStore(dir).save(state)
        if (review) {
            SubscriptionBook(dir.resolve("subscriptions.json")).update(subUrl) {
                it.withReceipt(RefreshReceipt(1_744_951_370_000, needsReview = true, reviewCounts = mapOf("TLS_DISABLED" to 1)))
            }
        }
        val controller = DesktopController(DesktopStore(dir))
        val scene = ImageComposeScene(
            1440, 900, Density(1f),
            content = theme {
                DesktopScreen(controller, {}, {}, preview = DesktopScreenPreview(), topChrome = {
                    DesktopModeTabs(false, {}, reducedMotion = true)
                })
            }
        )
        try {
            fun awaitCaption(value: String) {
                val until = System.nanoTime() + 10_000_000_000L
                while (texts(scene).none { value in it } && System.nanoTime() < until) settle(scene)
                assertThat(texts(scene).joinToString()).contains(value)
            }
            if (review) awaitCaption("Сверить изменения защиты")
            shot(scene, if (review) "windows-subscription-notice" else "windows-vpn-sidebar-subscription")
            val all = texts(scene)
            listOf("Конфиги · 4", "Работа", "Подписка · example.com", "Сингапур", "Токио", "Сеть").forEach {
                assertThat(all).contains(it)
            }
            if (!review) {
                assertThat(all).doesNotContain("Сверить изменения защиты")
                return
            }
            clickTag(scene, "subscription_notice_sub")
            awaitCaption("отключится TLS")
            shot(scene, "windows-subscription-review-pending")
            assertThat(texts(scene).joinToString()).doesNotContain("example.com/sub")
            clickTag(scene, "subscription_close")
            assertThat(controller.state.value.saved.selectedProfileId).isEqualTo("nl")
            assertThat(controller.subscriptionEntry(subUrl)?.needsReview).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }
}
