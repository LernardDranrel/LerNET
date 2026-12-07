package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.desktop.DesktopModeTabs
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.routing.policy.FolderPolicy
import app.lernet.routing.policy.FolderSelection
import app.lernet.routing.policy.NetworkPolicy
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class DesktopExpertV2Test {
    @Test
    fun `one close action dismisses the drawer or the selection on the docked rail`() {
        val tree = app.lernet.routing.policy.PolicyTree(app.lernet.routing.policy.PolicyScope.Device,
            listOf(app.lernet.routing.policy.PolicyNode("office", title = "Офисный маршрут", conditions = app.lernet.routing.RuleConditions(
                blocks = listOf(app.lernet.routing.ConditionBlock(app.lernet.routing.ConditionKind.DOMAIN, listOf("office.example")))),
                target = app.lernet.routing.policy.PolicyTarget.Direct)))
        for (width in listOf(760, 1440)) {
            val state = androidx.compose.runtime.mutableStateOf(ExpertUiState(NetworkPolicy(device = tree), reducedMotion = true))
            val scene = ImageComposeScene(width, 830, Density(1f)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    DesktopExpert(state.value, {})
                }
            }
            fun frame() = repeat(6) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); scene.render().close() }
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
                assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "workspace_inspector" }).isEqualTo(width == 1440)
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
            } finally { scene.close() }
        }
    }

    @Test
    fun `configs tile counts the library separately from ready runtime exits`() {
        val state = ExpertUiState(
            NetworkPolicy(), profiles = listOf(ExpertProfile("office", "Офис"), ExpertProfile("home", "Дом")),
        )
        val runtime = listOf(
            ExpertExit("primary", "Основной", "Офис", app.lernet.engine.policy.ExitPhase.READY),
            ExpertExit("backup", "Запасной", "Офис", app.lernet.engine.policy.ExitPhase.SLEEPING),
            ExpertExit("reserve", "Резерв", "Дом", app.lernet.engine.policy.ExitPhase.FAILED),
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
                if (snapshot.exits.isEmpty()) assertThat(texts(tile).any { it.contains("Выходы готовы") }).isFalse()
                else assertThat(texts(tile)).contains("Выходы готовы · 1 из 3")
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
        val running = ExpertUiState(NetworkPolicy(), phase = ExpertPhase.RUNNING, runningSinceEpochMs = 0, tunnelHealth = app.lernet.engine.policy.ExpertTunnelHealth.HEALTHY)
        fun label(state: ExpertUiState, now: Long) =
            app.lernet.engine.policy.ExpertUptime.label(state.pultStatus, state.runningSinceEpochMs, now)
        assertThat(label(running, ((14 * 24 + 6) * 60 + 12) * 60_000L)).isEqualTo("14 дн 06 ч")
        assertThat(label(running.copy(runningSinceEpochMs = null), 1_000)).isNull()
        assertThat(label(running.copy(phase = ExpertPhase.STOPPED), 1_000)).isNull()
        assertThat(label(running.copy(tunnelHealth = app.lernet.engine.policy.ExpertTunnelHealth.PENDING), 120_000)).isNull()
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
            tunnelHealth = app.lernet.engine.policy.ExpertTunnelHealth.HEALTHY, appliedRevision = 0,
            runningSinceEpochMs = System.currentTimeMillis() - ((14 * 24 + 6) * 60 + 12) * 60_000L,
        )
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                androidx.compose.material3.Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(
                        state, intents::add,
                        topChrome = { DesktopModeTabs(true, {}, reducedMotion = true) },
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
            ExpertExit("nl", "Нидерланды", "Работа", app.lernet.engine.policy.ExitPhase.READY, profileId = "nl", folderId = "work", latencyMs = 38, activeFlows = 5),
            ExpertExit("sg", "Сингапур", "Подписка", app.lernet.engine.policy.ExitPhase.READY, profileId = "sg", folderId = "sub", latencyMs = 64, activeFlows = 2),
            ExpertExit("jp", "Токио", "Подписка", app.lernet.engine.policy.ExitPhase.READY, profileId = "jp", folderId = "sub", latencyMs = 91),
        )
        val state = ExpertUiState(
            policy, administrator = true, reducedMotion = true, phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = app.lernet.engine.policy.ExpertTunnelHealth.HEALTHY, appliedRevision = 0,
            profiles = profiles, folders = folders, exits = exits,
        )
        val scene = ImageComposeScene(1440, 1100, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                androidx.compose.material3.Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopExpert(
                        state, {},
                        onCopyProfile = {},
                        onRefreshSubscription = {},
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
    fun `configs page is one table with state, latency and the next action`() {
        val exits = listOf(
            ExpertExit("a", "Amsterdam", "Европа · постоянный", app.lernet.engine.policy.ExitPhase.READY, latencyMs = 42, activeFlows = 14, canSleep = true),
            ExpertExit("o", "Офис (WireGuard)", "Работа · холодный", app.lernet.engine.policy.ExitPhase.READY, latencyMs = 18, activeFlows = 3,
                coldStart = true, reason = "Проснулся для mail.corp.example · уснёт после 30 мин тишины", canSleep = true),
            ExpertExit("t", "Tokyo", "Работа · холодный", app.lernet.engine.policy.ExitPhase.SLEEPING, coldStart = true,
                reason = "Уснул 21:12 · 30 мин без трафика", canWake = true),
            ExpertExit("h", "Helsinki", "Европа · постоянный", app.lernet.engine.policy.ExitPhase.FAILED,
                reason = "Не отвечает с 20:41 · TLS: время ожидания истекло · проверяем раз в 5 мин"),
        )
        val state = ExpertUiState(
            NetworkPolicy(), administrator = true, reducedMotion = true, phase = ExpertPhase.RUNNING, desiredEnabled = true,
            tunnelHealth = app.lernet.engine.policy.ExpertTunnelHealth.HEALTHY, appliedRevision = 0, exits = exits,
        )
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                androidx.compose.material3.Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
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
    fun `failover report says which configs were tried and that traffic does not leak`() {
        val now = System.currentTimeMillis()
        val report = app.lernet.desktop.FailoverReport(
            "Европа",
            listOf(
                app.lernet.desktop.FailoverAttempt("Amsterdam", "сервер не отвечает", now - 120_000),
                app.lernet.desktop.FailoverAttempt("Frankfurt", "сервер отвечает, но трафик через него не идёт", now - 60_000),
                app.lernet.desktop.FailoverAttempt("Helsinki", "TLS: время ожидания истекло", now),
            ),
            "1 мин 10 с",
        )
        val scene = ImageComposeScene(760, 260, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                androidx.compose.material3.Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    Box(Modifier.fillMaxSize()) { app.lernet.desktop.FailoverReportCard(report) }
                }
            }
        }
        try {
            screenshot(scene, "windows-basic-all-configs-down")
            assertThat(nodes(scene).any { texts(it).any { t -> "трафик не уходит в обход" in t } }).isTrue()
            assertThat(nodes(scene).any { "Frankfurt" in texts(it) }).isTrue()
        } finally {
            scene.close()
        }
    }

    private fun openExits(scene: ImageComposeScene) {
        repeat(3) { scene.render(it * 50_000_000L).close() }
        val tab = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "expert_exits_open" }
        tab.config[SemanticsActions.OnClick].action!!.invoke()
    }

    private fun screenshot(scene: ImageComposeScene, name: String) {
        var t = 0L
        repeat(4) { scene.render(t).close(); t += 500_000_000L }
        scene.render(t).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
        }
    }

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    private fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}
