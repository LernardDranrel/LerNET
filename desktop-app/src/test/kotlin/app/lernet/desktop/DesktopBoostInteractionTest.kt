package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.model.BoostService
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostIssue
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.boost.BoostObservation
import app.lernet.engine.boost.BoostOutcome
import app.lernet.engine.boost.BoostRuntime
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.InstrumentAppearance
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopBoostInteractionTest : BasicRenderFixture() {
    @Test
    fun `folder menu exposes automatic Boost and saves without a service`() {
        val store = DesktopStore(Files.createTempDirectory("lernet-boost-menu"))
        val group = StoredGroup("media", "Медиа")
        val policy = FolderConnection(countries = mapOf("de" to "DE", "nl" to "NL"))
        fun profile(id: String, name: String, port: Int): StoredProfile {
            val outbound = StoredOutbound(
                "exit-$id", "proxy", "socks",
                """{"type":"socks","server":"127.0.0.1","server_port":$port}"""
            )
            return StoredProfile(id, name, "JSON_PASTE", listOf(outbound), outbound.id, groupId = group.id)
        }
        store.save(
            StoredState(
                groups = listOf(group.copy(connection = policy)), mode = "PROXY", autostart = false,
                profiles = listOf(profile("de", "Франкфурт", 10001), profile("nl", "Амстердам", 10002)),
                selectedProfileId = "de", selectedFolderId = group.id
            )
        )
        val controller = DesktopController(store)
        val scene = ImageComposeScene(1180, 760, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(
                            controller,
                            DesktopNavigation({}, onOpenNetwork = {}),
                            preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                            appearance = DesktopAppearance(reducedMotion = true),
                        )
                    }
                }
            }
        }
        try {
            click(scene, "Действия с папкой")
            screenshot(scene, "windows-boost-folder-menu")
            click(scene, "Boost")
            screenshot(scene, "windows-boost-off")
            click(scene, "Смена выхода по сервисам")
            screenshot(scene, "windows-boost-consent")
            assertThat(store.load().groups.single().connection.boost.enabled).isFalse()
            click(scene, "Включить Boost")
            awaitNode(scene, "Домены определяются автоматически") { "Домены определяются автоматически" in texts(it) }
            screenshot(scene, "windows-boost-enabled")
            click(scene, "Статистика Boost")
            screenshot(scene, "windows-boost-statistics")
            awaitNode(scene, "Проверок пока нет") { "Проверок пока нет" in texts(it) }
            awaitNode(scene, "Вернуться к настройкам") { "Вернитесь в настройки Boost и нажмите «Сохранить»." in texts(it) }
            click(scene, "Назад")
            click(scene, "Сохранить")
            assertThat(store.load().groups.single().connection.boost).isEqualTo(policy.boost.copy(enabled = true))
            controller.choices.select("de")
            assertThat(store.load().selectedFolderId).isNull()
            click(scene, "Действия с папкой")
            click(scene, "Boost")
            awaitNode(scene, "Домены определяются автоматически") { "Домены определяются автоматически" in texts(it) }
            screenshot(scene, "windows-boost-choose-folder")
            click(scene, "Выбрать папку на пульте")
            assertThat(store.load().selectedFolderId).isEqualTo("media")
            assertThat(store.load().selectedProfileId).isEqualTo("de")
            awaitNode(scene, "Boost на пульте") { it.config.getOrNull(SemanticsProperties.TestTag) == "home_boost" }
            screenshot(scene, "windows-boost-folder-mounted")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test fun lookupByExitAndPreviousProbeWorksFromTheDesktopFolder() {
        val members = (1..150).map { "p$it" to "Выход $it" }
        val service = requireNotNull(BoostService.draft("mail", "Почта", "mail.test", "https://mail.test/health"))
        val policy = FolderConnection(
            boost = FolderBoost(enabled = true, services = listOf(service))
        )
        val runtime = BoostRuntime(
            CoroutineScope(EmptyCoroutineContext),
            now = { 100_000L }
        )
        val network = BoostNetwork.identify("alpha", "Кабель")
        val alternate = BoostNetwork.identify("beta", "Мобильная сеть")
        fun add(
            id: String,
            ok: Boolean,
            url: String = service.probeUrl,
            source: BoostNetwork = network
        ) {
            runtime.journal.record(
                BoostObservation(
                    "test", service.id, url, id, source, 96_000,
                    if (ok) BoostOutcome.REPLY else BoostOutcome.TIMEOUT, if (ok) 27 else null
                )
            )
        }
        members.forEach { (id, _) -> add(id, true) }
        repeat(5) { tick ->
            add("p1", tick > 1)
            add("p2", true)
        }
        add("p2", false, source = alternate)
        runtime.journal.record(
            BoostObservation(
                "test", service.id, "https://mail.test/private-test-only", "p2", network, 96_000,
                BoostOutcome.ERROR, issue = BoostIssue.CERTIFICATE
            )
        )
        val scene = ImageComposeScene(960, 735, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(125, true) {
                        FolderConnectionDialog(
                            FolderSource("База", members = members, initial = policy, autoSwap = true),
                            session = FolderSession(folderId = "test", boostRuntime = runtime),
                            initialPage = FolderPage.BOOST,
                            close = {},
                        ) { _, _ -> error("Read only") }
                    }
                }
            }
        }
        try {
            click(scene, "Статистика Boost")
            click(scene, "Все сети")
            click(scene, "Кабель")
            awaitNode(scene, "best") { texts(it).any { value -> "Выше доля ответов у «Выход 2»" in value } }
            click(scene, "Все выходы с замерами · 150")
            val field = awaitNode(scene, "filter") { it.config.getOrNull(SemanticsProperties.TestTag) == "boost_report_search" }
            assertThat(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Выход 150"))).isTrue()
            awaitNode(scene, "last") { "Выход 150" in texts(it) }
            screenshot(scene, "windows-boost-last-exit-125")
            click(scene, "Назад")
            click(scene, "Почта")
            click(scene, "Только со сбоями · 2")
            awaitNode(scene, "two causes") { texts(it).contains("Ошибки · 1") }
            awaitNode(scene, "two timeouts") { texts(it).contains("Таймауты · 2") }
            awaitNode(scene, "service comparison") { texts(it).contains("Выше доля ответов у «Выход 2» · 6 из 6") }
            assertThat(nodes(scene).flatMap(::texts).none { "private-test-only" in it }).isTrue()
            screenshot(scene, "windows-boost-services-125")
            click(scene, "Прежний · mail.test · проверок 1")
            awaitNode(scene, "previous") { texts(it).any { value -> "История прежнего адреса" in value } }
            awaitNode(scene, "certificate") { texts(it).any { value -> "Сертификат не прошёл проверку" in value } }
            assertThat(nodes(scene).flatMap(::texts).any { "private-test-only" in it }).isFalse()
            screenshot(scene, "windows-boost-previous-endpoint-125")
            assertThat(runtime.journal.observations.value.size).isEqualTo(162)
        } finally {
            scene.close()
        }
    }

    @Test fun aBoostServiceCannotOverwriteAReplacementOrRecreateARemovedTarget() {
        fun policy(name: String, host: String) = FolderConnection(
            boost = FolderBoost(enabled = true, services = listOf(requireNotNull(BoostService.draft("m", name, host, ""))))
        )
        var source by mutableStateOf(policy("Почта", "mail.test"))
        var saved: FolderConnection? = null
        val scene = ImageComposeScene(420, 688, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(150, true) {
                        FolderConnectionDialog(
                            FolderSource(
                                "База",
                                members = listOf("a" to "Первый", "b" to "Второй"),
                                initial = source,
                                autoSwap = true,
                            ),
                            session = FolderSession(folderId = "test"),
                            initialPage = FolderPage.BOOST,
                            close = { error("Lost folder edits") },
                        ) { _, draft -> saved = draft }
                    }
                }
            }
        }
        fun tagged(id: String) = awaitNode(scene, id) { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun action(id: String) = tagged(id).config[SemanticsActions.OnClick].action!!
        fun tap(id: String) {
            assertThat(action(id).invoke()).isTrue()
        }
        try {
            tap("boost_service_0")
            tap("boost_service_remove")
            val remove = action("boost_service_remove_confirm")
            source = policy("Видео", "video.test")
            repeat(8) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
            remove.invoke()
            tagged("boost_service_changed")
            assertThat(tagged("boost-service-domains").config[SemanticsProperties.EditableText].text).isEqualTo("mail.test")
            screenshot(scene, "windows-boost-service-replaced-150")
            tap("boost_service_cancel")
            tap("boost_service_0")
            assertThat(tagged("boost-service-domains").config[SemanticsProperties.EditableText].text).isEqualTo("video.test")
            val title = tagged("boost-service-name")
            check(title.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Работа")))
            val apply = action("boost_service_done")
            source = FolderConnection()
            tagged("boost_service_changed")
            apply.invoke()
            assertThat(tagged("boost-service-name").config[SemanticsProperties.EditableText].text).isEqualTo("Работа")
            tap("boost_service_cancel")
            tap("folder_stay")
            tagged("boost_service_changed")
            tap("boost_service_cancel")
            tap("folder_discard")
            assertThat(saved).isNull()
            tap("folder-boost-save")
            assertThat(saved).isEqualTo(source)
        } finally {
            scene.close()
        }
    }

    @Test fun serviceSetupAndDiscardAreReversibleAndTheLastRemovalDoesNotStartDiscovery() {
        val existing = requireNotNull(BoostService.draft("m", "Почта", "mail.test", ""))
        val policy = FolderConnection(
            boost = FolderBoost(enabled = true, services = listOf(existing))
        )
        var saved: FolderConnection? = null
        val scene = ImageComposeScene(420, 688, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(150, true) {
                        FolderConnectionDialog(
                            FolderSource(
                                "База",
                                members = listOf("a" to "Первый", "b" to "Второй"),
                                initial = policy,
                                autoSwap = true,
                            ),
                            session = FolderSession(folderId = "test"),
                            initialPage = FolderPage.BOOST,
                            close = { error("Lost folder edits") },
                        ) { _, draft -> saved = draft }
                    }
                }
            }
        }
        fun tagged(id: String) = awaitNode(scene, id) { it.config.getOrNull(SemanticsProperties.TestTag) == id }
        fun tap(id: String) {
            assertThat(tagged(id).config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            scene.render(nextFrame()).close()
        }
        fun change(id: String, value: String) {
            assertThat(tagged(id).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))).isTrue()
            scene.render(nextFrame()).close()
        }
        try {
            tap("folder-boost-add")
            change("boost-service-domains", "https://пример.рф/watch?not-saved=private")
            tap("boost_extract_host")
            screenshot(scene, "windows-boost-idn-150")
            assertThat(nodes(scene).flatMap(::texts).any { "not-saved" in it }).isFalse()
            change("boost-service-name", "Кино")
            change("boost-service-url", "https://mail.test/")
            assertThat(tagged("boost_service_done").config.contains(SemanticsProperties.Disabled)).isTrue()
            tap("boost_default_url")
            assertThat(tagged("boost_service_done").config.contains(SemanticsProperties.Disabled)).isFalse()
            tap("boost_service_done")
            tap("boost_service_1")
            assertThat(tagged("boost-service-name").config[SemanticsProperties.EditableText].text).isEqualTo("Кино")
            tap("boost_service_remove")
            tap("boost_service_remove_confirm")
            tap("boost_service_0")
            tap("boost_service_remove")
            screenshot(scene, "windows-boost-last-target-150")
            tap("boost_service_remove_confirm")
            click(scene, "Назад")
            screenshot(scene, "windows-boost-exit-draft-150")
            tap("folder_stay")
            assertThat(saved).isNull()
            tap("folder-boost-save")
            assertThat(checkNotNull(saved).boost.enabled).isFalse()
            assertThat(checkNotNull(saved).boost.services).isEmpty()
        } finally {
            scene.close()
        }
    }

    @Test fun theShelfSummaryOpensBoostReadingsWithNoSettingsStepOrNewProbe() {
        val store = DesktopStore(Files.createTempDirectory("lernet-library-check-report"))
        val policy = FolderConnection(boost = FolderBoost(enabled = true))
        val group = StoredGroup("base", "База", connection = policy)
        fun profile(id: String) = StoredProfile(
            id, id, "JSON_PASTE",
            listOf(
                StoredOutbound(id, "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}""")
            ),
            id, groupId = "base"
        )
        store.save(
            StoredState(
                groups = listOf(group), mode = "PROXY", autostart = false, crashGuard = false,
                profiles = listOf(profile("de"), profile("nl")), selectedProfileId = "de"
            )
        )
        val controller = DesktopController(store, runtime = WindowsRuntime(coreExecutable = { error("Offline library") }))
        val readings = mapOf("de" to ProbeResult(latencyMs = 17))
        val scene = ImageComposeScene(460, 750, Density(1f, 1.25f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val ui by controller.state.collectAsState()
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    ConfigList(
                        DesktopShelfSource(
                            ui.saved,
                            tunnel = TunnelSnapshot(TunnelStatus.STOPPED),
                            probes = readings,
                        ),
                        controller,
                        commands = ShelfCommands(
                            onImport = {},
                            onGroupRoutes = {},
                            onExportGroup = {},
                            onSelect = { error("Unexpected connection") },
                        ),
                        interaction = ShelfInteraction(compact = true),
                    ) {}
                }
            }
        }
        try {
            fun activate(key: String) {
                val button = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
                check(button.config[SemanticsActions.OnClick].action!!.invoke())
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    scene.render(nextFrame()).close()
                }
            }
            activate("library_check_summary")
            screenshot(scene, "windows-library-boost-link")
            activate("library_overview_boost")
            assertThat(nodes(scene).flatMap(::texts)).containsAtLeast("Статистика Boost", "Папка · База")
            screenshot(scene, "windows-library-boost-direct")
            activate("boost_report_settings")
            assertThat(nodes(scene).flatMap(::texts)).contains("Boost · База")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(controller.boostRuntime.journal.observations.value).isEmpty()
            assertThat(store.load().selectedProfileId).isEqualTo("de")
        } finally {
            scene.close()
            controller.close()
        }
    }
}
