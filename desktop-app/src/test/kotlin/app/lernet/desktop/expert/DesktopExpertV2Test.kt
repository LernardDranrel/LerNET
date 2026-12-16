package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.FailoverAttempt
import app.lernet.desktop.FailoverReport
import app.lernet.desktop.FailoverReportCard
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.engine.policy.ExitPhase
import app.lernet.engine.policy.ExpertExitKey
import app.lernet.engine.policy.ExpertOutputReading
import app.lernet.engine.policy.ExpertTunnelHealth
import app.lernet.engine.policy.ExpertUptime
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyInventory
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyPathVersions
import app.lernet.routing.policy.PolicyProgramCompiler
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import app.lernet.ui.controls.PathComparisonKey
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class DesktopExpertV2Test {
    @Test
    fun comparisonCanCloseDuringAReadRetryAFailureAndReopenFromCache() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val reads = AtomicInteger()
        val saved = NetworkPolicy(revision = 8)
        val versions = PolicyPathVersions(null, saved, saved.copy(revision = 9), null, RoutePlatform.WINDOWS) {
            when (reads.incrementAndGet()) {
                1 -> {
                    entered.countDown()
                    check(unblock.await(8, TimeUnit.SECONDS))
                    error("PRIVATE-CLOSED")
                }
                2 -> error("PRIVATE-READ")
                else -> PolicyInventory(emptySet(), emptyMap())
            }
        }
        val example = PolicySimulationInput(network = "tcp", destinationPort = 443)
        val scene = ImageComposeScene(620, 764, Density(1f, 1.25f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PathComparisonKey(versions, example, { _, _ -> "Напрямую" })
                    }
                }
            }
        }
        fun waitFor(tag: String): SemanticsNode {
            val until = System.nanoTime() + 8_000_000_000L
            do {
                Snapshot.sendApplyNotifications()
                scene.render().close()
                nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }?.let { return it }
                Thread.sleep(8)
            } while (System.nanoTime() < until)
            error("Missing $tag after $reads inventory reads")
        }
        fun press(tag: String) {
            check(waitFor(tag).config[SemanticsActions.OnClick].action!!.invoke())
            repeat(3) {
                Snapshot.sendApplyNotifications()
                scene.render().close()
            }
            if (tag == "path_compare_close") {
                assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "path_compare" }).isFalse()
            }
        }
        try {
            press("path_compare_open")
            waitFor("path_calculating")
            check(entered.await(3, TimeUnit.SECONDS))
            press("path_compare_close")
            unblock.countDown()
            press("path_compare_open")
            waitFor("path_retry")
            assertThat(reads.get()).isEqualTo(2)
            assertThat(nodes(scene).flatMap(::texts).joinToString()).doesNotContain("PRIVATE")
            screenshot(scene, "windows-expert-path-retry")
            press("path_retry")
            waitFor("path_version_DRAFT")
            press("path_compare_close")
            repeat(10) {
                press("path_compare_open")
                waitFor("path_version_DRAFT")
                press("path_compare_close")
            }
            assertThat(reads.get()).isEqualTo(3)
        } finally {
            unblock.countDown()
            scene.close()
        }
    }

    @Test fun `confirmed member open review and compare paths from the inspector without any runtime intent`() {
        val state = confirmedMember()
        val intents = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(1440, 960, Density(1f, 1.15f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) { DesktopExpert(state, intents::add) }
        }
        val ui = ReviewScene(scene)
        try {
            ui.waitTag("expert_backup_notice")
            assertThat(nodes(scene).flatMap(::texts)).contains("57 мс")
            screenshot(scene, "windows-expert-confirmed")
            ui.clickTag("expert_review_changes")
            ui.waitTag("review_change_0")
            screenshot(scene, "windows-expert-review")
            ui.clickTag("review_PENDING")
            assertThat(nodes(scene).flatMap(::texts)).contains("В работе · версия 8 → сохранено · версия 9")
            ui.clickTag("expert_review_close")
            ui.clickTag("inspect_Проверить путь")
            ui.clickTag("simulation_create")
            ui.waitTag("simulation_domain").config[SemanticsActions.SetText].action!!.invoke(
                AnnotatedString("guest:mock@service.example")
            )
            ui.frames()
            assertThat(ui.waitTag("simulation_domain").config[SemanticsProperties.EditableText].text).isEmpty()
            ui.waitTag("simulation_domain").config[SemanticsActions.SetText].action!!.invoke(
                AnnotatedString("https://пример.рф:8443/path?token=test-token")
            )
            ui.frames()
            assertThat(ui.waitTag("simulation_domain").config[SemanticsProperties.EditableText].text).isEqualTo("xn--e1afmkfd.xn--p1ai")
            fun compare() {
                ui.clickTag("path_compare_open")
                val list = ui.waitTag("path_versions")
                ui.waitTag("path_version_RUNNING")
                ui.waitTag("path_version_SAVED")
                if (ui.find("path_version_DRAFT") == null) {
                    assertThat(list.config[SemanticsActions.ScrollToIndex].action!!.invoke(3)).isTrue()
                }
                ui.waitTag("path_version_DRAFT")
                val words = nodes(scene).flatMap(::texts)
                assertThat(words).contains("Блокировать трафик")
                assertThat(words).contains("Напрямую")
                ui.clickTag("path_compare_close")
            }
            compare()
            ui.clickTag("simulation_SAVED")
            assertThat(ui.waitTag("simulation_SAVED").config[SemanticsProperties.Selected]).isTrue()
            compare()
            ui.clickTag("path_compare_open")
            ui.waitTag("path_version_DRAFT")
            screenshot(scene, "windows-expert-path-versions")
            ui.clickTag("path_compare_close")
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `one close action dismisses the drawer or the selection on the docked rail`() {
        val tree = PolicyTree(
            PolicyScope.Device,
            listOf(
                PolicyNode(
                    "office", title = "Офисный маршрут",
                    conditions = RuleConditions(
                        blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("office.example")))
                    ),
                    target = PolicyTarget.Direct
                )
            )
        )
        for (width in listOf(760, 1440)) {
            val state = mutableStateOf(ExpertUiState(NetworkPolicy(device = tree), reducedMotion = true))
            val scene = ImageComposeScene(width, 830, Density(1f)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    DesktopExpert(state.value, {})
                }
            }
            fun frame() = repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render().close()
            }
            fun clickable(text: String) = nodes(scene).filter { text in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            fun tagged(tag: String) = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            fun openProperties() {
                tagged("branch-map-node:office").config[SemanticsActions.OnClick].action!!.invoke()
                frame()
                tagged("branch-map-actions").config[SemanticsActions.OnClick].action!!.invoke()
                frame()
                clickable("Свойства").single().config[SemanticsActions.OnClick].action!!.invoke()
                frame()
            }
            try {
                frame()
                tagged(ExpertPage.ROUTES.title).config[SemanticsActions.OnClick].action!!.invoke()
                frame()
                tagged("branch-map-node:office").config[SemanticsActions.RequestFocus].action!!.invoke()
                frame()
                openProperties()
                val close = clickable("Закрыть").single()
                assertThat(close.config.getOrNull(SemanticsProperties.TestTag) == "panel_close").isEqualTo(width == 760)
                close.config[SemanticsActions.OnClick].action!!.invoke()
                frame()
                assertThat(clickable("Закрыть")).isEmpty()
                assertThat(
                    nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "workspace_inspector" }
                ).isEqualTo(width == 1440)
                assertThat(clickable("Офисный маршрут").any { it.config.getOrNull(SemanticsProperties.Focused) == true }).isTrue()
                if (width == 760) {
                    openProperties()
                    state.value = ExpertUiState(NetworkPolicy(), reducedMotion = true)
                    frame()
                    clickable("Закрыть").single().config[SemanticsActions.OnClick].action!!.invoke()
                    frame()
                    assertThat(clickable("Офисный маршрут")).isEmpty()
                    assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.Focused) == true }).isTrue()
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `configs tile counts the library separately from ready runtime exits`() {
        val state = ExpertUiState(
            NetworkPolicy(), profiles = listOf(ExpertProfile("office", "Офис"), ExpertProfile("home", "Дом")),
        )
        val runtime = listOf(
            ExpertExit("primary", "Основной", "Офис", ExitPhase.READY),
            ExpertExit("backup", "Запасной", "Офис", ExitPhase.SLEEPING),
            ExpertExit("reserve", "Резерв", "Дом", ExitPhase.FAILED),
        )
        listOf(state, state.copy(phase = ExpertPhase.RUNNING, exits = runtime)).forEach { snapshot ->
            val opened = mutableListOf<ExpertPage>()
            val scene = ImageComposeScene(690, 180, Density(1f)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    ExpertSummaryTiles(snapshot, opened::add)
                }
            }
            try {
                scene.render().close()
                val tile = nodes(scene).single { "Конфиги" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
                assertThat(texts(tile)).contains("2 всего ›")
                if (snapshot.exits.isEmpty()) {
                    assertThat(texts(tile).any { it.contains("Выходы готовы") }).isFalse()
                } else {
                    assertThat(texts(tile)).contains("Выходы готовы · 1 из 3")
                }
                tile.config[SemanticsActions.OnClick].action!!.invoke()
                assertThat(opened).containsExactly(ExpertPage.EXITS)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `the bottom bar fixes the three expert destinations`() {
        assertThat(ExpertNavPages.map { it.title }).containsExactly("Пульт", "Схема", "Диагностика").inOrder()
        assertThat(ExpertNavPages).doesNotContain(ExpertPage.PROTECTION)
    }

    @Test
    fun `uptime is shown only for a confirmed running tunnel`() {
        val running = ExpertUiState(
            NetworkPolicy(),
            phase = ExpertPhase.RUNNING,
            runningSinceEpochMs = 0,
            tunnelHealth = ExpertTunnelHealth.HEALTHY
        )
        fun label(state: ExpertUiState, now: Long) =
            ExpertUptime.label(state.pultStatus, state.runningSinceEpochMs, now)
        assertThat(label(running, ((14 * 24 + 6) * 60 + 12) * 60_000L)).isEqualTo("14 дн 06 ч")
        assertThat(label(running.copy(runningSinceEpochMs = null), 1_000)).isNull()
        assertThat(label(running.copy(phase = ExpertPhase.STOPPED), 1_000)).isNull()
        assertThat(label(running.copy(tunnelHealth = ExpertTunnelHealth.PENDING), 120_000)).isNull()
        assertThat(label(running.copy(phase = ExpertPhase.APPLYING), 120_000)).isEqualTo("2 мин")
    }

    @Test
    fun `splash marker is written once`() {
        val dir = Files.createTempDirectory("lernet-splash")
        val memory = DesktopExpertSplashMemory(dir)
        assertThat(memory.seen()).isFalse()
        memory.markSeen()
        assertThat(memory.seen()).isTrue()
        assertThat(DesktopExpertSplashMemory(dir).seen()).isTrue()
    }

    @Test
    fun `sidebar and the map section menu switch pages without starting networking`() {
        val intents = mutableListOf<ExpertIntent>()
        val state = ExpertUiState(
            NetworkPolicy(), administrator = true, reducedMotion = true,
            phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = ExpertTunnelHealth.HEALTHY, appliedRevision = 0,
            runningSinceEpochMs = System.currentTimeMillis() - ((14 * 24 + 6) * 60 + 12) * 60_000L,
        )
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(
                        state,
                        intents::add,
                        chrome = DesktopExpertChrome(
                            topChrome = { DesktopModeTabs(true, {}, reducedMotion = true) },
                        ),
                    )
                }
            }
        }
        try {
            screenshot(scene, "windows-expert-v2-pult")
            assertThat(nodes(scene).any { "14 дн 06 ч" in texts(it) }).isTrue()
            // Sidebar to the window top: brand above mode tabs; sections stay in the left column.
            val brand = nodes(scene).first { "для Windows" in texts(it) }
            assertThat(brand.boundsInRoot.top).isAtMost(40f)
            val vpnTab = nodes(scene).first { "VPN" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            assertThat(vpnTab.boundsInRoot.left).isAtLeast(196f)
            // N1: the bottom navigation leaves the library at the left.
            listOf("Схема" to "schema", "Диагностика" to "events", "Пульт" to "pult").forEach { (title, file) ->
                val tab = nodes(scene).first {
                    it.config.getOrNull(SemanticsProperties.TestTag) == title && it.config.getOrNull(SemanticsActions.OnClick) != null
                }
                assertThat(tab.boundsInRoot.left).isAtLeast(196f)
                assertThat(tab.boundsInRoot.bottom).isAtLeast(840f)
                tab.config[SemanticsActions.OnClick].action!!.invoke()
                screenshot(scene, "windows-expert-v2-$file")
            }
            openExits(scene)
            screenshot(scene, "windows-expert-v2-configs")
            assertThat(intents).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `splash renders with frame`() {
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Box(Modifier.fillMaxSize()) { DesktopExpertSplash() }
            }
        }
        try {
            screenshot(scene, "windows-expert-v2-splash")
            assertThat(nodes(scene).any { "Эксперт" in texts(it) }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `configs page shows subscription folder with globe and copy action`() {
        val state = subscriptionState()
        val scene = ImageComposeScene(1440, 1100, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(
                        state,
                        {},
                        library = ExpertLibraryActions(
                            onCopyProfile = { "copy-$it" },
                            onRefreshSubscription = { "Список обновлён" },
                        ),
                    )
                }
            }
        }
        try {
            openExits(scene)
            screenshot(scene, "windows-expert-subscription-configs")
            assertThat(nodes(scene).any { "Подписка · example.com" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { "Сингапур" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { "Обновить список" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { "Скопировать себе" in texts(it) }).isTrue()
            assertThat(nodes(scene).any { texts(it).any { t -> "из подписки" in t } }).isTrue()
        } finally {
            scene.close()
        }
    }

    @Test
    fun `sleeping exit remains legible and wakeable in a narrow inspector at large scale`() {
        val sleeping = ExpertExit(
            "doze", "Работа · резерв", "Германия",
            ExitPhase.SLEEPING, coldStart = true, canWake = true,
            reason = "Ждём первое соединение", profileId = "de", activeFlows = 0
        )
        val state = ExpertUiState(
            NetworkPolicy(), administrator = true, reducedMotion = true,
            profiles = listOf(ExpertProfile("de", sleeping.name, protocol = "SOCKS")), exits = listOf(sleeping)
        )
        val commands = mutableListOf<ExpertIntent>()
        val scene = ImageComposeScene(424, 940, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ExpertExits(state, commands::add, Modifier.fillMaxSize())
                }
            }
        }
        try {
            screenshot(scene, "windows-exits-compact-150")
            val card = nodes(scene, merged = false).single { it.config.getOrNull(SemanticsProperties.TestTag) == "exit_compact_doze" }
            assertThat(card.boundsInRoot.width).isAtLeast(360f)
            assertThat(card.boundsInRoot.height).isGreaterThan(80f)
            for (label in listOf("Отклик · —", "Соединений · 0", "Ждём первое соединение")) {
                assertThat(nodes(scene).any { label in texts(it) }).isTrue()
            }
            val wake = nodes(scene).single { "Разбудить" in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            wake.config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(commands).containsExactly(ExpertIntent.WakeExit("doze"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun `configs page is one table with state, latency and the next action`() {
        val exits = listOf(
            ExpertExit(
                "a",
                "Amsterdam",
                "Европа · постоянный",
                ExitPhase.READY,
                latencyMs = 42,
                activeFlows = 14,
                canSleep = true
            ),
            ExpertExit(
                "o", "Офис (WireGuard)",
                "Работа · холодный", ExitPhase.READY, latencyMs = 18, activeFlows = 3,
                coldStart = true, reason = "Проснулся для mail.corp.example · уснёт после 30 мин тишины", canSleep = true
            ),
            ExpertExit(
                "t", "Tokyo", "Работа · холодный", ExitPhase.SLEEPING, coldStart = true,
                reason = "Уснул 21:12 · 30 мин без трафика", canWake = true
            ),
            ExpertExit(
                "h", "Helsinki", "Европа · постоянный", ExitPhase.FAILED,
                reason = "Не отвечает с 20:41 · TLS: время ожидания истекло · проверяем раз в 5 мин"
            ),
        )
        val state = ExpertUiState(
            NetworkPolicy(), administrator = true, reducedMotion = true, phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = ExpertTunnelHealth.HEALTHY, appliedRevision = 0, exits = exits,
        )
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(state, {})
                }
            }
        }
        try {
            openExits(scene)
            screenshot(scene, "windows-expert-v2-configs-table")
            listOf("КОНФИГ", "СОСТОЯНИЕ", "ОТКЛИК", "Amsterdam", "42 мс", "Разбудить", "Усыпить").forEach { word ->
                assertThat(nodes(scene).any { word in texts(it) }).isTrue()
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun `failover distinguishes confirmed protection and an unknown guard and folds long reports`() {
        val now = System.currentTimeMillis()
        val report = FailoverReport(
            "Европа",
            listOf(
                FailoverAttempt("Amsterdam", "сервер не отвечает", now - 120_000),
                FailoverAttempt("Frankfurt", "сервер отвечает, но трафик через него не идёт", now - 60_000),
                FailoverAttempt("Helsinki", "TLS: время ожидания истекло", now),
            ),
            "1 мин 10 с",
        )
        val scene = ImageComposeScene(620, 336, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    Box(Modifier.fillMaxSize()) { FailoverReportCard(report, TrafficBoundary.WINDOWS_ACTIVE) }
                }
            }
        }
        try {
            screenshot(scene, "windows-basic-all-configs-down")
            assertThat(nodes(scene).flatMap(::texts)).contains(TrafficBoundary.WINDOWS_ACTIVE.description)
            assertThat(nodes(scene).any { "Frankfurt" in texts(it) }).isTrue()
        } finally {
            scene.close()
        }
        val longReport = report.copy(
            attempts = (1..8).map { n ->
                FailoverAttempt("Запад · узел $n", "Сервер не отвечает", now - 80_000 + n * 10_000L)
            }
        )
        val narrow = ImageComposeScene(350, 820, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        FailoverReportCard(longReport, TrafficBoundary.WINDOWS_UNCONFIRMED)
                    }
                }
            }
        }
        try {
            screenshot(narrow, "windows-recovery-unknown-150")
            assertThat(nodes(narrow).flatMap(::texts)).contains(TrafficBoundary.WINDOWS_UNCONFIRMED.description)
            assertThat(nodes(narrow).flatMap(::texts)).doesNotContain("Запад · узел 1")
            fun toggle() {
                val key = nodes(narrow).single { it.config.getOrNull(SemanticsProperties.TestTag) == "failover_history" }
                key.config[SemanticsActions.OnClick].action!!.invoke()
                repeat(5) { narrow.render().close() }
            }
            toggle()
            assertThat(nodes(narrow).flatMap(::texts)).contains("Запад · узел 1")
            toggle()
            assertThat(nodes(narrow).flatMap(::texts)).doesNotContain("Запад · узел 1")
        } finally {
            narrow.close()
        }
    }

    private fun openExits(scene: ImageComposeScene) {
        repeat(3) { scene.render(it * 50_000_000L).close() }
        val tab = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_exits_open" }
        tab.config[SemanticsActions.OnClick].action!!.invoke()
    }

    private fun screenshot(scene: ImageComposeScene, name: String) {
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

    private fun nodes(scene: ImageComposeScene, merged: Boolean = true): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(if (merged) it.rootSemanticsNode else it.unmergedRootSemanticsNode) }
    }

    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun confirmedMember(): ExpertUiState {
        val folder = PolicyTarget.Folder("work", null)
        val device = PolicyTree(PolicyScope.Device)
        val active = NetworkPolicy(revision = 8, device = device.copy(defaultTarget = folder))
        val saved = NetworkPolicy(revision = 9, device = device.copy(defaultTarget = PolicyTarget.Block))
        val initial = ExpertUiState(
            saved, saved.copy(device = device),
            profiles = listOf(
                ExpertProfile("server", "Германия", "work"), ExpertProfile("reserve", "Нидерланды", "work")
            ),
            runningSinceEpochMs = System.currentTimeMillis() - 3_720_000,
            appliedTemplateId = PolicyWorkspace.DEFAULT_TEMPLATE_ID,
            exits = listOf(
                ExpertExit(
                    "primary", "Германия", "Работа", ExitPhase.READY,
                    profileId = "server", folderId = "work", latencyMs = 57, activeFlows = 2
                ),
                ExpertExit(
                    "backup", "Нидерланды", "Работа", ExitPhase.FAILED,
                    profileId = "reserve", folderId = "work", reason = "Нет ответа"
                )
            ),
            folders = listOf(ExpertFolder("work", "Работа")), phase = ExpertPhase.RUNNING, appliedRevision = 8, applied = active,
            desiredEnabled = true, tunnelHealth = ExpertTunnelHealth.HEALTHY, reducedMotion = true,
            outputReading = ExpertOutputReading(
                folder,
                ExpertExitKey("server", folderId = "work"), ExitPhase.READY, 57, 1
            )
        )
        return initial.copy(
            appliedProgram = PolicyProgramCompiler.compile(
                active, initial.inventory, RoutePlatform.WINDOWS
            )
        )
    }

    private fun subscriptionState(): ExpertUiState {
        val subUrl = "https://example.com/sub"
        val folders = listOf(
            ExpertFolder("work", "Работа"),
            ExpertFolder("sub", "Подписка · example.com", subUrl),
        )
        val profiles = listOf(
            ExpertProfile("nl", "Нидерланды", folderId = "work", protocol = "VLESS"),
            ExpertProfile("de", "Германия", folderId = "work", protocol = "VLESS"),
            ExpertProfile("sg", "Сингапур", folderId = "sub", protocol = "VLESS", subscriptionUrl = subUrl),
            ExpertProfile("jp", "Токио", folderId = "sub", protocol = "VLESS", subscriptionUrl = subUrl),
            ExpertProfile("us", "США", folderId = "sub", protocol = "VLESS", subscriptionUrl = subUrl),
        )
        val policy = NetworkPolicy(
            folderPolicies = listOf(
                FolderPolicy(folderId = "work", selection = FolderSelection.PREFERRED, preferredProfileId = "nl", autoSwap = true),
                FolderPolicy(folderId = "sub", selection = FolderSelection.STABLE, preferredProfileId = "sg", autoSwap = true),
            ),
        )
        val exits = listOf(
            ExpertExit(
                "nl",
                "Нидерланды",
                "Работа",
                ExitPhase.READY,
                profileId = "nl",
                folderId = "work",
                latencyMs = 38,
                activeFlows = 5
            ),
            ExpertExit(
                "sg",
                "Сингапур",
                "Подписка",
                ExitPhase.READY,
                profileId = "sg",
                folderId = "sub",
                latencyMs = 64,
                activeFlows = 2
            ),
            ExpertExit(
                "jp",
                "Токио",
                "Подписка",
                ExitPhase.READY,
                profileId = "jp",
                folderId = "sub",
                latencyMs = 91
            ),
        )
        return ExpertUiState(
            policy, administrator = true, reducedMotion = true, phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = ExpertTunnelHealth.HEALTHY, appliedRevision = 0,
            profiles = profiles, folders = folders, exits = exits,
        )
    }

    private inner class ReviewScene(private val scene: ImageComposeScene) {
        fun frames() = repeat(4) {
            Snapshot.sendApplyNotifications()
            scene.render().close()
        }
        fun find(tag: String) = nodes(scene).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun waitTag(tag: String): SemanticsNode {
            val until = System.nanoTime() + 8_000_000_000L
            do {
                frames()
                find(tag)?.let { return it }
                Thread.sleep(8)
            } while (System.nanoTime() < until)
            screenshot(scene, "failed-path-versions")
            error(
                "Missing $tag. " + nodes(scene).mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
                    .filter { it.startsWith("path_") || it.startsWith("simulation_") } + nodes(scene).flatMap(::texts).takeLast(14)
            )
        }
        fun clickTag(tag: String) {
            waitTag(tag).config[SemanticsActions.OnClick].action!!.invoke()
            frames()
        }
    }
}
