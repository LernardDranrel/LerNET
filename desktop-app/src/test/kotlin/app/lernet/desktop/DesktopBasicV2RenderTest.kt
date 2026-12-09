package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

/** Mockup 03: rules, journal and settings open from the top; «Дополнительно» in settings is folded. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopBasicV2RenderTest {
    private var frameTime = 0L
    private fun nextFrame() = frameTime.also { frameTime += 100_000_000 }

    @Test
    fun `folder menu exposes automatic Boost and saves without a service`() {
        val store = DesktopStore(Files.createTempDirectory("lernet-boost-menu"))
        val group = StoredGroup("media", "Медиа")
        val policy = app.lernet.config.model.FolderConnection(countries = mapOf("de" to "DE", "nl" to "NL"))
        fun profile(id: String, name: String, port: Int): StoredProfile {
            val outbound = StoredOutbound("exit-$id", "proxy", "socks",
                """{"type":"socks","server":"127.0.0.1","server_port":$port}""")
            return StoredProfile(id, name, "JSON_PASTE", listOf(outbound), outbound.id, groupId = group.id)
        }
        store.save(StoredState(groups = listOf(group.copy(connection = policy)), mode = "PROXY", autostart = false,
            profiles = listOf(profile("de", "Франкфурт", 10001), profile("nl", "Амстердам", 10002)),
            selectedProfileId = "de", selectedFolderId = group.id))
        val controller = DesktopController(store)
        val scene = ImageComposeScene(1180, 760, Density(1f)) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(controller, {}, {}, preview = DesktopScreenPreview(TunnelSnapshot(TunnelStatus.STOPPED)),
                            reducedMotion = true)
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
            awaitNode(scene, "Нет замеров") { "Нет замеров" in texts(it) }
            click(scene, "Назад")
            click(scene, "Сохранить")
            assertThat(store.load().groups.single().connection.boost).isEqualTo(policy.boost.copy(enabled = true))
            click(scene, "Действия с папкой")
            click(scene, "Boost")
            awaitNode(scene, "Домены определяются автоматически") { "Домены определяются автоматически" in texts(it) }
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun `top buttons open settings and advanced knobs stay folded until asked`() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-basic-v2")))
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                    DesktopScreen(controller, {}, {}, topChrome = {
                        DesktopModeTabs(false, {}, reducedMotion = true)
                    })
                }
            }
        }
        try {
            screenshot(scene, "windows-basic-v2-home")
            listOf("Пульт", "Схема", "Диагностика").forEach { word ->
                assertThat(nodes(scene).any { texts(it).any { t -> t == word } }).isTrue()
            }
            assertThat(nodes(scene).any { "Анализ сети ↗" in texts(it) }).isFalse()
            click(scene, "Настройки")
            screenshot(scene, "windows-basic-v2-settings")
            assertThat(nodes(scene).any { "MTU туннеля" in texts(it) }).isFalse()
            click(scene, "Параметры ядра по умолчанию")
            screenshot(scene, "windows-basic-v2-settings-advanced")
            assertThat(nodes(scene).any { "MTU туннеля" in texts(it) }).isTrue()
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun `VPN rules open the branch map and edit only the selected owners legacy rule`() {
        val folder = "grp_work"
        val source = StoredRule("sso", folder, "work", 0, title = "Единый вход", action = "PROXY",
            domains = listOf("login.office.example"), pipeName = "Офис")
        val other = source.copy(id = "other", profileId = "home", parentId = null)
        val rules = listOf(
            StoredRule("work", folder, sortIndex = 0, title = "Рабочие сервисы", domainSuffixes = listOf("office.example")),
            source, StoredRule("work-else", folder, "work", 1, title = "Иначе", action = "DIRECT"),
            StoredRule("local", folder, sortIndex = 1, title = "Локальная сеть", cidrs = listOf("10.0.0.0/8"), action = "DIRECT"),
            StoredRule("else", folder, sortIndex = 2, title = "Иначе"), other,
        )
        val dir = Files.createTempDirectory("lernet-vpn-branches")
        val store = DesktopStore(dir)
        val outbound = StoredOutbound("socks", "proxy", "socks", """{"type":"socks","server":"office.example","server_port":1080}""")
        store.save(StoredState(
            groups = listOf(StoredGroup("work", "Работа")),
            profiles = listOf(StoredProfile("office", "Офис", "JSON_PASTE", listOf(outbound), outbound.id, groupId = "work"),
                StoredProfile("home", "Дом", "JSON_PASTE", listOf(outbound.copy(id = "home-exit")), "home-exit")),
            rules = rules, selectedProfileId = "office",
        ))
        val controller = DesktopController(store)
        val scene = ImageComposeScene(1360, 860, Density(1f)) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(controller, {}, {}, topChrome = { DesktopModeTabs(false, {}, reducedMotion = true) })
                    }
                }
            }
        }
        try {
            screenshot(scene, "vpn-branch-home")
            click(scene, "Правила")
            awaitNode(scene, "Схема по умолчанию") { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }
            click(scene, "Список")
            screenshot(scene, "vpn-branch-list")
            awaitNode(scene, "Клавиша схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-open" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "vpn-branch-map")
            val work = awaitNode(scene, "Рабочие сервисы на плате") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-node:work" }
            val point = work.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Move, point)
            scene.sendPointerEvent(PointerEventType.Press, point, buttons = PointerButtons(isSecondaryPressed = true),
                button = PointerButton.Secondary)
            scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Secondary)
            click(scene, "Свойства")
            assertThat(store.load().rules).isEqualTo(rules)
            work.config[SemanticsActions.OnClick].action!!.invoke()
            val collapse = awaitNode(scene, "Свернуть · Рабочие сервисы") { "Свернуть · Рабочие сервисы" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            collapse.config[SemanticsActions.OnClick].action!!.invoke()
            val fold = awaitNode(scene, "Раскрыть · Рабочие сервисы") { "Раскрыть · Рабочие сервисы" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            fold.config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "vpn-branch-expanded")
            awaitNode(scene, "Команды схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-workspace-menu" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            click(scene, "Найти правило")
            val search = awaitNode(scene, "Найти правило") {
                "Найти правило" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                    it.config.getOrNull(SemanticsActions.SetText) != null
            }
            search.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString("Единый вход"))
            val hit = awaitNode(scene, "Результат поиска по ветке") { "Вся схема › Рабочие сервисы" in texts(it) && "Единый вход" in texts(it) }
            hit.config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(store.load().rules).isEqualTo(rules)
            click(scene, "Редактировать")
            val title = awaitNode(scene, "Заголовок правила") { it.config.getOrNull(SemanticsProperties.EditableText)?.text == source.title }
            title.config[SemanticsActions.SetText].action!!.invoke(androidx.compose.ui.text.AnnotatedString("Вход в портал"))
            click(scene, "В черновик · Ctrl+Enter")
            assertThat(store.load().rules).isEqualTo(rules)
            click(scene, "Сохранить")
            val reopened = DesktopStore(dir).load()
            assertThat(reopened.rules.first { it.id == source.id }).isEqualTo(source.copy(title = "Вход в портал"))
            assertThat(reopened.rules.filter { it.profileId == "home" }).containsExactly(other)
            awaitNode(scene, "Команды схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-workspace-menu" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            click(scene, "Перенос схемы…")
            screenshot(scene, "vpn-scheme-transfer")
            click(scene, "Скопировать с…")
            click(scene, "Конфиг: Дом")
            screenshot(scene, "vpn-scheme-copy")
            click(scene, "В черновик")
            assertThat(store.load().rules).isEqualTo(reopened.rules)
            click(scene, "Сохранить")
            val copied = store.load().rules.single { it.profileId == folder }
            assertThat(copied.id).isNotEqualTo(other.id)
            assertThat(copied.copy(id = other.id, profileId = other.profileId)).isEqualTo(other)
            assertThat(store.load().rules.filter { it.profileId == "home" }).containsExactly(other)
        } finally {
            scene.close()
            controller.close()
        }
    }

    @Test
    fun `VPN pins round trip without touching a channel another owner or routing order`() {
        val rule = StoredRule("root", "grp_work", sortIndex = 0, domains = listOf("old.example"))
        val other = StoredRule("b", "home", sortIndex = 0)
        val dir = Files.createTempDirectory("vpn-rule-pins")
        val store = DesktopStore(dir)
        store.save(StoredState(rules = listOf(rule, other),
            groups = listOf(StoredGroup("work", "Работа", canvasLayout = """{"pipe:Офис":{"x":15,"y":20}}""")),
            rulePositions = mapOf(rule.id to RulePosition(120f, 25f), other.id to RulePosition(5f, 6f))))
        val ctrl = DesktopController(store)
        try {
            val initial = ctrl.routeDraft(rule.profileId)
            val nodeKey = app.lernet.routing.policy.PolicyCanvasKeys.node(rule.id)
            val position = app.lernet.routing.policy.PolicyCanvasPoint(160f, 50f)
            val next = initial.copy(layout = initial.layout + (nodeKey to position) + ("root" to position.copy(x = 10f)))
            assertThat(ctrl.commitRuleDraft(rule.profileId, next)).isTrue()
            assertThat(ctrl.routeDraft(rule.profileId).layout).isEqualTo(next.layout)
            assertThat(ctrl.commitRuleDraft(rule.profileId, next.copy(layout = emptyMap()))).isFalse()
            val saved = ctrl.routeDraft(rule.profileId)
            assertThat(ctrl.commitRuleDraft(rule.profileId, saved.copy(layout = emptyMap()))).isTrue()
            val reopened = store.load()
            assertThat(reopened.groups.single().canvasLayout).isEqualTo("""{"pipe:Офис":{"x":15,"y":20}}""")
            assertThat(reopened.rulePositions).containsExactly(other.id, RulePosition(5f, 6f))
            assertThat(reopened.rules).containsExactly(rule, other)
        } finally { ctrl.close() }
    }

    private fun click(scene: ImageComposeScene, title: String) {
        fun owner(node: SemanticsNode?): SemanticsNode? = when {
            node == null -> null
            node.config.getOrNull(SemanticsActions.OnClick) != null -> node
            else -> owner(node.parent)
        }
        val node = owner(awaitNode(scene, title) {
            title in texts(it) || title in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        })!!
        node.config[SemanticsActions.OnClick].action!!.invoke()
        scene.render(nextFrame()).close()
    }

    private fun awaitNode(scene: ImageComposeScene, description: String, matches: (SemanticsNode) -> Boolean): SemanticsNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            scene.render(nextFrame()).close()
            nodes(scene).firstOrNull(matches)?.let { return it }
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        throw AssertionError("Missing $description. Visible: ${nodes(scene).flatMap(::texts)}")
    }

    private fun screenshot(scene: ImageComposeScene, name: String) {
        repeat(4) { scene.render(nextFrame()).close() }
        scene.render(nextFrame()).use { image ->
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
