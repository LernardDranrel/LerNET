package app.lernet.ui.audit

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.lernet.R
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.parse.ImportPlan
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.engine.RunMode
import app.lernet.engine.compile.ConfigTruth
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.compile.ProfileDns
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.ui.config.ConfigEditorScreen
import app.lernet.ui.config.ConfigEditorUiState
import app.lernet.ui.controls.EmptyCassetteSlot
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.PcbProbeSource
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.SubscriptionActions
import app.lernet.ui.controls.SubscriptionDetails
import app.lernet.ui.importcfg.ImportIntent
import app.lernet.ui.importcfg.ImportScreen
import app.lernet.ui.importcfg.ImportUiState
import app.lernet.ui.nav.Dest
import app.lernet.ui.routes.RouteEditorScreen
import app.lernet.ui.routes.RouteEditorUiState
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryEditorsUiTest : ScreenFixture() {
    @Test fun importPreviewKeepsDuplicatesUntilExplicitRemovalAndSupportsUndo() {
        val line = "vless://11111111-1111-4111-8111-111111111111@demo.example:443#First"
        val value = line + "\n" + line + "\n" + line.replace("First", "Second")
        val text = mutableStateOf(value)
        show(Dest.Import) {
            val current = text.value
            ImportScreen(ImportUiState(input = current, plan = ImportPlan.review(current)), {
                if (it is ImportIntent.SetInput) text.value = it.value
            }, {}, {})
        }
        rule.onNodeWithTag("import_unique").performScrollTo().assertIsDisplayed()
        shot("android-import-check")
        rule.onNodeWithTag("import_unique").performClick()
        rule.runOnIdle { check(text.value.lines().size == 2) }
        rule.onNodeWithTag("import_undo_unique").performScrollTo().performClick()
        rule.runOnIdle { check(text.value == value) }
    }

    @Test fun rapidTapsOnImportSubmitCannotRepeatASave() {
        val link = "trojan://demo@127.0.0.1:3101#Test"
        val state = mutableStateOf(ImportUiState(input = link, plan = ImportPlan.review(link)))
        var attempts = 0
        show(Dest.Import) {
            ImportScreen(state.value, {
                if (it is ImportIntent.Submit) {
                    attempts++
                    state.value = ImportUiState(input = link, plan = ImportPlan.review(link))
                }
            }, {}, {})
        }
        val submit = rule.onNodeWithTag("import_submit").performScrollTo().assertIsDisplayed()
        submit.performTouchInput {
            repeat(3) {
                down(center)
                advanceEventTime(40)
                up()
                advanceEventTime(140)
            }
        }
        rule.runOnIdle { check(attempts == 1) { "Rapid import attempts: $attempts" } }
        submit.performTouchInput {
            advanceEventTime(900)
            down(center)
            advanceEventTime(40)
            up()
        }
        rule.runOnIdle { check(attempts == 2) { "Explicit retry attempts: $attempts" } }
    }

    @Test fun readingASubscriptionDoesNotRefreshItOrRevealItsUrl() {
        var refresh = ""
        val url = "https://source.example/sub/private-token?key=private-token"
        val entry = SubscriptionEntry(
            url, intervalHours = 24, lastSuccessMs = 1_798_500_000_000L,
            lastAttemptMs = 1_798_600_000_000L, failedSinceSuccess = true
        )
        show(Dest.Home) {
            SubscriptionDetails(
                "Работа",
                url,
                8,
                SubscriptionActions(
                    read = { entry },
                    request = { refresh = it },
                    schedule = { _, hours -> entry.copy(localHours = hours) },
                ),
                close = {},
            )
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

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun subscriptionHistoryAndScheduleAtLargeSizeNeverFetchTheSource() {
        var requests = 0
        val changes = CopyOnWriteArrayList<Int?>()
        var entry = SubscriptionEntry(
            "https://source.example/s/PRIVATE", intervalHours = 6,
            lastSuccessMs = 1_798_500_000_000L, lastAttemptMs = 1_798_600_000_000L,
            history = listOf(
                RefreshReceipt(1_798_600_000_000L, waitingForIdle = true),
                RefreshReceipt(1_798_500_000_000L, changed = 2, skipped = 1, kept = true)
            )
        )
        show(Dest.Home, scale = 150) {
            SubscriptionDetails(
                "Работа",
                entry.url,
                8,
                SubscriptionActions(
                    read = { entry },
                    request = { requests++ },
                    schedule = { _, hours ->
                        changes.add(hours)
                        if (changes.size == 1) error("PRIVATE")
                        entry.copy(localHours = hours).also { entry = it }
                    },
                    waitForConnection = { _, enabled ->
                        entry.copy(waitForLerNet = enabled).also { entry = it }
                    },
                ),
                close = {},
            )
        }
        fun awaitText(value: String) = rule.waitUntil(8_000) {
            rule.onAllNodesWithText(value, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        fun press(key: String) = rule.onNodeWithTag(key).performScrollTo().performClick()
        awaitText("Обновление отложено")
        shot("android-subscription-held-150", dialog = true)
        press("subscription_history")
        rule.onNodeWithText("Изменено · 2", substring = true).performScrollTo()
        shot("android-subscription-receipts-150", dialog = true)
        press("subscription_schedule")
        rule.onNodeWithTag("subscription_wait_connection").performScrollTo()
        shot("android-subscription-path-choice-150", dialog = true)
        rule.onNode(
            hasTestTag("instrument_switch_plate") and hasAnyAncestor(hasTestTag("subscription_wait_connection")),
            useUnmergedTree = true,
        ).assertIsDisplayed().assertWidthIsEqualTo(62.dp).assertHeightIsEqualTo(29.dp)
        press("subscription_wait_connection")
        rule.waitUntil(8_000) { rule.onAllNodesWithTag("subscription_path_status").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("subscription_path_status").performScrollTo()
        shot("android-subscription-path-150", dialog = true)
        press("subscription_schedule")
        rule.onNodeWithTag("subscription_hours_0").performScrollTo()
        shot("android-subscription-choice-150", dialog = true)
        press("subscription_hours_0")
        awaitText("Не удалось сохранить расписание")
        press("subscription_schedule")
        press("subscription_hours_0")
        awaitText("Папка останется")
        rule.onNodeWithText("Только вручную").performScrollTo()
        shot("android-subscription-manual-150", dialog = true)
        rule.onNodeWithText("PRIVATE", substring = true).assertDoesNotExist()
        rule.runOnIdle { check(changes == listOf(0, 0) && requests == 0 && entry.waitForLerNet) }
    }

    @Test fun importEmpty() {
        show(Dest.Import) { ImportScreen(ImportUiState(), {}, {}, {}) }
        rule.onNodeWithTag("import_from_qr").assertExistsCompat()
        shot("android-import")
    }

    @Test fun firstFileCanBeReviewedBeforeImport() {
        var accepted: String? = null
        val sample = """{"outbounds":[]}"""
        show(Dest.Home) {
            FirstProfilePanel({ accepted = it }, {}, {}) { receive ->
                EmptyCassetteSlot({ receive(sample) })
            }
        }
        rule.onNodeWithTag("first_review").assertIsNotEnabled()
        rule.onNodeWithTag("tape_open").performScrollTo().performClick()
        rule.onNodeWithTag("tape_seek").assertIsDisplayed()
        shot("android-first-tape", true)
        rule.onNodeWithTag("tape_close").assertIsDisplayed().performClick()
        rule.onNodeWithText("Выбрать файл").performScrollTo().performClick()
        rule.onNodeWithTag("tape_open").assertDoesNotExist()
        rule.onNodeWithTag("first_review").assertIsEnabled()
        rule.runOnIdle { check(accepted == null) }
        rule.onNodeWithTag("first_review").performClick()
        rule.runOnIdle { check(accepted == sample) }
    }

    @Test fun configEditor() {
        val out = NormalizedOutbound(
            "proxy", "proxy", "vless",
            """{"type":"vless","tag":"proxy","server":"nl.example.net","server_port":443,""" +
                """"tls":{"enabled":true,"server_name":"www.microsoft.com"}}"""
        )
        val preview = ConfigTruth.preview(
            out, CompiledRoute(emptyList(), RouteAction.PROXY, emptyList()), RunMode.FULL_VPN, "warn",
            dns = ProfileDns(
                """{"servers":[{"type":"tls","tag":"Основной","server":"192.0.2.53","server_port":853}]}""",
                DnsPolicy.PROFILE,
            ),
        )
        show(Dest.Config) {
            ConfigEditorScreen(
                ConfigEditorUiState(
                    loading = false, fields = preview.fields, engineJson = preview.engineJson,
                    profileName = "Нидерланды", server = "nl.example.net", port = "443",
                    dnsPolicy = DnsPolicy.PROFILE,
                    dnsServers = listOf(
                        DnsServerDraft(0, "tls", "Основной", "192.0.2.53", "", "853"),
                        DnsServerDraft(1, "udp", "Резервный", "192.0.2.54", "")
                    ),
                    protocol = "vless", sni = "www.microsoft.com", hasTransport = true, transportType = "xhttp", mode = "auto",
                    hasTls = true, fingerprint = "chrome"
                ),
                {}, {}, {}, MutableSharedFlow(),
            )
        }
        shot("android-config-editor")
        rule.onNodeWithText(rule.activity.getString(R.string.cfg_save)).assertDoesNotExist()
        ProfileProperty.entries.filter { it != ProfileProperty.DETAILS }.forEach { page ->
            rule.onNodeWithTag("profile_open_" + page.screenId).performScrollTo().performClick()
            if (page.screenId == "config-preview") {
                rule.onNodeWithTag("effective_SERVER").performScrollTo().performClick()
            }
            shot("android-editor-" + page.screenId)
            if (page.screenId == "config-preview") {
                rule.onNodeWithTag("effective_DNS").performScrollTo().performClick()
                rule.onNodeWithText("В конфигурации · final=", substring = true).performScrollTo().assertIsDisplayed()
                shot("android-editor-effective-dns")
                rule.onNodeWithTag("effective_DNS").performClick()
                rule.onNodeWithTag("effective_ROUTE_PREFIX").performScrollTo().performClick()
                rule.onNodeWithText("Правило ядра").performScrollTo().assertIsDisplayed()
                shot("android-editor-effective-prefix")
            }
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.back)).performClick()
        }
    }

    private fun rule(id: String, title: String, suffix: String, action: String, sort: Int) = RuleNodeRecord(
        id = id, profileId = "work", parentId = null, enabled = true, sortIndex = sort, action = action, apps = emptyList(),
        domains = emptyList(), domainSuffixes = listOf(suffix), ipCidrs = emptyList(), geoip = emptyList(), title = title,
    )

    // The same two rules as the Windows picture win-rules (folder «Работа»).
    private val rulesState = RouteEditorUiState(
        ownerId = "work", profileName = "Работа", loading = false,
        nodes = listOf(rule("r1", "Рабочие сайты", "corp.example", "proxy", 0), rule("r2", "Банки напрямую", "bank.example", "direct", 1)),
    )

    @Test fun rulesList() {
        show(Dest.Routes) { RouteEditorScreen(rulesState, {}, {}) }
        rule.onNodeWithTag("branch-list-open").performClick()
        shot("android-rules-list")
    }

    @Test fun rulesSchema() {
        show(Dest.Routes) { RouteEditorScreen(rulesState, {}, {}) }
        rule.onNodeWithTag("expert-branch-map").assertIsDisplayed()
        shot("android-rules-schema")
    }

    @Test fun testSeriesKeepsDraftAndShowsOnlyChangedPaths() {
        val memory = PcbProbeMemory()
        val visible = mutableStateOf(true)
        var blocking = false
        val scope = PolicyScope.Device
        var clicked: PolicyRoutePreview? = null
        show(Dest.Routes) {
            if (visible.value) {
                PcbPacketDialog(
                    PcbProbeSource(emptyList()),
                    {
                        val nodes = listOf(
                            RuleNode(
                                id = "special", parentId = null, enabled = true, sortIndex = 0,
                                action = if (blocking) RouteAction.BLOCK else RouteAction.PROXY,
                                match = RuleMatch(domains = listOf("chat.example"))
                            ),
                            RuleNode(
                                id = "rest", parentId = null, enabled = true, sortIndex = 1,
                                action = RouteAction.DIRECT, match = RuleMatch()
                            ),
                        )
                        BoardPacketPreview.vpn(nodes, scope, RoutePlatform.ANDROID)
                    },
                    {
                        clicked = it
                        visible.value = false
                    },
                    { visible.value = false },
                    memory,
                )
            }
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
            check(clicked?.target?.target == PolicyTarget.Direct)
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
        rule.runOnIdle { check(clicked?.target?.target == PolicyTarget.Block) }
    }
}
