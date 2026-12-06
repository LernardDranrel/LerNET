package app.lernet.ui.audit

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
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

    @Test fun settingsBasic() {
        show(app.lernet.ui.nav.Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        rule.onNodeWithTag("settings_open_vpn-apps").assertExistsCompat()
        shot("android-settings-basic")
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

    @Test fun diagWithRows() {
        show(app.lernet.ui.nav.Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("journal_search").assertExistsCompat()
        shot("android-diag-rows")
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
