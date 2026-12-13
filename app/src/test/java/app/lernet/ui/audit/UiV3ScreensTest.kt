package app.lernet.ui.audit

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.geometry.Offset
import app.lernet.engine.policy.VpnStatus
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import app.lernet.config.model.Group
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileSource
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveVia
import app.lernet.ui.config.ConfigEditorScreen
import app.lernet.ui.config.ConfigEditorUiState
import app.lernet.ui.diag.DiagScreen
import app.lernet.ui.diag.DiagUiState
import app.lernet.ui.home.ConfigDrawer
import app.lernet.ui.home.DrawerActions
import app.lernet.ui.importcfg.ImportScreen
import app.lernet.ui.importcfg.ImportUiState
import app.lernet.ui.settings.SettingsScreen
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.SettingsUiState
import app.lernet.ui.theme.LerNetTheme
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The same screens the UI audit photographed (its AuditScreensTest), after UI v3.
 * Pictures go to build/reports/ui/audit; they are reviewed by eye, nothing is compared pixel by pixel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiV3ScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun profile(id: String, name: String) = Profile(
        id = id, name = name, createdAtEpochMs = 0, updatedAtEpochMs = 0, source = ProfileSource.VLESS,
        selectedOutboundId = "main", outbounds = emptyList(), subscriptionUrl = null, lastRefreshEpochMs = null,
    )
    private val profiles = listOf(profile("nl", "Нидерланды"), profile("de", "Германия"), profile("fi", "Финляндия"), profile("us", "США"))
    private val groups = listOf(Group("work", "Работа", listOf("nl", "de")))

    private fun show(dest: app.lernet.ui.nav.Dest, scale: Int = 100, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent {
            LerNetTheme {
                app.lernet.ui.controls.InstrumentAppearance(scale, false) {
                app.lernet.ui.nav.SessionInspectorDrawer("Проверка пути", emptyList(), {}) {
                androidx.compose.runtime.CompositionLocalProvider(app.lernet.ui.nav.LocalWorkspaceStatus provides
                    app.lernet.ui.nav.StripStatus("Отключено", app.lernet.ui.nav.StripTone.OFF)) {
                app.lernet.ui.nav.WorkspaceFrame(true, true, header = {
                    app.lernet.ui.nav.WorkspaceToolbar(false, {}, null, {}, {}, {})
                }, footer = { app.lernet.ui.nav.VpnSectionBar(dest, true) {} }) { content() }
                }
                }
                }
            }
        }
    }

    private fun shot(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/audit/$name.png")
        file.parentFile?.mkdirs()
        rule.waitForIdle()
        rule.runOnIdle {
            val activity = rule.activity.window.decorView
            val view = if (dialog) android.view.inspector.WindowInspector.getGlobalWindowViews().last {
                it !== activity && it.isShown && it.width > 0 && it.height > 0
            } else activity
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun siteOfflineAllowsEditingAndLeavingWithoutAProbe() {
        var back = false
        val source = app.lernet.engine.site.SiteObservation("local",
            requireNotNull(app.lernet.engine.site.SiteAddress.parse("news.example")),
            app.lernet.engine.site.SiteRoute.VPN, "Работа", "Новости", 1712345000000, 189, 29000, false)
        show(app.lernet.ui.nav.Dest.SiteCheck) {
            app.lernet.ui.controls.SiteCheckWorkspace(source, listOf(source), { null }, { error("Offline session opened") },
                { back = true }, onOpenJournal = {})
        }
        shot("android-site-offline")
        rule.onNodeWithTag("site_check_address").performTextReplacement("https://")
        rule.onNodeWithTag("site_check_apply").performClick()
        rule.onNodeWithText("Не удалось прочитать адрес").assertExists()
        shot("android-site-invalid")
        rule.onNodeWithTag("site_check_address").performTextReplacement("https://news.example/section?query=local")
        rule.onNodeWithTag("site_recent_local").performScrollTo().performClick()
        rule.onNodeWithText("Получены данные").assertExists()
        rule.onNodeWithTag("site_check_back").performClick()
        rule.runOnIdle { check(back) }
    }

    @Test fun traceImportKeepsBadTextForCorrectionAndReturnsToTheJournal() {
        var journal = false
        show(app.lernet.ui.nav.Dest.Trace) {
            app.lernet.ui.controls.TraceSurface({}, { journal = true }) {}
        }
        rule.onNodeWithTag("trace_origin_server").performClick()
        rule.onNodeWithTag("trace_guide").performClick()
        shot("android-trace-inbox")
        rule.onNodeWithTag("trace_exit_journal").performClick()
        rule.runOnIdle { check(journal) }
        rule.onNodeWithTag("trace_import").performClick()
        rule.onNodeWithTag("trace_import_text").performTextReplacement("example.org")
        rule.onNodeWithTag("trace_import_confirm").performClick()
        rule.onNodeWithText("Переходы не найдены", substring = true).assertExists()
        rule.onNodeWithText("example.org").assertExists()
        shot("android-trace-invalid", dialog = true)
        rule.onNodeWithTag("trace_import_text").performTextReplacement("1  192.0.2.1  2 ms\n2  * * *\n3  192.0.2.42  18 ms")
        rule.onNodeWithTag("trace_import_confirm").performClick()
        rule.onNodeWithText("Без ответа · 1", substring = true).assertExists()
        shot("android-trace-open")
    }

    @Test fun settingsBasic() {
        show(app.lernet.ui.nav.Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        rule.onNodeWithTag("settings_open_vpn-apps").assertExistsCompat()
        shot("android-settings-basic")
    }

    @Test fun settingsSearchSurvivesNavigationAndHasARecoverableEmptyState() {
        show(app.lernet.ui.nav.Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        fun search(value: String) = rule.onNodeWithTag("settings_search").performScrollTo().performTextReplacement(value)
        search("размер шрифта")
        rule.onNodeWithTag("settings_open_proxy").assertDoesNotExist()
        shot("android-settings-search")
        rule.onNodeWithTag("settings_open_appearance").performScrollTo().performClick()
        rule.onNodeWithText("Размер надписей").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("settings_open_appearance").assertExists()
        rule.onNodeWithTag("settings_open_defaults").assertDoesNotExist()
        search("нет-такой-настройки")
        shot("android-settings-search-empty")
        rule.onNodeWithTag("settings_show_all").performScrollTo().performClick()
        rule.onNodeWithTag("settings_open_proxy").assertExists()
        rule.onNodeWithTag("settings_open_defaults").assertExists()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun keyboardStepsRespectLimitsAndInheritedValues() {
        val number = androidx.compose.runtime.mutableStateOf("")
        val committed = mutableListOf<String>()
        show(app.lernet.ui.nav.Dest.Settings) {
            app.lernet.ui.controls.InstrumentNumberField("Порт DNS", number.value, { number.value = it },
                1..65535, initial = 53, blankUsesDefault = true, onCommit = { committed += it })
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
        show(app.lernet.ui.nav.Dest.Settings) {
            app.lernet.ui.controls.ProxyCredentialsEditor("user", "old") { user, pass -> pairs += user to pass }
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

    @Test fun historyKeepsOneMomentUnderTheFingerUntilRefresh() {
        var clock = System.currentTimeMillis() - 90_000
        val trail = app.lernet.engine.policy.SessionTrail { clock }
        repeat(90) { i ->
            val status = when (i) {
                in 15..27 -> VpnStatus.WAITING_NETWORK
                in 28..32 -> VpnStatus.CHECKING
                in 60..66 -> VpnStatus.RETRYING
                in 67..72 -> VpnStatus.RECONNECTING
                else -> VpnStatus.ONLINE
            }
            trail.record(status, if (i < 73) "a" else "b", if (i < 73) 1L else 2L,
                i * 12_000L + i % 4 * 3_900L, i * i * 4096L)
            clock += 1_000
        }
        show(app.lernet.ui.nav.Dest.Home) {
            app.lernet.ui.controls.sessionMeterSlot(trail, { if (it == "a") "Нидерланды" else "Германия" }, {})?.invoke()
        }
        rule.onNodeWithTag("session_meter").performClick()
        rule.onNodeWithText(VpnStatus.ONLINE.text).assertIsDisplayed()
        shot("android-history-live", dialog = true)
        rule.runOnIdle { trail.record(VpnStatus.OFF, null) }
        rule.onNodeWithTag("session_previous").performClick()
        rule.onNodeWithText("Смена выхода · Нидерланды → Германия").assertIsDisplayed()
        shot("android-history-switch", dialog = true)
        rule.onNodeWithTag("session_chart").performTouchInput {
            down(center)
            moveTo(Offset(width * .24f, center.y))
            advanceEventTime(70)
            up()
        }
        rule.onNodeWithText(VpnStatus.WAITING_NETWORK.text).assertIsDisplayed()
        rule.onNodeWithText("Состояние длилось · 13 с").assertIsDisplayed()
        shot("android-history-wait", dialog = true)
        rule.onNodeWithTag("session_clear").performScrollTo().performClick()
        rule.onNodeWithTag("session_clear_cancel").performClick()
        rule.onNodeWithText(VpnStatus.WAITING_NETWORK.text).assertIsDisplayed()
        rule.onNodeWithTag("session_refresh").performClick()
        rule.onNodeWithText(VpnStatus.OFF.text).assertIsDisplayed()
        rule.onNodeWithTag("session_clear").performScrollTo().performClick()
        rule.onNodeWithTag("session_clear_yes").performClick()
        rule.runOnIdle { check(trail.snapshot().isEmpty()) }
    }

    @Test fun proxyDetailsStartHiddenAndTheTwoCopyCommandsHaveDifferentScope() {
        val access = app.lernet.config.net.LocalProxyAccess(2080, "test", "example-visible-only-on-request")
        var copy = ""
        show(app.lernet.ui.nav.Dest.Settings) {
            app.lernet.ui.controls.RunningProxyPanel(access) { copy = it }
        }
        rule.onNodeWithText(access.password, substring = true).assertDoesNotExist()
        rule.onNodeWithTag("proxy_copy_address").performClick()
        rule.runOnIdle { check(copy == access.address) }
        rule.onNodeWithTag("proxy_copy_url").performClick()
        rule.runOnIdle { check(copy == access.url()) }
        rule.onNodeWithTag("proxy_reveal").performClick()
        rule.onNodeWithText(access.password, substring = true).assertIsDisplayed()
        rule.onNodeWithTag("proxy_reveal").performClick()
        rule.onNodeWithText(access.password, substring = true).assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w320dp-h700dp-mdpi")
    fun narrowProtectionAndLargePrintKeepBothTheCaptionAndPanelCorners() {
        show(app.lernet.ui.nav.Dest.Settings, 150) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        rule.onNodeWithTag("settings_open_protection").performScrollTo().performClick()
        val target = rule.onNodeWithTag("settings_leaks").performScrollTo().fetchSemanticsNode().boundsInWindow
        val title = rule.onNodeWithText(rule.activity.getString(app.lernet.R.string.settings_leaks_row), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInWindow
        val value = rule.onNodeWithText(rule.activity.getString(app.lernet.R.string.settings_leaks_value), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInWindow
        org.junit.Assert.assertTrue(value.left >= target.left && value.right < target.right && value.top >= title.bottom - 1f)
        shot("android-settings-protection-320-150")
        val img = android.graphics.BitmapFactory.decodeFile("build/reports/ui/audit/android-settings-protection-320-150.png")
        for (x in listOf(0, img.width - 1)) {
            val pixel = img.getPixel(x, img.height - 1)
            org.junit.Assert.assertTrue("dark foot rail, x=$x", android.graphics.Color.red(pixel) < 110 && android.graphics.Color.alpha(pixel) == 255)
        }
        img.recycle()
    }

    @Test fun settingsAppsThroughVpn() {
        val packages = org.robolectric.Shadows.shadowOf(rule.activity.packageManager)
        val browser = "org.example.browser"
        val office = "org.example.office"
        listOf(browser to "Браузер", office to "Офисный клиент").forEach { (id, label) ->
            packages.installPackage(PackageInfo().apply {
                packageName = id
                applicationInfo = ApplicationInfo().apply { packageName = id; nonLocalizedLabel = label }
            })
        }
        val bypass = androidx.compose.runtime.mutableStateOf(setOf(office))
        show(app.lernet.ui.nav.Dest.Apps) { AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}) }
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("app_" + office).fetchSemanticsNodes().isNotEmpty() }
        shot("android-settings-vpn-apps")
        rule.onNodeWithTag("app_" + office).performClick()
        rule.runOnIdle { org.junit.Assert.assertTrue(bypass.value.isEmpty()) }
    }

    @Test fun settingsAdvanced() {
        show(app.lernet.ui.nav.Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        rule.onNodeWithTag("settings_open_defaults").performScrollTo().performClick()
        for (octet in 0..3) rule.onNodeWithTag("dns_ipv4_$octet").assertExistsCompat()
        shot("android-settings-advanced")
    }

    @Test fun openSettingsFromDirectoryAndReturnWithoutLosingThePage() {
        show(app.lernet.ui.nav.Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        val back = rule.activity.getString(app.lernet.R.string.back)
        app.lernet.ui.controls.SettingPanel.entries.filter { it != app.lernet.ui.controls.SettingPanel.APPS }.forEach { panel ->
            rule.onNodeWithTag("settings_open_" + panel.screenId).performScrollTo().performClick()
            rule.onNodeWithText(panel.title).assertExistsCompat()
            shot("android-settings-" + panel.screenId)
            rule.onNodeWithContentDescription(back).performClick()
        }
    }

    private fun conn(id: String, app: String, host: String, via: LiveVia, rule: String?, status: LiveConnStatus) = LiveConn(
        id = id, app = app, uid = 10123, destHost = host, destPort = 443, domain = host, outbound = if (via == LiveVia.PROXY) "proxy" else "direct",
        via = via, uplink = 2400, downlink = 81000, rule = rule, status = status, protocol = "tls", transport = "tcp", createdAt = 1_700_000_000_000,
    )

    private val rows = listOf(
        conn("1", "org.telegram.messenger", "149.154.167.50", LiveVia.PROXY, "Иначе", LiveConnStatus.OPEN),
        conn("2", "com.android.chrome", "youtube.com", LiveVia.PROXY, "YouTube", LiveConnStatus.CLOSED),
        conn("3", "ru.sberbankmobile", "online.sberbank.ru", LiveVia.DIRECT, "Банки напрямую", LiveConnStatus.OPEN),
        conn("4", "com.android.chrome", "ya.ru", LiveVia.DIRECT, "Страна: RU", LiveConnStatus.UNFINISHED),
    )

    @Test fun technicalJournalReadsOnDemandAndRetainsSearchAcrossRefresh() {
        var reads = 0
        show(app.lernet.ui.nav.Dest.Diag) {
            DiagScreen(DiagUiState(), {}, { error("Back must first return to requests") }, emptyFlow(),
                readSessionJournal = { listOf("Открыт сеанс", "DNS · замер ${++reads}") })
        }
        rule.runOnIdle { check(reads == 0) }
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Технический журнал").performClick()
        rule.onNodeWithTag("technical_search").performTextInput("dns")
        rule.onNodeWithText("DNS · замер 1").assertExists()
        rule.onNodeWithText("Открыт сеанс").assertDoesNotExist()
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Обновить журнал").performClick()
        rule.onNodeWithText("DNS · замер 2").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText(rule.activity.getString(app.lernet.R.string.diag_need_vpn)).assertIsDisplayed()
        rule.onNodeWithTag("technical_search").assertDoesNotExist()
        rule.onNodeWithTag("journal_search").assertDoesNotExist()
    }

    @Test fun anEmptyJournalKeepsOnlyActiveFiltersUntilTheUserResetsThem() {
        val source = androidx.compose.runtime.mutableStateOf(emptyList<LiveConn>())
        show(app.lernet.ui.nav.Dest.Diag) { DiagScreen(DiagUiState(rows = source.value), {}, {}, emptyFlow()) }
        val search = rule.onNodeWithTag("journal_search")
        val filter = rule.onNodeWithTag("journal_filter_direct")
        val reset = rule.onNodeWithTag("journal_restore_all")
        search.assertDoesNotExist()
        filter.assertDoesNotExist()
        reset.assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(app.lernet.R.string.diag_need_vpn)).assertIsDisplayed()
        shot("android-diag-empty")
        rule.runOnIdle { source.value = rows }
        filter.assertIsDisplayed().performTouchInput { click(center) }
        search.performTextInput("unseen.example")
        reset.assertIsDisplayed()
        rule.runOnIdle { source.value = emptyList() }
        search.assertIsDisplayed()
        filter.assertIsDisplayed()
        shot("android-diag-empty-filtered")
        reset.performTouchInput { click(center) }
        search.assertDoesNotExist()
        filter.assertDoesNotExist()
        rule.runOnIdle { source.value = rows }
        rule.onNodeWithText("youtube.com · правило «YouTube»", substring = true).assertIsDisplayed()
        filter.assertIsDisplayed()
    }

    @Test fun summaryKeepsItsOwnRowsEvenWhenTheJournalDropsThem() {
        val source = androidx.compose.runtime.mutableStateOf(rows)
        show(app.lernet.ui.nav.Dest.Diag) {
            DiagScreen(DiagUiState(rows = source.value), {}, {}, emptyFlow())
        }
        rule.onNodeWithTag("traffic_summary").performScrollTo().performClick()
        rule.runOnIdle { source.value = emptyList() }
        rule.onNodeWithTag("breakdown_DESTINATION").performClick()
        shot("android-summary-addresses", dialog = true)
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().performClick()
        shot("android-summary-drill", dialog = true)
        rule.onNodeWithTag("breakdown_back").performClick()
        rule.onNodeWithTag("breakdown_ROUTE").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_entry_0").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
    }

    @Test fun diagWithRows() {
        show(app.lernet.ui.nav.Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("journal_search").assertExistsCompat()
        shot("android-diag-rows")
    }

    @Test fun connectionTapeStopsAtTheSameAddressAndReturnsToTheJournal() {
        val deck = app.lernet.ui.controls.JournalTape()
        val latest = rows[1].copy(id = "later", createdAt = 1_700_000_010_000)
        val pending = latest.copy(id = "pending", createdAt = 1_700_000_009_000, downlink = 0, status = LiveConnStatus.OPEN)
        val previous = pending.copy(id = "first", createdAt = 1_700_000_008_000, status = LiveConnStatus.UNFINISHED)
        val source = androidx.compose.runtime.mutableStateOf(listOf(latest, pending, previous))
        var checked: String? = null
        show(app.lernet.ui.nav.Dest.Diag) {
            DiagScreen(DiagUiState(rows = source.value), {}, { error("Back should close tape") }, emptyFlow(),
                onCheckSite = { checked = it.id }, deck = deck)
        }
        fun press(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performTouchInput { click(center) }
        press("tape_open")
        rule.runOnIdle {
            check(deck.position?.item?.id == "first")
            source.value = emptyList()
        }
        press("tape_after")
        rule.onNodeWithText("Соединение открыто").assertIsDisplayed()
        press("tape_next")
        shot("android-tape-journal")
        press("site_check_open")
        rule.runOnIdle { check(checked == "later") }
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("journal_list").assertIsDisplayed()
    }

    @Test fun tapeDemoIsPlayableOnAnEmptyPhoneWithoutOpeningAnyService() {
        val deck = app.lernet.ui.controls.JournalTape()
        show(app.lernet.ui.nav.Dest.Diag) {
            DiagScreen(DiagUiState(), {}, {}, emptyFlow(), deck = deck, onCheckSite = { error("Demo must stay offline") })
        }
        rule.onNodeWithTag("tape_open").performTouchInput { click(center) }
        rule.onNodeWithTag("site_check_open").assertDoesNotExist()
        rule.onNodeWithTag("tape_seek").assertIsDisplayed()
        shot("android-tape-demo")
        rule.onNodeWithTag("tape_focus").performTouchInput { click(center) }
        rule.runOnIdle { check(deck.position?.item?.id == "demo-29") }
        shot("android-tape-focus")
        rule.onNodeWithTag("tape_after").performScrollTo().performTouchInput { click(center) }
        rule.runOnIdle { check(deck.position?.item?.id == "demo-34") }
        shot("android-tape-reply")
        rule.onNodeWithTag("tape_seek").performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(2f, center.y)) }
        rule.runOnIdle { check(deck.position?.index == 0) }
        rule.onNodeWithTag("tape_close").performClick()
        rule.onNodeWithTag("journal_list").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h570dp-xhdpi")
    fun largePrintOnAShortScreenStillAllowsScrubbingAndReturning() {
        show(app.lernet.ui.nav.Dest.Diag, 150) { DiagScreen(DiagUiState(), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("tape_open").performScrollTo().performClick()
        rule.onNodeWithTag("tape_seek").assertIsDisplayed()
        shot("android-tape-short")
        rule.onNodeWithTag("tape_focus").performScrollTo().performClick()
        rule.onNodeWithTag("tape_after").performScrollTo().assertIsDisplayed().performClick()
        shot("android-tape-short-lower")
        rule.onNodeWithTag("tape_close").assertIsDisplayed().performClick()
        rule.onNodeWithTag("journal_list").assertExists()
    }

    @Test fun diagFilteredDirect() {
        show(app.lernet.ui.nav.Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("journal_filter_direct").performClick()
        shot("android-diag-filter-direct")
    }

    @Test fun diagDetailsSheet() {
        show(app.lernet.ui.nav.Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithText("youtube.com · правило «YouTube»", substring = true).performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        shot("android-diag-details", dialog = true)
    }

    @Test fun importPreviewKeepsDuplicatesUntilExplicitRemovalAndSupportsUndo() {
        val line = "vless://11111111-1111-4111-8111-111111111111@demo.example:443#First"
        val value = line + "\n" + line + "\n" + line.replace("First", "Second")
        val text = androidx.compose.runtime.mutableStateOf(value)
        show(app.lernet.ui.nav.Dest.Import) {
            val current = text.value
            ImportScreen(ImportUiState(input = current, guess = app.lernet.config.parse.ImportHint.detect(current),
                inspection = app.lernet.config.parse.ImportInspection.read(current)), {
                if (it is app.lernet.ui.importcfg.ImportIntent.SetInput) text.value = it.value
            }, {}, emptyFlow(), {})
        }
        rule.onNodeWithTag("import_unique").performScrollTo().assertIsDisplayed()
        shot("android-import-check")
        rule.onNodeWithTag("import_unique").performClick()
        rule.runOnIdle { check(text.value.lines().size == 2) }
        rule.onNodeWithTag("import_undo_unique").performScrollTo().performClick()
        rule.runOnIdle { check(text.value == value) }
    }

    @Test fun readingASubscriptionDoesNotRefreshItOrRevealItsUrl() {
        var refresh = ""
        val url = "https://source.example/sub/private-token?key=private-token"
        val entry = app.lernet.config.subscription.SubscriptionEntry(url, intervalHours = 24, lastSuccessMs = 1_798_500_000_000L,
            lastAttemptMs = 1_798_600_000_000L, failedSinceSuccess = true)
        show(app.lernet.ui.nav.Dest.Home) {
            app.lernet.ui.controls.SubscriptionDetails("Работа", url, 8, { entry }, { refresh = it }, {})
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Последняя попытка не удалась").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("private-token", substring = true).assertDoesNotExist()
        rule.runOnIdle { check(refresh.isEmpty()) }
        shot("android-subscription-details", dialog = true)
        rule.onNodeWithTag("subscription_refresh").performClick()
        rule.runOnIdle { check(refresh == url) }
    }

    @Test fun importEmpty() {
        show(app.lernet.ui.nav.Dest.Import) { ImportScreen(ImportUiState(), {}, {}, emptyFlow(), {}) }
        rule.onNodeWithTag("import_from_qr").assertExistsCompat()
        shot("android-import")
    }

    @Test fun firstFileCanBeReviewedBeforeImport() {
        var accepted: String? = null
        val sample = """{"outbounds":[]}"""
        show(app.lernet.ui.nav.Dest.Home) {
            app.lernet.ui.controls.FirstProfilePanel({ accepted = it }, {}, {}) { receive ->
                app.lernet.ui.controls.EmptyCassetteSlot({ receive(sample) })
            }
        }
        rule.onNodeWithTag("first_review").assertIsNotEnabled()
        rule.onNodeWithText("Выбрать файл").performClick()
        rule.onNodeWithTag("first_review").assertIsEnabled()
        rule.runOnIdle { check(accepted == null) }
        rule.onNodeWithTag("first_review").performClick()
        rule.runOnIdle { check(accepted == sample) }
    }

    @Test fun reachableServerDoesNotMarkTunnelHealthy() {
        val readings = app.lernet.ui.controls.pathReadings(false, 24L, app.lernet.engine.policy.TunnelReachability.NO_REPLY)
        check(readings.single { it.label == "Сервер VPN" }.value == "Ответ за 24 мс")
        check(readings.single { it.label == "Трафик через VPN" }.value == "Нет ответа")
    }

    @Test fun configEditor() {
        val out = app.lernet.config.model.NormalizedOutbound("proxy", "proxy", "vless",
            """{"type":"vless","tag":"proxy","server":"nl.example.net","server_port":443,"tls":{"enabled":true,"server_name":"www.microsoft.com"}}""")
        val preview = app.lernet.engine.compile.ConfigTruth.preview(out,
            app.lernet.routing.CompiledRoute(emptyList(), app.lernet.routing.RouteAction.PROXY, emptyList()),
            app.lernet.engine.RunMode.FULL_VPN, "warn",
            """{"servers":[{"type":"tls","tag":"Основной","server":"192.0.2.53","server_port":853}]}""",
            app.lernet.config.model.DnsPolicy.PROFILE)
        show(app.lernet.ui.nav.Dest.Config) {
                ConfigEditorScreen(
                    ConfigEditorUiState(loading = false, fields = preview.fields, engineJson = preview.engineJson, profileName = "Нидерланды", server = "nl.example.net", port = "443",
                        dnsPolicy = app.lernet.config.model.DnsPolicy.PROFILE,
                        dnsServers = listOf(app.lernet.engine.compile.DnsServerDraft(0, "tls", "Основной", "192.0.2.53", "", "853"),
                            app.lernet.engine.compile.DnsServerDraft(1, "udp", "Резервный", "192.0.2.54", "")),
                        sni = "www.microsoft.com", hasTransport = true, transportType = "xhttp", mode = "auto",
                        hasTls = true, fingerprint = "chrome"),
                    {}, {}, {}, MutableSharedFlow(),
                )
        }
        shot("android-config-editor")
        rule.onNodeWithText(rule.activity.getString(app.lernet.R.string.cfg_save)).assertDoesNotExist()
        app.lernet.ui.controls.ProfileProperty.entries.filter { it != app.lernet.ui.controls.ProfileProperty.DETAILS }.forEach { page ->
            rule.onNodeWithTag("profile_open_" + page.screenId).performScrollTo().performClick()
            if (page.screenId == "config-preview") {
                rule.onNodeWithTag("effective_SERVER").performScrollTo().performClick()
            }
            shot("android-editor-" + page.screenId)
            rule.onNodeWithContentDescription(rule.activity.getString(app.lernet.R.string.back)).performClick()
        }
    }

    private fun rule(id: String, title: String, suffix: String, action: String, sort: Int) = app.lernet.config.repo.RuleNodeRecord(
        id = id, profileId = "work", parentId = null, enabled = true, sortIndex = sort, action = action, apps = emptyList(),
        domains = emptyList(), domainSuffixes = listOf(suffix), ipCidrs = emptyList(), geoip = emptyList(), title = title,
    )

    // The same two rules as the Windows picture win-rules (folder «Работа»).
    private val rulesState = app.lernet.ui.routes.RouteEditorUiState(
        ownerId = "work", profileName = "Работа", loading = false,
        nodes = listOf(rule("r1", "Рабочие сайты", "corp.example", "proxy", 0), rule("r2", "Банки напрямую", "bank.example", "direct", 1)),
    )

    @Test fun rulesList() {
        show(app.lernet.ui.nav.Dest.Routes) { app.lernet.ui.routes.RouteEditorScreen(rulesState, {}, {}) }
        rule.onNodeWithTag("branch-list-open").performClick()
        shot("android-rules-list")
    }

    @Test fun rulesSchema() {
        show(app.lernet.ui.nav.Dest.Routes) { app.lernet.ui.routes.RouteEditorScreen(rulesState, {}, {}) }
        rule.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        shot("android-rules-schema")
    }

    @Test fun testSeriesKeepsDraftAndShowsOnlyChangedPaths() {
        val memory = app.lernet.ui.controls.PcbProbeMemory()
        val visible = androidx.compose.runtime.mutableStateOf(true)
        var blocking = false
        val scope = app.lernet.routing.policy.PolicyScope.Device
        var clicked: app.lernet.routing.policy.PolicyRoutePreview? = null
        show(app.lernet.ui.nav.Dest.Routes) {
            if (visible.value) app.lernet.ui.controls.PcbPacketDialog(emptyList(), {
                val nodes = listOf(
                    app.lernet.routing.RuleNode(id = "special", parentId = null, enabled = true, sortIndex = 0,
                        action = if (blocking) app.lernet.routing.RouteAction.BLOCK else app.lernet.routing.RouteAction.PROXY,
                        match = app.lernet.routing.RuleMatch(domains = listOf("chat.example"))),
                    app.lernet.routing.RuleNode(id = "rest", parentId = null, enabled = true, sortIndex = 1,
                        action = app.lernet.routing.RouteAction.DIRECT, match = app.lernet.routing.RuleMatch()),
                )
                app.lernet.routing.policy.BoardPacketPreview.vpn(nodes, scope, app.lernet.routing.RoutePlatform.ANDROID)
            }, { clicked = it; visible.value = false }, { visible.value = false }, memory)
        }
        fun run() {
            rule.onNodeWithTag("pcb-probe-run").assertIsEnabled().performClick()
            rule.waitUntil(8000) { rule.onAllNodesWithTag("pcb-series-summary").fetchSemanticsNodes().isNotEmpty() }
        }
        val entry = rule.onNodeWithTag("pcb-probe-destination")
        entry.performTextReplacement("docs.example\nchat.example:70000")
        rule.onNodeWithTag("pcb-probe-run").assertIsNotEnabled()
        entry.performTextReplacement("docs.example\nchat.example:443")
        run()
        rule.onNodeWithText("Адресов в тесте · 2").assertIsDisplayed()
        rule.onNodeWithTag("pcb-series-new").assertDoesNotExist()
        shot("android-series-first", dialog = true)
        rule.onNodeWithTag("pcb-series-row-0").performClick()
        rule.runOnIdle {
            check(clicked?.target?.target == app.lernet.routing.policy.PolicyTarget.Direct)
            blocking = true
            visible.value = true
        }
        rule.onNodeWithTag("pcb-probe-destination").performTextReplacement("docs.example\nchat.example:443\nfirst.example")
        run()
        rule.onNodeWithText("Изменений · 1 из 2").assertIsDisplayed()
        rule.onNodeWithText("Впервые в тесте · 1").assertIsDisplayed()
        shot("android-series-change", dialog = true)
        rule.onNodeWithTag("pcb-series-filter").performClick()
        rule.onNodeWithTag("pcb-series-row-0").assertDoesNotExist()
        rule.onNodeWithTag("pcb-series-row-2").assertDoesNotExist()
        rule.onNodeWithTag("pcb-series-row-1").performClick()
        rule.runOnIdle { check(clicked?.target?.target == app.lernet.routing.policy.PolicyTarget.Block) }
    }

    @Test fun switchingToDrumsCanBeCancelledAndAFullAddressCanBePasted() {
        val host = androidx.compose.runtime.mutableStateOf("resolver.example")
        show(app.lernet.ui.nav.Dest.Config) {
            app.lernet.ui.controls.NetworkHostField("Сервер", host.value, { host.value = it })
        }
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("host_dial_set").assertIsNotEnabled()
        rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("192.0.2.77")
        rule.onNodeWithTag("host_dial_set").assertIsEnabled()
        shot("android-address-draft", dialog = true)
        rule.onNodeWithTag("host_dial_cancel").performClick()
        rule.runOnIdle { check(host.value == "resolver.example") }
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("192.0.2.77")
        rule.onNodeWithTag("host_dial_set").performClick()
        rule.runOnIdle { check(host.value == "192.0.2.77") }
        rule.onNodeWithTag("host_text").performClick()
        rule.onNodeWithTag("host_address").performTextReplacement("example.test:443")
        rule.onNodeWithText("Порт задаётся в отдельном поле").assertIsDisplayed()
    }

    @Test fun dnsSelectionDoesNotModifyExplicitPortsWithoutAsking() {
        val rows = androidx.compose.runtime.mutableStateOf(listOf(
            app.lernet.engine.compile.DnsServerDraft(0, "tls", "Первый", "dns.example", "", "5353"),
            app.lernet.engine.compile.DnsServerDraft(1, "udp", "Второй", "other.example", "")))
        show(app.lernet.ui.nav.Dest.Config) {
            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                app.lernet.ui.controls.DnsServersEditor(rows.value) { rows.value = it }
            }
        }
        rule.onNodeWithTag("dns_primary_1").performScrollTo().performClick()
        rule.runOnIdle {
            check(app.lernet.engine.compile.DnsDraft.primary(rows.value)?.index == 1)
            check(rows.value.first().port == "5353")
        }
        rule.onNodeWithTag("dns_inherit_0").performScrollTo().performClick()
        rule.runOnIdle { check(rows.value.first().port.isEmpty()) }
        shot("android-dns-primary")
    }

    @Test fun simplePropertyEntryDoesNotRequireJsonAndPreservesUnknownData() {
        val draft = androidx.compose.runtime.mutableStateOf("""{"keep":{"nested":true}}""")
        show(app.lernet.ui.nav.Dest.Config) {
            app.lernet.ui.controls.ProfileExtensionsEditor(draft.value) { draft.value = it }
        }
        rule.onNodeWithTag("extension_add").performClick()
        val key = rule.onNodeWithTag("extension_name")
        key.performTextReplacement("dns")
        rule.onNodeWithTag("extension_apply").assertIsNotEnabled()
        key.performTextReplacement("note")
        rule.onNodeWithTag("extension_value").performTextReplacement("Выход для работы")
        shot("android-extension-add", dialog = true)
        rule.onNodeWithTag("extension_apply").performClick()
        rule.runOnIdle {
            check(draft.value.contains("Выход для работы"))
            check(draft.value.contains("\"nested\":true"))
        }
        rule.onNodeWithTag("extensions_mode").performClick()
        rule.onNodeWithTag("profile_extensions_json").assertExists()
        rule.onNodeWithTag("extensions_mode").performClick()
        rule.onNodeWithTag("extension_row_1").performClick()
        rule.onNodeWithTag("extension_remove").performScrollTo().performClick()
        rule.onNodeWithTag("extension_remove_yes").performClick()
        rule.runOnIdle { check(draft.value == """{"keep":{"nested":true}}""") }
    }

    @Test fun comparisonHandlesNoResultsSwapAndSameParameters() {
        fun slot(id: String, name: String, host: String) = app.lernet.ui.controls.ComparisonSlot(id, name, "Работа", "VLESS") {
            val json = """{"server":"$host","server_port":443,"type":"vless","uuid":"private","tls":{"enabled":true}}"""
            app.lernet.config.model.ProfileFacts.of(app.lernet.config.model.NormalizedOutbound("id", "main", "vless", json),
                1, null, "TUNNEL", false, false, false)
        }
        val slots = listOf(slot("nl", "Нидерланды", "nl.example"), slot("de", "Германия", "de.example"),
            slot("de2", "Резерв", "nl.example"))
        var closed = false
        show(app.lernet.ui.nav.Dest.Home) { app.lernet.ui.controls.CompareProfiles("nl", slots) { closed = true } }
        rule.onNodeWithTag("compare_search").performTextReplacement("нет")
        rule.onNodeWithText("Сбросить поиск").performClick()
        rule.onNodeWithTag("compare_pick_de").performClick()
        rule.onNodeWithText("private", substring = true).assertDoesNotExist()
        rule.onNodeWithText("А    nl.example").assertIsDisplayed()
        shot("android-compare-profiles", dialog = true)
        rule.onNodeWithTag("compare_swap").performClick()
        rule.onNodeWithText("А    de.example").assertIsDisplayed()
        rule.onNodeWithTag("compare_toggle").performClick()
        rule.onNodeWithText("Протокол").assertExists()
        rule.onNodeWithTag("compare_toggle").performClick()
        rule.onNodeWithTag("compare_back").performClick()
        rule.onNodeWithTag("compare_pick_de2").performClick()
        rule.onNodeWithText("По видимым параметрам конфиги совпадают.").assertIsDisplayed()
        rule.onNodeWithTag("compare_close").performClick()
        rule.runOnIdle { check(closed) }
    }

    @Test fun drawer() {
        // The drawer has an endless animation; time is advanced by hand (as in HomeStatesScreenshotTest).
        rule.mainClock.autoAdvance = false
        val noop1: (String) -> Unit = {}
        val actions = DrawerActions(noop1, {}, noop1, {}, {}, noop1, noop1, noop1, noop1, noop1, noop1, noop1, { _, _ -> }, {},
            { _, _, _ -> }, { _, _ -> }, noop1, { _, _ -> }, { _, _ -> }, { _, _ -> })
        rule.setContent {
            LerNetTheme {
                ModalDrawerSheet { ConfigDrawer(profiles, groups, "nl", emptyMap(), actions) }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        shot("android-drawer")
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsCompat() { assertExists() }
}
