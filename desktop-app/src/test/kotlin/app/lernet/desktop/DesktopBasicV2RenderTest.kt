package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.engine.text.ConfigCheckWords
import app.lernet.engine.text.ShelfCheck
import app.lernet.routing.BoardShift
import app.lernet.routing.policy.PolicyCanvasKeys
import app.lernet.routing.policy.PolicyCanvasPoint
import app.lernet.ui.controls.InstrumentAppearance
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopBasicV2RenderTest : BasicRenderFixture() {
    private inner class OwnerPicker {
        val store = DesktopStore(Files.createTempDirectory("lernet-route-directory"))
        val profiles = (1..150).map { number ->
            val exit = StoredOutbound(
                "exit-$number", "proxy", "socks",
                """{"type":"socks","server":"127.0.0.1","server_port":10028}"""
            )
            StoredProfile(
                "item$number", "Кассета $number", "JSON_PASTE", listOf(exit), exit.id, groupId = "work",
                subscriptionUrl = if (number == 1) "https://provider.invalid/only-for-test" else null
            )
        }
        val source = "grp_source"
        val target = "grp_work"
        val original = StoredRule("original", source, sortIndex = 0, title = "Иначе")
        val edited = original.copy(title = "После правки")

        init {
            store.save(
                StoredState(
                    groups = listOf(
                        StoredGroup("work", "Архив"),
                        StoredGroup("source", "Лаборатория"), StoredGroup("other", "Архив")
                    ),
                    profiles = profiles, selectedProfileId = profiles.first().id, rules = listOf(original)
                )
            )
        }

        val ctrl = DesktopController(store)

        init {
            ctrl.routes.keep(source, ctrl.routes.get(source).copy(rules = listOf(edited)))
        }

        var shown: Triple<String?, Int, Boolean>? = null
        val scene = ImageComposeScene(808, 560, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                val state by ctrl.state.collectAsState()
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    InstrumentAppearance(125, true) {
                        Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                            DesktopRoutes(state.saved, ctrl, source) { label, count, draft -> shown = Triple(label, count, draft) }
                        }
                    }
                }
            }
        }
        fun node(tag: String) = awaitNode(scene, tag) { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun tap(tag: String) {
            assertThat(node(tag).config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            scene.render(nextFrame()).close()
        }
        fun query(value: String) {
            assertThat(node("routes_owner_search").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value))).isTrue()
        }

        private fun verifyDraft() {
            node("routes_save")
            assertThat(shown).isEqualTo(Triple("Папка · Лаборатория", 1, true))
            tap("routes_owner")
            query("кассета 150")
            awaitNode(scene, "last") { "В папке · Кассета 150" in texts(it) }
            screenshot(scene, "windows-routes-owner-150")
            tap("routes_owner:$target")
            tap("routes_stay")
            assertThat(ctrl.routes.get(source).dirty).isTrue()
            tap("routes_owner")
            tap("routes_owner:$target")
            screenshot(scene, "windows-routes-save-owner")
            tap("routes_save_and_leave")
            assertThat(store.load().rules.single { it.profileId == source }).isEqualTo(edited)
            assertThat(ctrl.routes.get(source).dirty).isFalse()
            node("routes_owner")
            assertThat(shown?.first).isEqualTo("Папка · Архив · №1")
            tap("routes_owner")
            tap("routes_personal:$target")
            node("routes_owner:item2")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "routes_owner:item1" }).isFalse()
            query("Кассета 150")
            screenshot(scene, "windows-routes-personal")
            tap("routes_owner:item150")
            awaitNode(scene, "dormant") { texts(it).any { s -> "Личные правила заработают" in s } }
            screenshot(scene, "windows-routes-dormant")
            assertThat(shown?.first).isEqualTo("Конфиг · Кассета 150")
            assertThat(ctrl.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            assertThat(store.load().selectedProfileId).isEqualTo(profiles.first().id)
            val personal = ctrl.routes.get("item150")
            val pending = personal.copy(rules = listOf(StoredRule("draft", "item150", sortIndex = 0)))
            ctrl.library.setGroup("item150", null)
            assertThat(ctrl.routes.commit("item150", pending)).isFalse()
            assertThat(store.load().rules.none { it.id == "draft" }).isTrue()
        }

        fun verify() {
            try {
                verifyDraft()
            } finally {
                scene.close()
                ctrl.close()
            }
        }
    }

    private inner class BranchWorkspace {
        val folder = "grp_work"
        val source = StoredRule(
            "sso", folder, "work", 0, title = "Единый вход", action = "PROXY",
            domains = listOf("login.office.example"), pipeName = "Офис"
        )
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

        init {
            store.save(
                StoredState(
                    groups = listOf(StoredGroup("work", "Работа")),
                    profiles = listOf(
                        StoredProfile("office", "Офис", "JSON_PASTE", listOf(outbound), outbound.id, groupId = "work"),
                        StoredProfile("home", "Дом", "JSON_PASTE", listOf(outbound.copy(id = "home-exit")), "home-exit")
                    ),
                    rules = rules, selectedProfileId = "office",
                    bypassApps = listOf("Mail.exe", "Editor.exe"),
                )
            )
        }

        val controller = DesktopController(store)
        val scene = ImageComposeScene(1360, 860, Density(1f)) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        DesktopScreen(
                            controller,
                            DesktopNavigation({}, onOpenNetwork = {}),
                            preview = DesktopScreenPreview(),
                            appearance = DesktopAppearance(
                                topChrome = { DesktopModeTabs(false, {}, reducedMotion = true) },
                            ),
                        )
                    }
                }
            }
        }

        private fun openBoard() {
            screenshot(scene, "vpn-branch-home")
            click(scene, "Правила")
            awaitNode(scene, "Схема по умолчанию") { it.config.getOrNull(SemanticsProperties.TestTag) == "expert-branch-map" }
            click(scene, "Список")
            screenshot(scene, "vpn-branch-list")
            awaitNode(scene, "Клавиша схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-open" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "vpn-branch-map")
        }

        fun locateNode(tag: String) = awaitNode(scene, tag) { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun hitKey(tag: String) {
            assertThat(locateNode(tag).config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            scene.render(nextFrame()).close()
        }

        private fun checkPacket() {
            hitKey("branch-workspace-menu")
            hitKey("pcb-probe-open")
            locateNode("pcb-probe-destination").config[SemanticsActions.SetText].action!!.invoke(
                AnnotatedString("login.office.example:443")
            )
            hitKey("pcb-probe-run")
            val result = locateNode("pcb-probe-readout")
            assertThat(texts(result).joinToString()).contains("Канал «Офис»")
            screenshot(scene, "windows-vpn-board-packet")
            hitKey("pcb-probe-readout")
            assertThat(texts(locateNode("route_decision_summary")).single()).contains("login.office.example:443")
            screenshot(scene, "windows-vpn-board-explained")
            hitKey("route_decision_close")
            hitKey("pcb-clear-result")
            hitKey("branch-workspace-menu")
            hitKey("pcb-probe-open")
            hitKey("pcb-probe-exceptions")
            click(scene, "Mail.exe")
            hitKey("pcb-probe-options")
            val setProgram = locateNode("pcb-probe-owner").config[SemanticsActions.SetText].action!!
            assertThat(setProgram(AnnotatedString("*.exe"))).isTrue()
            awaitNode(scene, "Недопустимый шаблон") { texts(it).any { value -> "без кавычек" in value } }
            assertThat(locateNode("pcb-probe-run").config.contains(SemanticsProperties.Disabled)).isTrue()
            assertThat(setProgram(AnnotatedString("C:\\Work\\Mail.exe"))).isTrue()
            awaitNode(scene, "Проверка разрешена") {
                it.config.getOrNull(SemanticsProperties.TestTag) == "pcb-probe-run" &&
                    !it.config.contains(SemanticsProperties.Disabled)
            }
            hitKey("pcb-probe-run")
            val bypass = texts(locateNode("pcb-probe-readout")).joinToString()
            assertThat(bypass).contains("VPN · программа напрямую")
            assertThat(bypass).contains("По схеме · Канал «Офис»")
            screenshot(scene, "windows-vpn-before-board")
            hitKey("pcb-probe-readout")
            assertThat(texts(locateNode("route_decision_priority")).joinToString()).contains("Программы через VPN")
            screenshot(scene, "windows-vpn-exception-details")
            hitKey("route_decision_close")
            hitKey("pcb-clear-result")
        }

        private fun focusBranch() {
            hitKey("branch-map-fit")
            hitKey("pcb-locate")
            locateNode("pcb-find").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("login.office.example"))
            locateNode("pcb-locate:rule:sso")
            screenshot(scene, "windows-vpn-find-module")
            hitKey("pcb-locate:rule:sso")
            locateNode("branch-map-edit")
            assertThat(locateNode("branch-map-node:sso").boundsInRoot.width).isGreaterThan(300f)
            screenshot(scene, "windows-vpn-focused-module")
            hitKey("pcb-locate")
            locateNode("pcb-find").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Рабочие сервисы"))
            hitKey("pcb-locate-fit:work")
            assertThat(store.load().rules).isEqualTo(rules)
            val work = awaitNode(
                scene,
                "Рабочие сервисы на плате"
            ) { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-map-node:work" }
            val point = work.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Move, point)
            scene.sendPointerEvent(
                PointerEventType.Press, point, buttons = PointerButtons(isSecondaryPressed = true),
                button = PointerButton.Secondary
            )
            scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Secondary)
            click(scene, "Свойства")
            assertThat(store.load().rules).isEqualTo(rules)
            work.config[SemanticsActions.OnClick].action!!.invoke()
            val collapse = awaitNode(
                scene,
                "Свернуть · Рабочие сервисы"
            ) { "Свернуть · Рабочие сервисы" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            collapse.config[SemanticsActions.OnClick].action!!.invoke()
            val fold = awaitNode(
                scene,
                "Раскрыть · Рабочие сервисы"
            ) { "Раскрыть · Рабочие сервисы" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            fold.config[SemanticsActions.OnClick].action!!.invoke()
            screenshot(scene, "vpn-branch-expanded")
        }

        private fun editThenCopyScheme() {
            awaitNode(scene, "Команды схемы") { it.config.getOrNull(SemanticsProperties.TestTag) == "branch-workspace-menu" }
                .config[SemanticsActions.OnClick].action!!.invoke()
            click(scene, "Найти правило")
            val search = awaitNode(scene, "Фокус клавиатуры в поле поиска схемы") {
                "Найти правило" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                    it.config.getOrNull(SemanticsActions.SetText) != null &&
                    it.config.getOrNull(SemanticsProperties.Focused) == true
            }
            search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Единый вход"))
            val hit = awaitNode(
                scene,
                "Результат поиска по ветке"
            ) { "Вся схема › Рабочие сервисы" in texts(it) && "Единый вход" in texts(it) }
            hit.config[SemanticsActions.OnClick].action!!.invoke()
            assertThat(store.load().rules).isEqualTo(rules)
            click(scene, "Редактировать")
            val title = awaitNode(
                scene,
                "Заголовок правила"
            ) { it.config.getOrNull(SemanticsProperties.EditableText)?.text == source.title }
            title.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Вход в портал"))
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
            click(scene, "Конфиг · Дом")
            awaitNode(scene, "Подтвердить схему") { it.config.getOrNull(SemanticsProperties.TestTag) == "scheme_apply" }
            screenshot(scene, "vpn-scheme-copy")
            click(scene, "В черновик")
            assertThat(store.load().rules).isEqualTo(reopened.rules)
            click(scene, "Сохранить")
            val copied = store.load().rules.single { it.profileId == folder }
            assertThat(copied.id).isNotEqualTo(other.id)
            assertThat(copied.copy(id = other.id, profileId = other.profileId)).isEqualTo(other)
            assertThat(store.load().rules.filter { it.profileId == "home" }).containsExactly(other)
        }

        fun verify() {
            try {
                openBoard()
                checkPacket()
                focusBranch()
                editThenCopyScheme()
            } finally {
                scene.close()
                controller.close()
            }
        }
    }

    @Test
    fun `top buttons open settings and advanced knobs stay folded until asked`() {
        val controller = DesktopController(DesktopStore(Files.createTempDirectory("lernet-basic-v2")))
        val scene = ImageComposeScene(1440, 900, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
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
        BranchWorkspace().verify()
    }

    @Test fun explicitSocketMountsSurviveBothFormatsAndNeverOverwriteSameNamedRules() {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-socket"))
        val scope = "grp_base"
        val channel = "Офис"
        val socket = PolicyCanvasKeys.channel(channel)
        val node = PolicyCanvasKeys.node(socket)
        val branch = StoredRule(socket, scope, sortIndex = 0, domains = listOf("room.example"), pipeName = channel)
        val root = StoredRule("fallback", scope, sortIndex = 1)
        val position = PolicyCanvasPoint.mounted(80f, 90f, -8f, 4f, swapped = true)
        val target = PolicyCanvasPoint.mounted(5f, 20f, 16f, 8f, swapped = true)
        val raw = """{"axis":{"x":1,"y":0},"pipe:Офис":{"x":480,"y":120},"pipe:Свободен":{"x":460,"y":40}}"""
        store.save(StoredState(groups = listOf(StoredGroup("base", "База", canvasLayout = raw)), rules = listOf(branch, root)))
        val ctrl = DesktopController(store)
        try {
            val original = ctrl.routes.get(scope)
            assertThat(original.layout).isEmpty()
            assertThat(VpnRuleLayout.channels(original)).containsExactly("Офис", "Свободен")
            val mounted = original.copy(layout = mapOf(node to position, socket to target))
            assertThat(ctrl.routes.commit(scope, mounted)).isTrue()
            assertThat(store.load().rulePositions).containsExactly(socket, RulePosition(position.x, position.y, position.shift))
            val fresh = ctrl.routes.get(scope)
            assertThat(fresh.layout).isEqualTo(mounted.layout)
            assertThat(VpnRuleLayout.withoutSocket(fresh, channel)).isEqualTo(fresh)
            val archived = VpnRuleLayout.archive(fresh)
            assertThat(archived["pin:pipe:Офис"]).isEqualTo(target)
            assertThat(archived["pin:rule:channel:Офис"]).isEqualTo(position)
            val read = VpnRuleLayout.import(original, fresh.rules, archived)
            assertThat(read.layout).isEqualTo(mounted.layout)
            assertThat(read.layout.getValue(socket).displacement(220f, 125f)).isEqualTo(BoardShift(16f, 8f))
            val aligned = VpnRuleLayout.withoutSocket(fresh, "Свободен").copy(layout = emptyMap())
            assertThat(ctrl.routes.commit(scope, aligned)).isTrue()
            val reset = ctrl.routes.get(scope)
            assertThat(reset.layout).isEmpty()
            assertThat(VpnRuleLayout.channels(reset)).containsExactly("Офис")
            assertThat(reset.extras).containsKey("axis")
            assertThat(store.load().rulePositions).isEmpty()
        } finally {
            ctrl.close()
        }
    }

    @Test
    fun `VPN pins round trip without touching a channel another owner or routing order`() {
        val rule = StoredRule("root", "grp_work", sortIndex = 0, domains = listOf("old.example"))
        val other = StoredRule("b", "home", sortIndex = 0)
        val dir = Files.createTempDirectory("vpn-rule-pins")
        val store = DesktopStore(dir)
        store.save(
            StoredState(
                rules = listOf(rule, other),
                groups = listOf(StoredGroup("work", "Работа", canvasLayout = """{"pipe:Офис":{"x":15,"y":20}}""")),
                rulePositions = mapOf(rule.id to RulePosition(120f, 25f), other.id to RulePosition(5f, 6f))
            )
        )
        val ctrl = DesktopController(store)
        try {
            val initial = ctrl.routes.get(rule.profileId)
            val cycle = initial.copy(rules = listOf(rule.copy(parentId = rule.id)))
            assertThat(ctrl.routes.commit(rule.profileId, cycle)).isFalse()
            val collision = initial.copy(rules = listOf(rule.copy(id = other.id)))
            assertThat(ctrl.routes.commit(rule.profileId, collision)).isFalse()
            assertThat(store.load().rules).containsExactly(rule, other)
            val nodeKey = PolicyCanvasKeys.node(rule.id)
            val position = PolicyCanvasPoint(160f, 50f)
            val next = initial.copy(layout = initial.layout + (nodeKey to position) + ("root" to position.copy(x = 10f)))
            assertThat(ctrl.routes.commit(rule.profileId, next)).isTrue()
            assertThat(ctrl.routes.get(rule.profileId).layout).isEqualTo(next.layout)
            assertThat(ctrl.routes.commit(rule.profileId, next.copy(layout = emptyMap()))).isFalse()
            val saved = ctrl.routes.get(rule.profileId)
            assertThat(ctrl.routes.commit(rule.profileId, saved.copy(layout = emptyMap()))).isTrue()
            val reopened = store.load()
            assertThat(reopened.groups.single().canvasLayout).isEqualTo("""{"pipe:Офис":{"x":15,"y":20}}""")
            assertThat(reopened.rulePositions).containsExactly(other.id, RulePosition(5f, 6f))
            assertThat(reopened.rules).containsExactly(rule, other)
        } finally {
            ctrl.close()
        }
    }

    @Test fun skippedProbesAndReasonTextCannotCreateFailuresOrHideAPathFailure() {
        val skipped = ProbeResult(
            message = "Подключение изменилось · повторите проверку",
            tunnelMessage = "Ранее сервер не отвечал"
        )
        assertThat(skipped.shelfCheck()).isEqualTo(ShelfCheck.UNMEASURED)
        assertThat(configCheckLine(skipped)?.tone).isEqualTo(ConfigCheckWords.Tone.NEUTRAL)
        assertThat(skipped.tunnelFailed).isFalse()
        val conflict = ProbeResult(
            message = "Подключён сейчас", latencyIsEndToEnd = true,
            tunnelMessage = "Пересечение маршрутов"
        )
        assertThat(conflict.shelfCheck()).isEqualTo(ShelfCheck.UNMEASURED)
        assertThat(configCheckLine(conflict)?.text).isEqualTo("Пересечение маршрутов")
        val tcpThenFail = ProbeResult(latencyMs = 20, pathMeasured = true)
        assertThat(tcpThenFail.shelfCheck()).isEqualTo(ShelfCheck.PATH_DOWN)
        assertThat(tcpThenFail.tunnelFailed).isTrue()
        val path = ProbeResult(noResponse = true, tunnelLatencyMs = 56, pathMeasured = true)
        assertThat(path.shelfCheck()).isEqualTo(ShelfCheck.PATH_UP)
        assertThat(ProbeResult(checking = true, noResponse = true).shelfCheck()).isEqualTo(ShelfCheck.PENDING)
        assertThat(ProbeResult(noResponse = true, latencyIsEndToEnd = true).shelfCheck()).isEqualTo(ShelfCheck.PATH_DOWN)
    }

    @Test
    fun routePickerFindsTheOwningFolderKeepsAnEditingDraftAndSeparatesPersonalRules() {
        OwnerPicker().verify()
    }

    @Test
    fun routePreviewUsesTheSelectedMemberAndTheStandaloneContextForPersonalRules() {
        val exit = StoredOutbound(
            "first", "proxy", "socks",
            """{"type":"socks","server":"127.0.0.1","server_port":10028}"""
        )
        val first = StoredProfile("first", "Работа", "JSON_PASTE", listOf(exit), exit.id, groupId = "base")
        val second = first.copy(id = "second", name = "Пустая кассета", outbounds = emptyList())
        val saved = StoredState(
            profiles = listOf(first, second), selectedProfileId = second.id,
            groups = listOf(StoredGroup("base", "Папка"))
        )
        val ctrl = DesktopController(DesktopStore(Files.createTempDirectory("lernet-route-validation")))
        try {
            val rules = listOf(StoredRule("fallthrough", "grp_base", sortIndex = 0))
            assertThat(ctrl.assembly.routePreview(saved, "grp_base", rules)).contains("Пустая кассета")
            assertThat(ctrl.assembly.routePreview(saved.copy(selectedProfileId = first.id), "grp_base", rules)).isNull()
            val invalid = listOf(
                StoredRule("site", first.id, sortIndex = 0, cidrs = listOf("127.0.0.1/99")),
                StoredRule("else", first.id, sortIndex = 1)
            )
            assertThat(ctrl.assembly.routePreview(saved.copy(rules = rules), first.id, invalid)).isNotNull()
        } finally {
            ctrl.close()
        }
    }
}
