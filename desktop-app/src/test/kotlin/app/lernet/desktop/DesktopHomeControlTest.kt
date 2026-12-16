package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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
import app.lernet.engine.policy.FailoverAttempt
import app.lernet.engine.policy.FailoverReport
import app.lernet.engine.policy.PultStatus
import app.lernet.engine.policy.TrafficBoundary
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.text.SettingsWords
import app.lernet.ui.controls.ExpertControl
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopHomeControlTest : HomeRenderFixture() {
    @Test fun theFolderCountAndItsMemberKeepWholeNamesEvenOnTheNarrowestShelf() {
        val store = DesktopStore(Files.createTempDirectory("lernet-shelf-scale"))
        store.save(sample())
        DesktopController(store).use { controller ->
            for (width in listOf(218, 254, 356)) {
                verifyShelf(controller, store, width)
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
                        controller,
                        DesktopNavigation({}, onOpenNetwork = {}, onReviewExpert = { reviewed++ }),
                        preview = DesktopScreenPreview(),
                        appearance = DesktopAppearance(reducedMotion = true),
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
                controller,
                DesktopNavigation({}, onOpenNetwork = {}),
                preview = DesktopScreenPreview(),
                appearance = DesktopAppearance(
                    reducedMotion = true,
                    expertControl = owner.value,
                    topChrome = { DesktopModeTabs(false, {}, reducedMotion = true) },
                ),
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

    @Test
    fun `home has config column, centre button and real right cards`() {
        val dir = Files.createTempDirectory("lernet-home-v3")
        DesktopStore(dir).save(sample())
        val controller = DesktopController(DesktopStore(dir))
        val scene = ImageComposeScene(
            1440, 900, Density(1f),
            content = theme {
                DesktopScreen(
                    controller,
                    DesktopNavigation({}, onOpenNetwork = {}),
                    preview = DesktopScreenPreview(),
                    appearance = DesktopAppearance(
                        topChrome = {
                            DesktopModeTabs(false, {}, reducedMotion = true)
                        },
                    ),
                )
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
                        controller,
                        HomeConnection(
                            controller.state.value.saved,
                            tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                            vpn = VpnStatus.NO_CONFIG,
                            probes = emptyMap(),
                            tunnelLatencyMs = null,
                            trace = TraceSnapshot(),
                        ),
                        evidence = HomeEvidence(
                            localProxy = null,
                            tried = report,
                            diagnostics = CoreDiagnostics(connections = history),
                        ),
                        navigation = HomeCommands(onOpenRules = {}),
                        library = HomeLibraryActions(onImport = {}, onOpenLibrary = {}),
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
                        controller,
                        HomeConnection(
                            controller.state.value.saved,
                            tunnel = TunnelSnapshot(TunnelStatus.RUNNING),
                            vpn = VpnStatus.NO_CONFIG,
                            probes = emptyMap(),
                            tunnelLatencyMs = null,
                            trace = TraceSnapshot(),
                        ),
                        evidence = HomeEvidence(localProxy = null, tried = report, diagnostics = CoreDiagnostics()),
                        navigation = HomeCommands(onOpenRules = {}),
                        library = HomeLibraryActions(onImport = {}, onOpenLibrary = {}),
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
                        DesktopSettingActions({}),
                        localProxy = LocalProxyAccess(2080, "lernet-a1b2", "Xk29-fixture-password-7"),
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
                DesktopScreen(
                    controller,
                    DesktopNavigation({}, onOpenNetwork = {}),
                    preview = DesktopScreenPreview(),
                    appearance = DesktopAppearance(
                        topChrome = {
                            DesktopModeTabs(false, {}, reducedMotion = true)
                        },
                    ),
                )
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
            assertThat(texts(scene)).doesNotContain("Читаем расписание…")
            assertThat(texts(scene)).contains("История обновлений · 1")
            shot(scene, "windows-subscription-review-pending")
            assertThat(texts(scene).joinToString()).doesNotContain("example.com/sub")
            clickTag(scene, "subscription_close")
            assertThat(controller.state.value.saved.selectedProfileId).isEqualTo("nl")
            assertThat(controller.subscriptions.entry(subUrl)?.needsReview).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }

    private fun verifyShelf(controller: DesktopController, store: DesktopStore, width: Int) {
        val settings = WorkspacePaneSettings().apply { libraryWidth = width.dp }
        val scene = ImageComposeScene(
            1040, 758, Density(1f, 1.5f),
            content = theme {
                CompositionLocalProvider(LocalWorkspacePanes provides settings) {
                    DesktopScreen(
                        controller,
                        DesktopNavigation({}, onOpenNetwork = {}),
                        preview = DesktopScreenPreview(),
                        appearance = DesktopAppearance(reducedMotion = true),
                    )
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
