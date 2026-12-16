package app.lernet.ui.audit

import android.app.Application
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.lifecycleScope
import app.lernet.R
import app.lernet.config.net.LocalProxyAccess
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.settings.SettingsStore
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.controls.BlankNumber
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.NumberFormatSpec
import app.lernet.ui.controls.ProxyCredentialsEditor
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.home.HomeLibraryNavigation
import app.lernet.ui.home.HomeNavigation
import app.lernet.ui.home.HomeReadings
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.nav.Dest
import app.lernet.ui.settings.SettingField
import app.lernet.ui.settings.SettingIssue
import app.lernet.ui.settings.SettingsIntent
import app.lernet.ui.settings.SettingsNavigation
import app.lernet.ui.settings.SettingsScreen
import app.lernet.ui.settings.SettingsUiState
import app.lernet.ui.settings.SettingsWriteNotice
import app.lernet.ui.settings.SettingsWriter
import app.lernet.ui.settings.SettingsWrites
import app.lernet.vpn.BootRestorePreference
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsDirectoryUiTest : ScreenFixture() {
    @Test fun settingsBasic() {
        show(Dest.Settings) {
            SettingsScreen(
                SettingsUiState(),
                {},
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_vpn-apps").assertExistsCompat()
        shot("android-settings-basic")
    }

    @Test fun settingsSearchSurvivesNavigationAndHasARecoverableEmptyState() {
        show(Dest.Settings) {
            SettingsScreen(
                SettingsUiState(),
                {},
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        fun search(value: String) = rule.onNodeWithTag("settings_search").performScrollTo().performTextReplacement(value)
        search("размер шрифта")
        rule.onNodeWithTag("settings_open_proxy").assertDoesNotExist()
        shot("android-settings-search")
        rule.onNodeWithTag("settings_open_appearance").performScrollTo().performClick()
        rule.onNodeWithText("Размер надписей").assertExists()
        val link = rule.onNodeWithTag("effect_open_integration").performScrollTo()
        val position = link.fetchSemanticsNode().boundsInWindow.top
        link.performClick()
        rule.onNodeWithTag("settings_boot_restore").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("Размер надписей").assertExists()
        link.assertIsDisplayed()
        Assert.assertEquals(position, link.fetchSemanticsNode().boundsInWindow.top, 2f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("settings_open_appearance").assertExists()
        rule.onNodeWithTag("settings_open_defaults").assertDoesNotExist()
        search("нет-такой-настройки")
        shot("android-settings-search-empty")
        rule.onNodeWithTag("settings_show_all").performScrollTo().performClick()
        rule.onNodeWithTag("settings_open_proxy").assertExists()
        rule.onNodeWithTag("settings_open_defaults").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun keyboardStepsRespectLimitsAndInheritedValues() {
        val number = mutableStateOf("")
        val committed = mutableListOf<String>()
        show(Dest.Settings) {
            InstrumentNumberField(
                "Порт DNS",
                number.value,
                { number.value = it },
                NumberFormatSpec(1..65535, initial = 53, blank = BlankNumber.DEFAULT),
                onCommit = { committed += it },
            )
        }
        val entry = rule.onNodeWithContentDescription("Порт DNS")
        entry.performClick().performKeyInput { pressKey(Key.DirectionUp) }
        rule.runOnIdle { check(number.value == "54" && committed.last() == "54") }
        entry.performTextReplacement("65535")
        entry.performKeyInput { pressKey(Key.DirectionUp) }
        rule.runOnIdle { check(number.value == "65535") }
        entry.performTextReplacement("0")
        rule.onNodeWithText("Введите число от 1 до 65535").assertIsDisplayed()
        entry.performKeyInput { pressKey(Key.DirectionUp) }
        rule.runOnIdle { check(number.value == "1") }
        entry.performTextReplacement("")
        rule.onNodeWithText("Введите число от 1 до 65535").assertDoesNotExist()
    }

    @Test fun invalidCredentialsDoNotReplaceLastSavedPair() {
        val pairs = mutableListOf<Pair<String, String>>()
        show(Dest.Settings) {
            ProxyCredentialsEditor("user", "old") { user, pass -> pairs += user to pass }
        }
        val field = rule.onNodeWithTag("proxy_password")
        field.performTextReplacement("a".repeat(65))
        rule.onNodeWithText("Не более 64", substring = true).assertIsDisplayed()
        rule.mainClock.advanceTimeBy(1_200)
        rule.runOnIdle { check(pairs.isEmpty()) }
        field.performTextReplacement("new")
        rule.mainClock.advanceTimeBy(1_200)
        rule.runOnIdle { check(pairs.single() == "user" to "new") }
        field.performTextReplacement("old")
        rule.mainClock.advanceTimeBy(1_200)
        rule.runOnIdle { check(pairs.last() == "user" to "old") }
    }

    @Test fun proxyDetailsStartHiddenAndTheCopyCommandsHaveDifferentScope() {
        val access = LocalProxyAccess(2080, "test", "example-visible-only-on-request")
        var copy = ""
        var writable = false
        show(Dest.Settings) {
            RunningProxyPanel(access) { value ->
                if (writable) copy = value
                writable
            }
        }
        rule.onNodeWithText(access.password, substring = true).assertDoesNotExist()
        rule.onNodeWithTag("proxy_copy_address").performClick()
        rule.onNodeWithTag("proxy_copy_result").assertTextEquals("Не удалось скопировать. Повторите ещё раз.")
        rule.runOnIdle {
            check(copy.isEmpty())
            writable = true
        }
        rule.onNodeWithTag("proxy_copy_address").performClick()
        rule.runOnIdle { check(copy == access.address) }
        rule.onNodeWithTag("proxy_copy_url").performClick()
        rule.runOnIdle { check(copy == access.url()) }
        rule.onNodeWithTag("proxy_reveal").performClick()
        rule.onNodeWithText(access.password, substring = true).assertIsDisplayed()
        rule.onNodeWithTag("proxy_reveal").performClick()
        rule.onNodeWithText(access.password, substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun narrowProtectionAndLargePrintKeepBothTheCaptionAndPanelCorners() {
        show(Dest.Settings, 150) {
            SettingsScreen(
                SettingsUiState(),
                {},
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_protection").performScrollTo().performClick()
        val target = rule.onNodeWithTag("settings_leaks").performScrollTo().fetchSemanticsNode().boundsInWindow
        val title = rule.onNodeWithText(rule.activity.getString(R.string.settings_leaks_row), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInWindow
        val value = rule.onNodeWithText(rule.activity.getString(R.string.settings_leaks_value), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInWindow
        Assert.assertTrue(value.left >= target.left && value.right < target.right && value.top >= title.bottom - 1f)
        shot("android-settings-protection-320-150")
        val img = BitmapFactory.decodeFile("build/reports/ui/audit/android-settings-protection-320-150.png")
        for (x in listOf(0, img.width - 1)) {
            val pixel = img.getPixel(x, img.height - 1)
            Assert.assertTrue(
                "dark foot rail, x=$x",
                Color.red(pixel) < 110 && Color.alpha(pixel) == 255
            )
        }
        img.recycle()
    }

    @Test fun settingsProbeAddressOnlyChangesOnExplicitCommitAndDoesNotRelabelTheRunningSession() {
        val saved = mutableStateOf(SettingsUiState(runningHealthUrl = "https://old.example/"))
        val changes = mutableListOf<String>()
        show(Dest.Settings, 125) {
            SettingsScreen(
                saved.value,
                { intent ->
                    if (intent is SettingsIntent.SetHealthUrl) {
                        changes += intent.value
                        saved.value = saved.value.copy(settings = saved.value.settings.copy(healthUrl = intent.value))
                    }
                },
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_recovery").performScrollTo().performClick()
        fun edit(text: String) = rule.onNodeWithTag("settings_health_url").performScrollTo().performTextReplacement(text)
        edit("https://site.test:65536/")
        rule.onNodeWithTag("settings_health_save").assertDoesNotExist()
        rule.onNodeWithText("Укажите порт", substring = true).assertExists()
        shot("android-settings-probe-invalid")
        // Stay valid while typing. The visible save key must not keep the first valid prefix.
        edit("first.example/short")
        rule.onNodeWithTag("settings_health_save").performScrollTo().assertIsEnabled()
        edit("пример.рф:8443/path")
        rule.mainClock.advanceTimeBy(1500)
        check(changes.isEmpty())
        rule.onNodeWithTag("settings_health_save").performScrollTo().performClick()
        rule.waitForIdle()
        check(changes.single() == "https://xn--e1afmkfd.xn--p1ai:8443/path")
        rule.onNodeWithText("используется old.example", substring = true).performScrollTo().assertIsDisplayed()
        shot("android-settings-probe-saved")
        rule.onNodeWithTag("settings_health_reset").performScrollTo().performClick()
        rule.onNodeWithTag("settings_health_cancel").performScrollTo().performClick()
        check(changes.size == 1)
        rule.onNodeWithTag("settings_health_reset").performScrollTo().performClick()
        rule.onNodeWithTag("settings_health_save").performScrollTo().performClick()
        rule.runOnIdle { check(changes.last() == HealthEndpoint.DEFAULT) }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aLateWriteErrorLeadsBackToThatSectionAndDismissalAcknowledgesTheExactAttempt() {
        val issue = SettingIssue(SettingField.HEALTH, 17)
        val failed = mutableStateOf<SettingIssue?>(null)
        val settings = mutableStateOf(false)
        val host = SnackbarHostState()
        val receipts = mutableListOf<SettingIssue>()
        show(Dest.Home, 150, secondary = { settings.value }) {
            Box(Modifier.fillMaxSize()) {
                SettingsWriteNotice(failed.value, settings.value, host) { settings.value = true }
                if (settings.value) {
                    val writes = SettingsWrites(issues = listOfNotNull(failed.value))
                    SettingsScreen(
                        SettingsUiState(writes = writes),
                        { event ->
                            if (event is SettingsIntent.Acknowledge) {
                                receipts += event.issue
                                failed.value = null
                            }
                        },
                        navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
                    )
                } else {
                    val state = HomeUiState(
                        profiles = profiles, activeProfile = profiles.first(), loading = false, engineAvailable = true,
                    )
                    HomeScreen(
                        state,
                        {},
                        HomeNavigation(
                            HomeLibraryNavigation({}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                            onOpenExpert = {},
                        ),
                        HomeReadings({}),
                    )
                }
                InstrumentMessages(host, Modifier.align(Alignment.BottomCenter))
            }
        }
        rule.runOnIdle { failed.value = issue }
        rule.onNodeWithTag("message_action").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithTag("session_inspector").assertIsDisplayed()
        shot("android-settings-failed-late")
        rule.onNodeWithTag("message_action").performTouchInput { click(center) }
        rule.onNodeWithTag("settings_save_error").assertIsDisplayed().assertTextContains("Адрес проверки связи", substring = true)
        val open = rule.onNodeWithTag("settings_write_open").performScrollTo()
        shot("android-settings-failed-section")
        open.performTouchInput { click(center) }
        rule.onNodeWithTag("settings_write_open").assertDoesNotExist()
        rule.onNodeWithTag("settings_health_url").assertExists()
        rule.onNodeWithTag("settings_write_dismiss").performScrollTo().performTouchInput { click(center) }
        rule.onNodeWithTag("settings_save_error").assertDoesNotExist()
        rule.onNodeWithTag("settings_health_url").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { check(receipts == listOf(issue)) }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun everyParameterNamedInASaveErrorCanBeFoundWithThoseExactWords() {
        show(Dest.Settings, 135) {
            SettingsScreen(
                SettingsUiState(),
                {},
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        val search = rule.onNodeWithTag("settings_search")
        for (field in SettingField.entries) {
            val label = rule.activity.getString(field.title)
            search.performScrollTo().performTextReplacement(label)
            rule.onNodeWithTag("settings_open_${field.panel.screenId}").assertExists()
            if (field == SettingField.PROXY) shot("android-settings-search-credentials")
            if (field == SettingField.APPS) {
                rule.onNodeWithTag("settings_open_vpn-apps").assertTextContains(label, substring = true)
            }
        }
    }

    @Test fun integrationReportsTheRealPermissionAndTheSavedBootFlag() {
        val ctx = rule.activity
        val boot = BootRestorePreference
        check(boot.set(ctx, false))
        val setting = mutableStateOf(SettingsUiState())
        setting.value = setting.value.copy(settings = setting.value.settings.copy(edgeAlert = true))
        val changes = mutableListOf<Boolean>()
        val writer = SettingsWriter(ctx.applicationContext, SettingsStore(ctx), ctx.lifecycleScope)
        show(Dest.Settings, 135) {
            val writes = writer.status.collectAsState().value
            SettingsScreen(
                setting.value.copy(writes = writes),
                { intent ->
                    if (intent is SettingsIntent.SetBootRestore) writer.submit(intent)
                    if (intent is SettingsIntent.SetEdgeAlert) {
                        changes += intent.enabled
                        setting.value = setting.value.copy(settings = setting.value.settings.copy(edgeAlert = intent.enabled))
                    }
                },
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_integration").performScrollTo().performClick()
        val start = rule.onNodeWithTag("settings_boot_restore")
        rule.waitUntil(5000) { !writer.status.value.bootBusy }
        start.assertIsOff().assertIsEnabled().performClick()
        // SharedPreferences publishes the in-memory value before commit() returns.
        // Wait for the UI's disk acknowledgement as well as a fresh preference read.
        rule.waitUntil(5000) {
            val config = start.fetchSemanticsNode().config
            SemanticsProperties.Disabled !in config &&
                config[SemanticsProperties.ToggleableState] ==
                ToggleableState.On
        }
        check(boot.enabled(ctx))
        start.assertIsOn()
        rule.onNodeWithTag("settings_edge_alert").assertIsOff()
        val disable = rule.onNodeWithTag("settings_edge_disable").performScrollTo()
        shot("android-settings-integration-no-access")
        disable.performClick()
        rule.onNodeWithTag("settings_edge_disable").assertDoesNotExist()
        rule.runOnIdle { check(changes == listOf(false)) }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun appearanceProvidesAWorkingOfflinePracticePanel() {
        val actions = mutableListOf<SettingsIntent>()
        show(Dest.Settings, 135) {
            SettingsScreen(
                SettingsUiState(),
                { actions += it },
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_appearance").performScrollTo().performClick()
        rule.onNodeWithText("Механика органов управления").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        shot("android-settings-practice", dialog = true)
        rule.onNodeWithTag("home_profile_change").performScrollTo().performClick()
        rule.onNodeWithText("Резерв").assertExists()
        rule.onNodeWithContentDescription("Учебный рубильник").performScrollTo().performClick()
        rule.onNodeWithTag("dns_ipv4_3").performScrollTo().assertIsDisplayed()
        shot("android-settings-practice-dials", dialog = true)
        rule.onNodeWithText("Готово").assertIsDisplayed().performTouchInput { click(center) }
        rule.onNodeWithTag("home_profile_change").assertDoesNotExist()
        rule.runOnIdle { check(actions.isEmpty()) }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun journalLimitNeedsASecondChoiceAndKeepsTheDraftOnCancel() {
        val saved = mutableStateOf(SettingsUiState())
        val proposed = mutableListOf<Int>()
        show(Dest.Settings, 135) {
            SettingsScreen(
                saved.value,
                { intent ->
                    when (intent) {
                        is SettingsIntent.ProposeJournal -> {
                            proposed += intent.mb
                            saved.value = saved.value.copy(pendingJournalMb = intent.mb)
                        }
                        SettingsIntent.DismissJournal -> saved.value = saved.value.copy(pendingJournalMb = null)
                        else -> error("Only a proposal and cancellation are expected")
                    }
                },
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_logging").performScrollTo().performClick()
        val entry = rule.onNodeWithContentDescription(rule.activity.getString(R.string.settings_journal_limit))
        val apply = rule.onNodeWithText(rule.activity.getString(R.string.apply))
        val title = rule.onNodeWithText(rule.activity.getString(R.string.settings_journal_confirm_title))
        entry.performScrollTo().performTextReplacement("501")
        apply.assertIsNotEnabled()
        title.assertDoesNotExist()
        entry.performScrollTo().performTextReplacement("7")
        apply.performScrollTo().assertIsEnabled().performTouchInput { click(center) }
        title.assertExists()
        shot("android-settings-journal-consent", dialog = true)
        rule.onNodeWithText(rule.activity.getString(R.string.cancel)).assertIsDisplayed().performTouchInput { click(center) }
        title.assertDoesNotExist()
        entry.assertTextContains("7")
        rule.runOnIdle { check(proposed == listOf(7) && saved.value == SettingsUiState()) }
    }

    @Test fun settingsAdvanced() {
        show(Dest.Settings) {
            SettingsScreen(
                SettingsUiState(),
                {},
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        rule.onNodeWithTag("settings_open_defaults").performScrollTo().performClick()
        for (octet in 0..3) rule.onNodeWithTag("dns_ipv4_$octet").assertExistsCompat()
        shot("android-settings-advanced")
    }

    @Test fun openSettingsFromDirectoryAndReturnWithoutLosingThePage() {
        show(Dest.Settings) {
            SettingsScreen(
                SettingsUiState(),
                {},
                navigation = SettingsNavigation(onBack = {}, onShareLogs = {}),
            )
        }
        val back = rule.activity.getString(R.string.back)
        SettingPanel.entries.filter { it != SettingPanel.APPS }.forEach { panel ->
            rule.onNodeWithTag("settings_open_" + panel.screenId).performScrollTo().performClick()
            rule.onNodeWithText(panel.title).assertExistsCompat()
            if (panel == SettingPanel.UPDATES) {
                rule.onNodeWithText("Ядро · версия неизвестна").assertExistsCompat()
            }
            shot("android-settings-" + panel.screenId)
            rule.onNodeWithContentDescription(back).performClick()
        }
    }
}
