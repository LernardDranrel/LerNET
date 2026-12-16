package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.desktop.expert.ExpertRuleEditor
import app.lernet.desktop.expert.ExpertUiState
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionJson
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyFlowMatcher
import app.lernet.routing.policy.PolicyMatchResult
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicySimulationInput
import app.lernet.routing.policy.PolicyTarget
import app.lernet.routing.policy.PolicyTree
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioProgramsTest : StudioFixture() {
    private inner class ProgramSelection {
        val first = File("C:\\Work\\client.exe")
        val second = File("D:\\Preview\\client.exe")
        val chosen = File("C:\\Apps\\My App.exe")
        var count = 0
        val source = object : ProgramSource {
            override fun current() = listOf(WindowsAppEntry("Филиал", first, running = true))
            override fun entries(): List<WindowsAppEntry> {
                count++
                if (count == 1) error("test catalog temporarily unavailable")
                return listOf(WindowsAppEntry("Резерв", second, installed = true))
            }
            override fun choose() = chosen
            override fun icon(entry: WindowsAppEntry) = null
        }
        val original = PolicyNode(
            "desk", title = "Приложения", target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.PROCESS)))
        )
        val tree = PolicyTree(PolicyScope.Device, listOf(original))
        val expert = mutableStateOf(true)
        val state = ExpertUiState(NetworkPolicy(device = tree), administrator = true)
        val saved = mutableListOf<PolicyNode>()
        val basic = mutableStateOf(ConditionBlock(ConditionKind.PROCESS))
        val scene = ImageComposeScene(800, 824, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides source) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    if (expert.value) {
                        ExpertRuleEditor(original, tree, state, {}) { saved += it }
                    } else {
                        RouteConditionBlockEditor(basic.value, { basic.value = it }, {})
                    }
                }
            }
        }

        fun programs() {
            scene.invokeTag("route_process_pick")
            val deadline = System.nanoTime() + 4_000_000_000L
            while (runCatching { scene.tag("program-item-1") }.isFailure && System.nanoTime() < deadline) {
                if (runCatching { scene.tag("program-retry") }.isSuccess) {
                    scene.frame("windows-program-retry")
                    scene.invokeTag("program-retry")
                } else {
                    scene.frame()
                }
            }
            scene.tag("program-item-1")
        }

        private fun selectSameNameAndRetry() {
            repeat(4) { scene.frame() }
            assertEquals(0, count)
            programs()
            scene.press("program-item-1")
            scene.frame("windows-program-path")
            scene.invokeTag("program-apply")
            scene.invokeTag("route-modal-save")
            val values = saved.single().conditions.blocks.single().values
            assertEquals(listOf(second.absolutePath), values)
            val actual = ConditionJson.of(saved.single().conditions)
            assertEquals(setOf("process_path"), actual.keys)
            assertEquals(
                PolicyMatchResult.NO_MATCH,
                PolicyFlowMatcher.match(actual, PolicySimulationInput().withWindowsProcess(first.absolutePath)).result
            )
            expert.value = false
            repeat(4) { scene.frame() }
            programs()
            scene.invokeTag("program-RUNNING")
            scene.invokeTag("program-item-0")
            scene.invokeTag("program-INSTALLED")
            assertEquals(
                ToggleableState.On,
                scene.tag("program-item-0").config[SemanticsProperties.ToggleableState]
            )
            scene.frame("windows-program-name")
            scene.invokeTag("program-cancel")
            assertTrue(basic.value.values.isEmpty())
            programs()
            scene.invokeTag("program-item-0")
            scene.invokeTag("program-SELECTED")
            scene.invokeTag("program-remove-0")
            scene.invokeTag("program-ALL")
            scene.invokeTag("program-file")
            val deadline = System.nanoTime() + 4_000_000_000L
            while (scene.tag("program-apply").config.contains(SemanticsProperties.Disabled) &&
                System.nanoTime() < deadline
            ) {
                scene.frame()
            }
            scene.invokeTag("program-SELECTED")
            scene.tag("program-remove-0")
            scene.frame("windows-programs-chosen-file")
            scene.invokeTag("program-apply")
            assertEquals(listOf("My App.exe"), basic.value.values)
        }

        fun verify() {
            try {
                selectSameNameAndRetry()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun startupRetryHonoursTheSavedSwitchAndAProfileCanGoBackToItsSharedMode() {
        val dir = Files.createTempDirectory("lernet-sign-in-controls")
        val store = DesktopStore(dir)
        val outbound = StoredOutbound(
            "office-exit", "proxy", "socks",
            """{"type":"socks","server":"office.example","server_port":1080}"""
        )
        val office = StoredProfile("office", "Почта", "JSON_PASTE", listOf(outbound), outbound.id, modeOverride = "FULL_VPN")
        store.save(StoredState(profiles = listOf(office), selectedProfileId = office.id, mode = "PROXY", autostart = false))
        val calls = CopyOnWriteArrayList<Boolean>()
        val gate = CountDownLatch(1)
        val controller = DesktopController(store, signInSync = {
            calls.add(it)
            if (calls.size == 1) {
                WindowsAutostart.Outcome.Failed("Системная служба недоступна. Повторите попытку.")
            } else {
                check(gate.await(18, TimeUnit.SECONDS))
                WindowsAutostart.Outcome.Done
            }
        })
        val locked = mutableStateOf(true)
        val scene = ImageComposeScene(664, 856, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    Settings(
                        controller.state.collectAsState().value.saved,
                        controller,
                        DesktopSettingActions({ error("No elevation") }),
                        locked = locked.value,
                    )
                }
            }
        }
        fun await(tag: String) {
            val end = System.nanoTime() + 8_000_000_000L
            do {
                scene.frame()
                if (runCatching { scene.tag(tag) }.isSuccess) return
                Thread.sleep(12)
            } while (System.nanoTime() < end)
            scene.tag(tag)
        }
        try {
            controller.settings.syncAutostart()
            await("settings_open_integration")
            scene.invokeTag("settings_open_integration")
            await("retry_autostart")
            scene.frame("windows-startup-retry")
            scene.press("retry_autostart")
            await("startup_pending")
            assertTrue(runCatching { scene.tag("retry_autostart") }.isFailure)
            assertFalse(controller.state.value.saved.autostart)
            gate.countDown()
            await("startup_done")
            assertEquals(listOf(false, false), calls.toList())
            assertEquals("Запуск при входе выключен", scene.label("startup_done"))
            assertTrue(controller.state.value.message.isBlank())
            scene.frame("windows-startup-confirmed")
            scene.press("settings_back")
            scene.invokeTag("settings_open_runtime")
            assertTrue(scene.tag("mode_follow_global").config.contains(SemanticsProperties.Disabled))
            assertFalse(controller.modes.clearModeOverride(office.copy(name = "Старая почта")))
            assertEquals("FULL_VPN", controller.state.value.saved.profiles.single().modeOverride)
            locked.value = false
            repeat(3) { scene.frame() }
            scene.frame("windows-mode-profile")
            scene.invokeTag("mode_follow_global")
            assertTrue(runCatching { scene.tag("mode_follow_global") }.isFailure)
            assertEquals("PROXY", store.load().mode)
            assertNull(store.load().profiles.single().modeOverride)
        } finally {
            gate.countDown()
            scene.close()
            controller.close()
        }
    }

    @Test fun anExceptionFollowsTheFileNameExactlyAndTheCatalogueKeepsLiteralNames() {
        val dir = Files.createTempDirectory("lernet-exception-list")
        val store = DesktopStore(dir)
        store.save(StoredState(bypassApps = listOf("mail.exe")))
        val controller = DesktopController(store)
        val scene = ImageComposeScene(590, 866, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    val saved = controller.state.collectAsState().value.saved
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(saved.bypassApps, false, controller.settings::setBypassApps, Modifier.fillMaxSize())
                    }
                }
            }
        }
        fun await(tag: String) = scene.awaitTag(tag)
        fun type(name: String, raw: String) {
            assertTrue(scene.tag(name).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(raw)))
            repeat(5) { scene.frame() }
        }
        fun current() = DesktopStore(dir).load().bypassApps
        try {
            repeat(6) { scene.frame() }
            await("program_Mail.exe")
            val checked = SemanticsProperties.ToggleableState
            assertEquals(ToggleableState.On, scene.tag("program_Mail.exe").config[checked])
            assertEquals(ToggleableState.Off, scene.tag("program_mail.exe").config[checked])
            scene.frame("windows-programs-case")
            scene.press("program_Mail.exe")
            assertEquals(listOf("Mail.exe", "mail.exe"), current())
            scene.invokeTag("program_mail.exe")
            assertEquals(listOf("Mail.exe"), current())
            scene.invokeTag("programs_name")
            type("programs_filename", "C:\\Games\\My Game.exe")
            assertTrue(scene.tag("programs_add").config.contains(SemanticsProperties.Disabled))
            scene.frame("windows-programs-name")
            scene.invokeTag("programs_use_name")
            scene.invokeTag("programs_add")
            assertEquals(listOf("Mail.exe", "My Game.exe"), current())
            scene.invokeTag("programs_choose")
            scene.invokeTag("program-INSTALLED")
            await("program-item-1")
            assertTrue(runCatching { scene.tag("program-path-true") }.isFailure)
            assertEquals(ToggleableState.On, scene.tag("program-item-1").config[checked])
            scene.invokeTag("program-item-0")
            scene.invokeTag("program-SELECTED")
            scene.frame("windows-programs-choices")
            scene.invokeTag("program-apply")
            val all = listOf("!Archive.exe", "Mail.exe", "My Game.exe")
            assertEquals(all, current())
            assertFalse(controller.settings.setBypassApps(emptyList(), expected = listOf("Mail.exe")))
            assertFalse(controller.settings.setBypassApps(all + "D:\\Other\\Mail.exe"))
            type("programs_search", "arc")
            scene.invokeTag("programs_reset")
            scene.invokeTag("programs_reset_cancel")
            assertEquals(all, current())
            scene.invokeTag("programs_reset")
            scene.invokeTag("programs_reset_confirm")
            assertTrue(current().isEmpty())
        } finally {
            scene.close()
            controller.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test fun removingTheLastFilteredProgramDoesNotMoveTheNextOneUnderTheMouse() {
        val absent = "Unavailable Studio 2027 for Windows x86_64.exe"
        val original = listOf("Mail.exe", absent)
        val exceptions = mutableStateOf(original)
        val scene = ImageComposeScene(548, 868, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(exceptions.value, false, { next, previous ->
                            check(previous == exceptions.value)
                            exceptions.value = next.toList()
                            true
                        }, Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            scene.awaitTag("program_Studio.exe")
            scene.invokeTag("programs_exceptions")
            fun search(query: String) {
                val input = scene.tag("programs_search").config[SemanticsActions.SetText].action
                assertTrue(checkNotNull(input).invoke(AnnotatedString(query)))
                repeat(4) { scene.frame() }
            }
            search("player")
            assertTrue(scene.label("programs_status").startsWith("В исключениях нет совпадений"))
            scene.frame("windows-programs-filtered-empty")
            search("")
            fun rows() = original.map { scene.tag("program_$it").boundsInRoot }
            val before = rows()
            scene.frame("windows-programs-review-before")
            scene.press("program_Mail.exe")
            assertEquals(listOf(absent), exceptions.value)
            assertEquals(before, rows())
            scene.press("program_$absent")
            assertTrue(exceptions.value.isEmpty())
            scene.frame("windows-programs-review-after")
            assertEquals(before, rows())
            scene.press("program_Mail.exe")
            assertEquals(listOf("Mail.exe"), exceptions.value)
            scene.invokeTag("programs_exceptions")
            assertTrue(runCatching { scene.tag("program_$absent") }.isFailure)
            scene.tag("program_Studio.exe")
        } finally {
            scene.close()
        }
    }

    @Test fun aSecondClickOnTheSameProgramDoesNotChangeTheNeighbour() {
        val exceptions = mutableStateOf(emptyList<String>())
        val scene = ImageComposeScene(548, 834, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides ReviewPrograms) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(exceptions.value, false, { next, previous ->
                            check(previous == exceptions.value)
                            exceptions.value = next.toList()
                            true
                        }, Modifier.fillMaxSize())
                    }
                }
            }
        }
        try {
            val names = listOf("Mail.exe", "Player.exe", "Studio.exe")
            scene.awaitTag("program_Studio.exe")
            repeat(4) { scene.frame() }
            fun rows() = names.map { scene.tag("program_$it").boundsInRoot }
            val before = rows()
            scene.frame("windows-programs-all")
            scene.press("program_Studio.exe")
            assertEquals(listOf("Studio.exe"), exceptions.value)
            scene.frame("windows-programs-exception")
            assertEquals(before, rows())
            val point = before.last().center
            scene.pointer(PointerEventType.Press, point, true)
            scene.pointer(PointerEventType.Release, point, false)
            repeat(4) { scene.frame() }
            assertEquals(emptyList<String>(), exceptions.value)
            assertEquals(before, rows())
        } finally {
            scene.close()
        }
    }

    @Test fun refreshingTheRunningListKeepsRowsWhileReadingAndAfterFailure() {
        checkListRefresh(548, 868, 1.15f)
        checkListRefresh(360, 1270, 1.65f)
    }

    private fun checkListRefresh(width: Int, height: Int, font: Float) {
        val suffix = if (width < 400) "-narrow" else ""
        val gate = CountDownLatch(1)
        val reads = AtomicInteger()
        val source = object : ProgramSource by ReviewPrograms {
            override fun current(): List<WindowsAppEntry> = when (reads.incrementAndGet()) {
                1 -> ReviewPrograms.current()
                2 -> {
                    check(gate.await(10, TimeUnit.SECONDS))
                    throw CancellationException("Only this scan was interrupted")
                }
                else -> listOf(WindowsAppEntry("Текст", File("C:\\Tools\\Writer.exe"), running = true))
            }
        }
        val selections = mutableStateOf(listOf("Mail.exe"))
        val scene = ImageComposeScene(width, height, Density(1f, font), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides source) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface(Modifier.fillMaxSize()) {
                        ProgramsThroughVpn(selections.value, false, { next, previous ->
                            check(previous == selections.value)
                            selections.value = next.toList()
                            true
                        })
                    }
                }
            }
        }
        try {
            scene.awaitTag("program_Studio.exe")
            val before = scene.tag("program_Studio.exe").boundsInRoot
            scene.invokeTag("programs_refresh")
            assertTrue(scene.tag("programs_refresh").config.contains(SemanticsProperties.Disabled))
            assertEquals(before, scene.tag("program_Studio.exe").boundsInRoot)
            scene.frame("windows-programs-refresh$suffix")
            gate.countDown()
            scene.awaitTag("programs_unavailable")
            assertEquals(before, scene.tag("program_Studio.exe").boundsInRoot)
            scene.frame("windows-programs-refresh-failed$suffix")
            scene.press("program_Studio.exe")
            assertEquals(listOf("Mail.exe", "Studio.exe"), selections.value)
            scene.invokeTag("programs_refresh")
            scene.awaitTag("program_Writer.exe")
            scene.tag("program_Studio.exe")
            assertTrue(runCatching { scene.tag("program_Player.exe") }.isFailure)
            assertTrue(runCatching { scene.tag("programs_unavailable") }.isFailure)
            assertEquals(3, reads.get())
        } finally {
            gate.countDown()
            scene.close()
        }
    }

    @Test fun anUnavailableProcessListDoesNotBlockInstalledProgramsOrUndoAChoice() {
        val reads = AtomicInteger()
        val source = object : ProgramSource by ReviewPrograms {
            override fun current(): List<WindowsAppEntry> {
                if (reads.incrementAndGet() == 1) throw SecurityException("No access to running programs")
                return ReviewPrograms.current()
            }

            override fun entries() = ReviewPrograms.entries().take(1)
        }
        val applied = mutableListOf<List<String>>()
        val scene = ImageComposeScene(548, 820, Density(1f, 1.15f), coroutineContext = ui) {
            CompositionLocalProvider(LocalProgramSource provides source) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    WindowsProgramPicker(emptyList(), false, {}) { applied += it }
                }
            }
        }
        try {
            scene.awaitTag("program-retry")
            assertTrue(scene.tag("program-item-0").config.contains(SemanticsProperties.Disabled))
            scene.invokeTag("program-path-true")
            scene.press("program-item-0")
            scene.frame("windows-programs-installed-only")
            scene.invokeTag("program-retry")
            scene.awaitTag("program-item-3")
            assertTrue(runCatching { scene.tag("program-retry") }.isFailure)
            scene.invokeTag("program-INSTALLED")
            assertEquals(ToggleableState.On, scene.tag("program-item-0").config[SemanticsProperties.ToggleableState])
            scene.invokeTag("program-apply")
            assertEquals(listOf(listOf(File("C:\\Backup\\!Archive.exe").absolutePath)), applied)
            assertEquals(2, reads.get())
        } finally {
            scene.close()
        }
    }

    @Test fun anExpertRuleCanSelectOneOfTwoSameNamedFilesAndTheBasicPickerCanSelectBothByName() {
        ProgramSelection().verify()
    }
}
