package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import app.lernet.config.model.FolderBoost
import app.lernet.config.model.FolderConnection
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.desktop.protection.ProtectionReport
import app.lernet.desktop.protection.ProtectionState
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.FolderConnectionDialog
import app.lernet.ui.controls.FolderPage
import app.lernet.ui.controls.FolderSession
import app.lernet.ui.controls.FolderSource
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.SubscriptionActions
import app.lernet.ui.controls.SubscriptionDetails
import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class DesktopFolderInteractionTest : BasicRenderFixture() {
    private inner class ChoiceGrip {
        val choices = (1..175).map { i ->
            "id$i" to when {
                i == 175 -> "Последняя площадка"
                i % 7 == 0 -> "$i · Городская линия с дополнительным выходом в соседнем районе"
                else -> "Площадка $i"
            }
        }
        var chosen: String? = null
        var dismissed = 0
        var revision by mutableStateOf(0)
        var picked = 0
        val scene = ImageComposeScene(438, 498, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    key(revision) {
                        ChoiceSheet("Площадка", choices, { dismissed++ }, chosen = "id1") {
                            chosen = it
                            picked++
                        }
                    }
                }
            }
        }

        fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }

        val list = tag("choice_list")
        val bounds = list.boundsInRoot
        val top = bounds.top + 11f
        val bottom = bounds.bottom - 11f
        val mouse = PlateMouse(scene, bounds.right + 7f)

        private fun verifyScroll() {
            screenshot(scene, "windows-choice-first-150")
            mouse.pointer(PointerEventType.Press, top, true)
            mouse.pointer(PointerEventType.Move, bounds.center.y, true)
            fun visible() = nodes(scene).mapNotNull { item ->
                item.config.getOrNull(SemanticsProperties.TestTag)?.takeIf {
                    it.startsWith("choice:id") && item.boundsInRoot.height >= 8f
                }?.removePrefix("choice:id")?.toInt()
            }
            assertThat(visible().first()).isIn(60..112)
            mouse.pointer(PointerEventType.Move, bottom, true)
            mouse.pointer(PointerEventType.Release, bottom, false)
            assertThat(visible().last()).isEqualTo(175)
            screenshot(scene, "windows-choice-last-150")
            mouse.drag(bottom, top)
            assertThat(visible().first()).isEqualTo(1)
            mouse.pointer(PointerEventType.Press, bottom, true)
            mouse.pointer(PointerEventType.Release, bottom, false)
            assertThat(visible().first()).isIn(2..7)
            assertThat(chosen).isNull()
        }

        private fun verifySearchAndDismiss() {
            val search = tag("choice_search")
            val original = search.boundsInWindow.top
            search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("последняя"))
            assertThat(tag("choice:id175").boundsInRoot.height).isAtLeast(32f)
            screenshot(scene, "windows-choice-one-150")
            assertThat(tag("choice_search").boundsInWindow.top).isWithin(1f).of(original)
            mouse.drag(top, bottom)
            assertThat(chosen).isNull()
            click(scene, "Последняя площадка")
            assertThat(chosen).isEqualTo("id175")
            assertThat(dismissed).isEqualTo(0)
            fun pressOutside() {
                val outside = PlateMouse(scene, bounds.center.x)
                outside.pointer(PointerEventType.Press, bottom, true)
                outside.pointer(PointerEventType.Release, bottom, false)
            }
            // The chosen sheet can still be on screen for a frame. It has already returned its one decision.
            pressOutside()
            assertThat(dismissed).isEqualTo(0)
            revision++
            val fresh = tag("choice_search")
            fresh.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("последняя"))
            assertThat(tag("choice:id175").boundsInRoot.height).isAtLeast(32f)
            pressOutside()
            assertThat(dismissed).isEqualTo(1)
            pressOutside()
            assertThat(dismissed).isEqualTo(1)
            assertThat(picked).isEqualTo(1)
        }

        fun verify() {
            try {
                verifyScroll()
                verifySearchAndDismiss()
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    private inner class FolderCommands {
        val store = DesktopStore(Files.createTempDirectory("lernet-desktop-library-actions"))
        val group = StoredGroup("base", "База")
        val second = StoredGroup("test", "Лаборатория")
        fun profile(id: String, name: String) = StoredProfile(
            id, name, "JSON_PASTE",
            listOf(
                StoredOutbound(id, "server", "socks", """{"type":"socks","tag":"server","server":"127.0.0.1","server_port":1}""")
            ),
            id, groupId = "base"
        )

        init {
            store.save(
                StoredState(
                    groups = listOf(group, second), mode = "PROXY", autostart = false, crashGuard = false,
                    profiles = listOf(profile("de", "Основной"), profile("nl", "Другой")), selectedProfileId = "de"
                )
            )
        }

        val events = mutableListOf<String>()
        val controller = DesktopController(store)
        val readings = mapOf(
            "de" to ProbeResult(latencyMs = 17, pathMeasured = true),
            "nl" to ProbeResult(directCheckUnavailable = true)
        )
        val scene = ImageComposeScene(460, 750, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        val ui by controller.state.collectAsState()
                        ConfigList(
                            DesktopShelfSource(
                                ui.saved,
                                tunnel = TunnelSnapshot(TunnelStatus.STOPPED),
                                probes = readings,
                            ),
                            controller,
                            commands = ShelfCommands(
                                onImport = { events += "add/$it" },
                                onGroupRoutes = { events += "rules/$it" },
                                onExportGroup = { events += "export/${it.id}" },
                                onSelect = { error("Unexpected connection") },
                            ),
                            interaction = ShelfInteraction(compact = true),
                        ) {}
                    }
                }
            }
        }

        fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
        fun draw() {
            repeat(6) {
                Snapshot.sendApplyNotifications()
                scene.render(nextFrame()).close()
            }
        }
        fun activate(key: String) {
            check(tag(key).config[SemanticsActions.OnClick].action!!.invoke())
            draw()
        }
        fun folder() = activate("library_folder_actions_base")

        private fun toggleAutomaticSelection() {
            activate("library_check_summary")
            screenshot(scene, "windows-library-checks-150")
            activate("library_overview_failed")
            assertThat(nodes(scene).flatMap(::texts)).contains("Без ответа · 1")
            assertThat(store.load().selectedProfileId).isEqualTo("de")
            assertThat(controller.tunnel.state.value.status).isEqualTo(TunnelStatus.STOPPED)
            activate("library_filter_reset")
            folder()
            screenshot(scene, "windows-folder-actions-150")
            awaitNode(scene, "failed path") { texts(it).any { value -> "Полный путь · 0/1" in value && "Без замера · 1" in value } }
            val swap = tag("library_folder_swap")
            assertThat(swap.config[SemanticsProperties.Role]).isEqualTo(Role.Switch)
            assertThat(swap.config[SemanticsProperties.ToggleableState]).isEqualTo(ToggleableState.Off)
            check(swap.config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            draw()
            assertThat(store.load().groups.first().autoSwap).isFalse()
            screenshot(scene, "windows-folder-switch-pressed")
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            draw()
            assertThat(tag("library_folder_swap").config[SemanticsProperties.ToggleableState])
                .isEqualTo(ToggleableState.On)
            screenshot(scene, "windows-folder-switch-enabled")
            assertThat(store.load().groups.first().autoSwap).isTrue()
            assertThat(store.load().groups.last().autoSwap).isFalse()
        }

        private fun verifyCommandsAndOrder() {
            click(scene, "Правила папки")
            folder()
            click(scene, "Экспортировать папку")
            folder()
            click(scene, "Добавить конфиг сюда")
            assertThat(events).containsExactly("rules/base", "export/base", "add/base").inOrder()
            folder()
            click(scene, "↓ Ниже")
            assertThat(store.load().groups.first().id).isEqualTo("test")
            folder()
            click(scene, "↑ Выше")
            assertThat(store.load().groups.first().id).isEqualTo("base")
        }

        private fun renameAndCancelDeletion() {
            folder()
            click(scene, "Переименовать")
            fun rename(name: String) {
                check(tag("library_rename_input").config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(name)))
                draw()
            }
            rename("Тест\u0007")
            screenshot(scene, "windows-folder-name-invalid-150")
            assertThat(awaitNode(scene, "Сохранить") { "Сохранить" in texts(it) }.config.contains(SemanticsProperties.Disabled)).isTrue()
            rename("  Дом  ")
            click(scene, "Сохранить")
            assertThat(store.load().groups.first().name).isEqualTo("Дом")
            folder()
            activate("library_folder_delete")
            screenshot(scene, "windows-folder-delete-150")
            val cancel = awaitNode(scene, "Отмена") { "Отмена" in texts(it) && it.config.contains(SemanticsActions.RequestFocus) }
            check(cancel.config[SemanticsActions.RequestFocus].action!!.invoke())
            draw()
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
            scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
            draw()
            assertThat(store.load().groups.first().name).isEqualTo("Дом")
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "library_confirm_delete" }).isFalse()
        }

        private fun moveProfileAndUndo() {
            activate("library_manage_de")
            click(scene, "Переместить")
            activate("destination_folder_test")
            screenshot(scene, "windows-move-selected-150")
            click(scene, "Переместить")
            assertThat(store.load().profiles.first { it.id == "de" }.groupId).isEqualTo("test")
            // The next physical click cannot land on a folder until the modal has gone
            // and the UI has consumed the change from the controller.
            awaitNode(scene, "moved cassette") { configCount(1) in texts(it) }
            assertThat(nodes(scene).any { it.config.getOrNull(SemanticsProperties.TestTag) == "library_destinations" }).isFalse()
            folder()
            activate("library_folder_delete")
            activate("library_confirm_delete")
            assertThat(store.load().groups.map { it.id }).containsExactly("test")
            screenshot(scene, "windows-folder-undo-150")
            activate("undo_delete")
            assertThat(store.load().groups.map { it.id }).containsExactly("base", "test").inOrder()
            assertThat(store.load().profiles.first { it.id == "nl" }.groupId).isEqualTo("base")
            assertThat(store.load().profiles.first { it.id == "de" }.groupId).isEqualTo("test")
        }

        fun verify() {
            try {
                toggleAutomaticSelection()
                verifyCommandsAndOrder()
                renameAndCancelDeletion()
                moveProfileAndUndo()
            } finally {
                scene.close()
                controller.close()
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun folderCommandsKeepTheirTargetAndEnterOnCancelDoesNotDeleteAnything() {
        FolderCommands().verify()
    }

    @Test fun damagedLibraryCanInspectProtectionWithoutActivatingTheApplication() {
        var admin by mutableStateOf(false)
        var calls = 0
        var restored = false
        val initial = GuardReading(
            true,
            ProtectionReport(
                ProtectionState.ACTIVE, 4, null
            )
        )
        val off = GuardReading(
            false,
            ProtectionReport(
                ProtectionState.OFF, 0, null
            )
        )
        val scene = ImageComposeScene(552, 554, Density(1f, 1.3f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopLibraryRecovery(
                    LibraryAccess.Damaged, { error("No automatic restore") }, {},
                    { error("No automatic restore") }, protection = { close ->
                        LibraryProtectionDialog(admin, { if (restored) off else initial }, { approved ->
                            check(approved == initial)
                            calls++
                            if (calls == 1) error("Отказ службы")
                            restored = true
                        }, close)
                    }
                )
            }
        }
        fun tag(name: String) = awaitNode(scene, name) { it.config.getOrNull(SemanticsProperties.TestTag) == name }
        try {
            tag("library_guard")
            screenshot(scene, "windows-library-damaged-protection")
            click(scene, "Проверить защиту Windows")
            tag("recovery_guard_status")
            tag("recovery_guard_permissions")
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Снять защиту…")
            screenshot(scene, "windows-library-guard-inspect")
            click(scene, "Закрыть")
            admin = true
            click(scene, "Проверить защиту Windows")
            tag("recovery_guard_restore")
            click(scene, "Проверить")
            tag("recovery_guard_restore")
            click(scene, "Снять защиту…")
            screenshot(scene, "windows-library-guard-confirm")
            click(scene, "Отмена")
            assertThat(calls).isEqualTo(0)
            click(scene, "Снять защиту…")
            click(scene, "Снять защиту")
            tag("recovery_guard_problem")
            tag("recovery_guard_restore")
            screenshot(scene, "windows-library-guard-error")
            click(scene, "Снять защиту…")
            click(scene, "Снять защиту")
            awaitNode(scene, "off") { texts(it).any { value -> "Защита Windows выключена" in value } }
            screenshot(scene, "windows-library-guard-recovered")
            assertThat(calls).isEqualTo(2)
            assertThat(nodes(scene).flatMap(::texts)).doesNotContain("Снять защиту…")
            click(scene, "Закрыть")
            tag("library_guard")
        } finally {
            scene.close()
        }
    }

    @Test fun recoveryNeedsAnExplicitFreshChoiceAndNeverShowsSecrets() {
        val dir = Files.createTempDirectory("lernet-store-confirm")
        val store = DesktopStore(dir)
        val file = Files.writeString(dir.resolve("state.json"), "{not-readable")
        val copy = dir.resolve("state.json.bak")
        val stage = mutableStateOf(store.inspect())
        var folderAttempts = 0
        val scene = ImageComposeScene(544, 588, Density(1f)) {
            InstrumentAppearance(125, true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    if (stage.value is LibraryAccess.Open) {
                        Text("Готово")
                    } else {
                        DesktopLibraryRecovery(stage.value, store::inspect, {
                            folderAttempts++
                            error("no file manager")
                        }, { stage.value = it })
                    }
                }
            }
        }
        try {
            click(scene, "Открыть папку LerNET")
            awaitNode(scene, "denied") { texts(it).any { value -> "Проверьте права доступа" in value } }
            screenshot(scene, "windows-library-damaged-125")
            assertThat(folderAttempts).isEqualTo(1)
            Files.writeString(copy, """{"proxyPassword":"SECRET","mode":"PROXY","autostart":false}""")
            click(scene, "Повторить")
            awaitNode(scene, "offer") { "Есть резервная копия" in texts(it) }
            screenshot(scene, "windows-library-previous-125")
            assertThat(nodes(scene).flatMap(::texts).none { it.contains("SECRET") }).isTrue()
            Files.writeString(copy, """{"mode":"PROXY","autostart":false,"tunMtu":1420}""")
            click(scene, "Восстановить копию")
            awaitNode(scene, "changed") { "Копия изменилась" in texts(it) }
            assertThat(Files.readString(file)).isEqualTo("{not-readable")
            click(scene, "Перечитать исходный файл")
            awaitNode(scene, "new offer") { "Есть резервная копия" in texts(it) }
            click(scene, "Восстановить копию")
            awaitNode(scene, "ready") { "Готово" in texts(it) }
            assertThat((stage.value as LibraryAccess.Open).saved.tunMtu).isEqualTo(1420)
        } finally {
            scene.close()
        }
    }

    @Test fun aLongFolderHeadingNeverHidesTheSaveButtonInAShortWindow() {
        val folder = "Семейная папка. Связь между городами и разными площадками. ".repeat(5).trim()
        val members = listOf("a" to "Первый", "b" to "Второй")
        val preset = FolderConnection(boost = FolderBoost(enabled = true))
        var changes = 0
        val scene = ImageComposeScene(480, 268, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    FolderConnectionDialog(
                        FolderSource(folder, members = members, initial = preset, autoSwap = true),
                        session = FolderSession(folderId = "family"),
                        initialPage = FolderPage.BOOST,
                        close = {},
                    ) { _, _ -> changes++ }
                }
            }
        }
        try {
            screenshot(scene, "windows-boost-long-heading-150")
            val heading = awaitNode(scene, "Название папки") {
                "Boost · $folder" in texts(it) && it.config.getOrNull(SemanticsActions.GetTextLayoutResult) != null
            }
            val layouts = mutableListOf<TextLayoutResult>()
            heading.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            assertThat(heading.boundsInRoot.height).isWithin(1f).of(layouts.single().getLineBottom(1))
            fun tag(key: String) = awaitNode(scene, key) { it.config.getOrNull(SemanticsProperties.TestTag) == key }
            val save = tag("folder-boost-save")
            assertThat(save.boundsInRoot.height).isAtLeast(32f)
            assertThat(tag("folder-boost-toggle").boundsInRoot.height).isAtLeast(30f)
            assertThat(save.config[SemanticsActions.OnClick].action!!.invoke()).isTrue()
            assertThat(changes).isEqualTo(1)
        } finally {
            scene.close()
        }
    }

    private inner class PlateMouse(val scene: ImageComposeScene, val x: Float) {
        fun pointer(event: PointerEventType, y: Float, primary: Boolean) {
            scene.sendPointerEvent(
                event, Offset(x, y), timeMillis = frameTime / 1_000_000L,
                buttons = PointerButtons(isPrimaryPressed = primary),
            )
            Snapshot.sendApplyNotifications()
            scene.render(nextFrame()).close()
        }
        fun drag(from: Float, to: Float) {
            pointer(PointerEventType.Move, from, false)
            pointer(PointerEventType.Press, from, true)
            repeat(10) { pointer(PointerEventType.Move, from + (to - from) * (it + 1) / 10f, true) }
            pointer(PointerEventType.Release, to, false)
        }
    }

    @Test fun lazyPickerGripReachesEveryEndWithVariableRowsWithoutChangingTheChoice() {
        ChoiceGrip().verify()
    }

    private fun exerciseScheduleScroll(scene: ImageComposeScene, toggle: SemanticsNode) {
        val scroll = nodes(scene).last { SemanticsProperties.VerticalScrollAxisRange in it.config }
        val range = scroll.config[SemanticsProperties.VerticalScrollAxisRange]
        val bounds = scroll.boundsInRoot
        val x = toggle.boundsInRoot.right + 7f
        val mouse = PlateMouse(scene, x)
        val top = bounds.top + 13f
        val bottom = bounds.bottom - 13f
        assertThat(range.maxValue()).isGreaterThan(30f)
        assertThat(range.value()).isEqualTo(0f)
        mouse.drag(top, bottom)
        assertThat(range.value()).isWithin(1f).of(range.maxValue())
        val last = nodes(scene).single { it.config.getOrNull(SemanticsProperties.TestTag) == "subscription_hours_168" }
        assertThat(last.boundsInRoot.height).isAtLeast(32f)
        screenshot(scene, "windows-subscription-week-150")
        mouse.drag(bottom, top)
        assertThat(range.value()).isWithin(1f).of(0f)
        mouse.pointer(PointerEventType.Press, bottom, true)
        mouse.pointer(PointerEventType.Release, bottom, false)
        assertThat(range.value()).isGreaterThan(0f)
        assertThat(range.value()).isAtMost(bounds.height + 1f)
        mouse.pointer(PointerEventType.Press, top, true)
        mouse.pointer(PointerEventType.Release, top, false)
        assertThat(range.value()).isWithin(1f).of(0f)
    }

    @Test fun subscriptionConnectionRequirementAndScheduleAreSavedIndependently() {
        val url = "https://sub.example/PRIVATE"
        var record = SubscriptionEntry(url, lastSuccessMs = 1, intervalHours = 6)
        var requests = 0
        val scene = ImageComposeScene(442, 530, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentAppearance(150, true) {
                    SubscriptionDetails(
                        "Среда",
                        url,
                        2,
                        SubscriptionActions(
                            read = { record },
                            request = { requests++ },
                            schedule = { _, hours -> record.copy(localHours = hours).also { record = it } },
                            waitForConnection = { _, value -> record.copy(waitForLerNet = value).also { record = it } },
                        ),
                        close = {},
                    )
                }
            }
        }
        try {
            fun tag(key: String) = awaitNode(scene, key) {
                it.config.getOrNull(SemanticsProperties.TestTag) == key && !it.config.contains(SemanticsProperties.Disabled)
            }
            fun press(id: String) = check(tag(id).config[SemanticsActions.OnClick].action!!.invoke())
            press("subscription_schedule")
            tag("subscription_wait_connection")
            screenshot(scene, "windows-subscription-path-choice-150")
            exerciseScheduleScroll(scene, tag("subscription_wait_connection"))
            assertThat(record.waitForLerNet).isFalse()
            assertThat(record.localHours).isNull()
            assertThat(requests).isEqualTo(0)
            press("subscription_wait_connection")
            tag("subscription_path_status")
            assertThat(record.waitForLerNet).isTrue()
            assertThat(nodes(scene).flatMap(::texts).joinToString()).doesNotContain("PRIVATE")
            press("subscription_schedule")
            tag("subscription_wait_connection")
            screenshot(scene, "windows-subscription-path-on-150")
            press("subscription_hours_0")
            awaitNode(scene, "manual") { texts(it).any { value -> "Папка останется" in value } }
            assertThat(record.localHours).isEqualTo(0)
            assertThat(record.waitForLerNet).isTrue()
            assertThat(requests).isEqualTo(0)
            press("subscription_refresh")
            assertThat(requests).isEqualTo(1)
        } finally {
            scene.close()
        }
    }
}
