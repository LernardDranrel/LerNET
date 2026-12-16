package app.lernet.ui.expert

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import app.lernet.config.policy.PolicyTemplateChoice
import app.lernet.config.policy.PolicyWorkspace
import app.lernet.config.transfer.TransferBundle
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.policy.ExpertIntent
import app.lernet.engine.policy.ExpertPult
import app.lernet.engine.policy.ExpertRuntimeState
import app.lernet.engine.policy.ExpertSessionPhase
import app.lernet.engine.policy.TunIdentity
import app.lernet.review.expertActionFixture
import app.lernet.review.recordFrame
import app.lernet.routing.policy.NetworkPolicy
import app.lernet.routing.policy.PolicyDnsMode
import app.lernet.routing.policy.PolicyDnsSettings
import app.lernet.ui.controls.ExpertDnsDialog
import app.lernet.ui.controls.ExpertDnsState
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.home.HomeLibraryNavigation
import app.lernet.ui.home.HomeNavigation
import app.lernet.ui.home.HomeReadings
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.nav.LocalOpenInspector
import app.lernet.ui.nav.LocalWorkspaceStatus
import app.lernet.ui.nav.StripStatus
import app.lernet.ui.nav.StripTone
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.nav.stripStatus
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpertChromeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val bundle = TransferBundle(scope = "all", groups = emptyList(), profiles = emptyList(), rules = emptyList())

    @Test
    fun bottomMenuOffersTheThreePrimaryExpertSectionsInOrder() {
        assertThat(ExpertBottomSections.map { rule.activity.getString(it.label) })
            .containsExactly("Пульт", "Схема", "Диагностика").inOrder()
    }

    @Test
    @Config(qualifiers = "w320dp-h570dp-xhdpi")
    fun aDraftNamesBothTemplatesAndKeepsTheBoardReachableAtLargeType() {
        val office = "Работа в офисе и домашние устройства отдела разработки"
        val live = NetworkPolicy(revision = 8)
        val saved = live.copy(revision = 9)
        val template = ExpertUiState(
            runtime = ExpertRuntimeState(
                saved = saved, draft = saved.copy(revision = 10),
                appliedPolicy = live, appliedRevision = live.revision,
                phase = ExpertSessionPhase.RUNNING, desiredEnabled = true, tun = TunIdentity("tun"),
            ),
            inventory = bundle,
            templates = listOf(PolicyTemplateChoice("general", "Общий"), PolicyTemplateChoice("work", office)),
            appliedTemplateId = "general", selectedTemplateId = "work"
        )
        val commands = mutableListOf<ExpertIntent>()
        var section by mutableStateOf(ExpertSection.SCHEMA)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ExpertScreen(
                        template,
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(
                            onVpn = {},
                            selectedSection = section,
                            onSectionChange = { section = it },
                        ),
                        session = ExpertSessionActions(
                            onIntent = commands::add,
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                }
            }
        }
        rule.onNodeWithTag("branch-map-fit").assertIsDisplayed()
        rule.onNodeWithTag("expert_tab_simulation").assertIsDisplayed()
        rule.onNodeWithText("Черновик").assertIsDisplayed()
        capture("android-expert-board-draft-150.png")
        rule.onNodeWithTag("expert_schema_changes").performTouchInput { click(center) }
        rule.onNodeWithText("На плате · $office").assertIsDisplayed()
        rule.onNodeWithText("В туннеле действует другой шаблон «Общий».").assertIsDisplayed()
        capture("android-expert-board-versions-150.png", dialog = true)
        rule.onNodeWithTag("expert_schema_done").performClick()
        rule.onNodeWithTag("expert_tab_simulation").performClick()
        rule.runOnIdle {
            assertThat(section).isEqualTo(ExpertSection.SIMULATION)
            assertThat(commands).isEmpty()
        }
    }

    @Test
    fun aVersionOnlyClaimsApplicationWithMatchingRevisionAndTemplate() {
        val saved = NetworkPolicy(revision = 12)
        val live = ExpertRuntimeState(
            saved = saved, appliedPolicy = saved, appliedRevision = saved.revision, phase = ExpertSessionPhase.RUNNING
        )
        fun board(runtime: ExpertRuntimeState, id: String? = "general") = ExpertBoardVersion(
            ExpertUiState(runtime, bundle, appliedTemplateId = id)
        )
        assertThat(board(live).status).isEqualTo("В туннеле")
        val pending = board(live.copy(appliedRevision = 11))
        assertThat(pending.status).isEqualTo("Не применён")
        assertThat(pending.details).contains("предыдущая версия")
        assertThat(board(live, null).details).contains("нет подтверждения")
        assertThat(board(live, "absent").details).contains("нет подтверждения")
        assertThat(board(live.copy(appliedPolicy = null)).details).contains("нет подтверждения")
        assertThat(board(live.copy(phase = ExpertSessionPhase.STOPPING)).status).isEqualTo("Сохранён")
        assertThat(board(live.copy(draft = saved.copy(revision = 13))).details).contains("сохранённая версия")
        assertThat(board(live.copy(errors = listOf("Одна"), draftErrors = listOf("Одна"))).errorCount).isEqualTo(1)
    }

    @Test
    fun bottomMenuSwitchesSectionsAndFrameIsDrawn() {
        var section by mutableStateOf(ExpertSection.OVERVIEW)
        var settings = 0
        showRunningPolicy({ section }, { section = it }) { settings++ }
        rule.onNodeWithTag("expert_frame").assertExists()
        rule.onNodeWithTag("expert_bottom_menu").assertIsDisplayed()
        rule.onNodeWithTag("expert_tab_overview").assertIsSelected()
        rule.onNodeWithTag("session_elapsed").assertExists()
        rule.onNodeWithText("14 дн 06 ч").assertExists()
        capture("android-expert-v2-pult.png")
        rule.onNodeWithTag("expert_tab_schema").performClick()
        rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.SCHEMA) }
        rule.onNodeWithTag("expert_schema_version").assertIsDisplayed()
        rule.onNodeWithText("В туннеле").assertIsDisplayed()
        capture("android-expert-v2-schema.png")
        rule.onNodeWithTag("expert_tab_simulation").performClick()
        rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.SIMULATION) }
        capture("android-expert-v2-rules.png")
        rule.onNodeWithTag("expert_tab_overview").performClick()
        rule.onNodeWithTag("expert_tile_exits").performClick()
        rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.EXITS) }
        capture("android-expert-v2-configs.png")
        rule.onNodeWithTag("expert_tab_journal").performClick()
        rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.JOURNAL) }
        capture("android-expert-v2-events.png")
        checkJournalFilters()
        // Journal + ⚙ always in Expert top bar (same as VPN); settings are not ⋮-only.
        rule.onNodeWithTag("expert_settings").assertIsDisplayed()
        rule.onNodeWithTag("expert_settings").performClick()
        rule.runOnIdle { assertThat(settings).isEqualTo(1) }
        rule.onNodeWithTag("expert_more").performClick()
        rule.onNodeWithTag("expert_diag").assertIsDisplayed()
        rule.onNodeWithTag("expert_menu_safety").assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.SAFETY) }
        rule.onNodeWithTag("expert_dns_row").assertIsDisplayed()
        capture("android-expert-safety.png")
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.OVERVIEW) }
        rule.onNodeWithTag("expert_tab_overview").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w320dp-h570dp-xhdpi")
    fun expertTopBarOpensDiagAndSettings() {
        var settings = 0
        var diag = 0
        var inspection = 0
        rule.setContent {
            LerNetTheme {
                CompositionLocalProvider(LocalOpenInspector provides { inspection++ }) {
                    ExpertScreen(
                        ExpertUiState(
                            ExpertRuntimeState(
                                saved = NetworkPolicy(), phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
                                runningSinceEpochMs = System.currentTimeMillis(), tun = TunIdentity("tun"), appliedRevision = 0,
                            ),
                            bundle
                        ),
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(
                            onVpn = {},
                            onSettings = { settings++ },
                            onOpenDiag = { diag++ },
                        ),
                        session = ExpertSessionActions(
                            onIntent = {},
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                }
            }
        }
        rule.onNodeWithTag("expert_more").performClick()
        rule.onNodeWithText("Сведения о сеансе").assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(inspection).isEqualTo(1) }
        rule.onNodeWithTag("expert_more").performClick()
        rule.onNodeWithTag("expert_diag").performClick()
        rule.onNodeWithTag("expert_settings").performClick()
        rule.runOnIdle {
            assertThat(diag).isEqualTo(1)
            assertThat(settings).isEqualTo(1)
        }
    }

    @Test
    fun modeSelectorKeepsItsPositionBetweenVpnAndExpert() {
        var expert by mutableStateOf(false)
        rule.setContent {
            LerNetTheme {
                if (expert) {
                    ExpertScreen(
                        state = ExpertUiState(runtime = null, inventory = null),
                        snackbar = remember { SnackbarHostState() },
                        navigation = ExpertNavigation(onVpn = { expert = false }),
                        session = ExpertSessionActions(
                            onIntent = {},
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                } else {
                    HomeScreen(
                        state = HomeUiState(loading = false, engineAvailable = true),
                        onIntent = {},
                        navigation = HomeNavigation(
                            HomeLibraryNavigation({}),
                            onOpenSettings = {},
                            onOpenDiag = {},
                            onOpenExpert = { expert = true },
                        ),
                        readings = HomeReadings({}),
                    )
                }
            }
        }
        val vpnPosition = rule.onNodeWithTag("home_mode_switch").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithText("Эксперт", substring = false).performClick()
        val expertPosition = rule.onNodeWithTag("expert_mode_switch").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertThat(expertPosition).isEqualTo(vpnPosition)
        rule.onNodeWithText("VPN", substring = false).performClick()
        rule.onNodeWithTag("home_mode_switch").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h760dp-mdpi")
    fun narrowHeaderKeepsTheModeAndBothSideBanksSeparateAtLargeType() {
        var inspection = 0
        var settings = 0
        var expert by mutableStateOf(false)
        var font by mutableStateOf(100)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(font, true) {
                    CompositionLocalProvider(
                        LocalOpenInspector provides { inspection++ },
                        LocalWorkspaceStatus provides StripStatus("Трафик проходит", StripTone.OK),
                    ) {
                        Column(Modifier.fillMaxSize().instrumentDesk()) {
                            WorkspaceToolbar(expert, {}, null, { settings++ }, { expert = false }, { expert = true })
                            Spacer(Modifier.weight(1f))
                            ExpertBottomMenu(ExpertSection.OVERVIEW) {}
                        }
                    }
                }
            }
        }
        fun verifySeparateBanks(suffix: String) {
            val tags = listOf("workspace_library", suffix + "_mode_switch", "session_inspector", suffix + "_settings")
            val bounds = tags.map { rule.onNodeWithTag(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
            bounds.zipWithNext().forEach { (left, right) -> assertThat(left.right).isAtMost(right.left) }
            rule.onNodeWithText("VPN").assertIsDisplayed()
            rule.onNodeWithText("Эксперт").assertIsDisplayed()
        }
        verifySeparateBanks("home")
        rule.runOnIdle { font = 150 }
        verifySeparateBanks("home")
        rule.onNodeWithText("Эксперт").performTouchInput { click(center) }
        verifySeparateBanks("expert")
        val rail = rule.onNodeWithTag("expert_bottom_menu").fetchSemanticsNode().boundsInRoot
        val keys = listOf("overview", "schema", "journal").map {
            rule.onNodeWithTag("expert_tab_" + it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        keys.zipWithNext().forEach { (left, right) -> assertThat(left.right).isAtMost(right.left) }
        assertThat(keys.map { it.width }.max() - keys.map { it.width }.min()).isAtMost(1f)
        assertThat(keys.last().right).isAtMost(rail.right - 2f)
        rule.onNodeWithTag("session_inspector").performTouchInput { click(center) }
        rule.onNodeWithTag("expert_settings").performTouchInput { click(center) }
        assertThat(inspection).isEqualTo(1)
        assertThat(settings).isEqualTo(1)
        capture("android-header-320-type-150.png")
    }

    @Test
    @Config(qualifiers = "w320dp-h540dp-xhdpi")
    fun aLongDnsAddressAndTheErrorFitAtLargeScale() = verifyCompactDns("android-dns-320")

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun aShortWindowCanReadDnsImpactAndCorrectASaveFailure() = verifyCompactDns("android-dns-land")

    private fun verifyCompactDns(prefix: String) {
        val ip = "192.168.200.254"
        val error = "Не удалось записать изменения. Черновик остался на экране."
        val draft = PolicyDnsSettings(PolicyDnsMode.CUSTOM, ip)
        var failure by mutableStateOf<String?>(null)
        val saved = mutableListOf<PolicyDnsSettings>()
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    ExpertDnsDialog(
                        ExpertDnsState(
                            draft,
                            networkNote = "Выбрана текущая сеть",
                            platformNote = "Изменятся только прямые ветки.",
                            failure = failure,
                            reducedMotion = true,
                        ),
                        {},
                        {
                            saved += it
                            failure = error
                        },
                        {},
                    )
                }
            }
        }
        val server = rule.onNodeWithTag("expert_dns_path_target")
        server.performScrollTo().assertIsDisplayed().assertTextEquals(ip)
        capture("$prefix-address.png", dialog = true)
        val result = mutableListOf<TextLayoutResult>()
        server.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
        val address = result.single()
        Truth.assertWithMessage(
            "${address.size} lines=${address.lineCount} edge=${address.getLineRight(0)} " +
                "height=${address.multiParagraph.height}"
        ).that(address.hasVisualOverflow).isFalse()
        assertThat(result.single().getLineEnd(0, visibleEnd = true)).isEqualTo(ip.length)
        rule.onNodeWithText("Какие запросы изменятся").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Если выбранный сервер", substring = true).assertIsDisplayed()
        capture("$prefix-impact.png", dialog = true)
        rule.onNodeWithText("Изменятся только прямые ветки.").performScrollTo().assertIsDisplayed()
        server.performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("expert_dns_save").assertIsDisplayed().performTouchInput { click(center) }
        rule.waitForIdle()
        rule.onNodeWithText(error).assertIsDisplayed()
        assertThat(saved).containsExactly(draft)
        capture("$prefix-error.png", dialog = true)
        rule.onNodeWithTag("dns_ipv4_3").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("expert_dns_save").assertIsEnabled()
    }

    @Test
    fun expertDnsPastesAnAddressAndKeepsTheFormOpenOnFailedSave() {
        val original = PolicyDnsSettings(PolicyDnsMode.SYSTEM, "10.20.30.53")
        val policy = NetworkPolicy(dns = original)
        val submissions = mutableListOf<PolicyDnsSettings>()
        rule.setContent {
            LerNetTheme {
                ExpertScreen(
                    state = ExpertUiState(runtime = ExpertRuntimeState(saved = policy), inventory = bundle),
                    snackbar = remember { SnackbarHostState() },
                    navigation = ExpertNavigation(onVpn = {}),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                    edits = ExpertWorkspaceEdits(
                        onSaveDns = { before, next ->
                            assertThat(before).isEqualTo(original)
                            submissions += next
                            "Не удалось сохранить черновик"
                        },
                    ),
                )
            }
        }
        rule.onNodeWithTag("expert_pult_dns").performScrollTo().performClick()
        rule.onNodeWithTag("expert_dns_path_target").assertTextEquals("DNS сети")
        val panel = rule.onNodeWithTag("expert_dns_panel")
        val height = panel.fetchSemanticsNode().boundsInRoot.height
        rule.onNodeWithText("Свой сервер").performClick().assertIsSelected()
        assertThat(panel.fetchSemanticsNode().boundsInRoot.height).isWithin(6f).of(height)
        capture("android-dns-form.png", dialog = true)

        rule.onNodeWithTag("dns_ipv4_0").performClick().performTextInput("224.21.30.54")
        rule.onNodeWithTag("dns_ipv4_hint").assertTextEquals("Первая часть должна быть от 1 до 223.")
        rule.onNodeWithTag("expert_dns_save").assertIsNotEnabled()
        rule.runOnIdle { assertThat(submissions).isEmpty() }
        capture("android-dns-invalid.png", dialog = true)

        rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("172")
        rule.onNodeWithTag("expert_dns_path_target").assertTextEquals("172.21.30.54")
        rule.onNodeWithTag("expert_dns_save").assertIsEnabled().performClick()
        rule.onNodeWithText("Не удалось сохранить черновик").assertIsDisplayed()
        rule.onNodeWithTag("expert_dns_save").assertIsEnabled()
        rule.runOnIdle {
            assertThat(submissions).containsExactly(PolicyDnsSettings(PolicyDnsMode.CUSTOM, "172.21.30.54"))
        }
    }

    @Test
    fun frameLightingLetsTheFirstTapThroughAtBothMotionSettings() {
        rule.mainClock.autoAdvance = false
        var reduced by mutableStateOf(false)
        var section by mutableStateOf(ExpertSection.OVERVIEW)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(100, reduced) {
                    ExpertScreen(
                        ExpertUiState(runtime = ExpertRuntimeState(saved = NetworkPolicy()), inventory = bundle),
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(
                            onVpn = {},
                            selectedSection = section,
                            onSectionChange = { section = it },
                            frameAnimateIn = true,
                        ),
                        session = ExpertSessionActions(
                            onIntent = {},
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                }
            }
        }
        for (reduce in listOf(false, true)) {
            rule.runOnIdle {
                reduced = reduce
                section = ExpertSection.OVERVIEW
            }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("expert_splash").assertDoesNotExist()
            rule.onNodeWithTag("expert_tab_overview").assertIsSelected()
            capture(if (reduce) "android-expert-reduced-frame.png" else "android-expert-live-frame.png")
            rule.onNodeWithTag("expert_tab_schema").assertIsDisplayed().performTouchInput { click(center) }
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle { assertThat(section).isEqualTo(ExpertSection.SCHEMA) }
        }
    }

    @Test fun theSecondaryStripKeepsANetworkPauseSeparateFromAFaultOrAnApply() {
        val saved = NetworkPolicy()
        val on = ExpertRuntimeState(
            saved = saved, phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
            appliedPolicy = saved, appliedRevision = saved.revision, tun = TunIdentity("fixture")
        )
        var state by mutableStateOf(on)
        rule.setContent {
            LerNetTheme {
                val strip = stripStatus(ConnectionSnapshot.idle(), null, state)
                Text("${strip.tone} · ${strip.text}")
            }
        }
        fun check(runtime: ExpertRuntimeState, label: String) {
            rule.runOnIdle { state = runtime }
            rule.onNodeWithText(label).assertIsDisplayed()
        }
        check(on.copy(networkReason = "lost", networkRecovering = true), "WAIT · Своя схема · ждём сеть")
        check(on.copy(applying = true), "WAIT · Своя схема · применяем изменения")
        check(on.copy(networkReason = "unconfirmed"), "BAD · Своя схема · есть сбой")
    }

    @Test
    fun atlasSessionStates() {
        val saved = NetworkPolicy()
        val on = ExpertRuntimeState(
            saved = saved, phase = ExpertSessionPhase.RUNNING, desiredEnabled = true,
            appliedPolicy = saved, appliedRevision = saved.revision, tun = TunIdentity("fixture")
        )
        val cases = mapOf(
            "ready" to on,
            "starting" to on.copy(phase = ExpertSessionPhase.STARTING),
            "checking" to on.copy(appliedRevision = null),
            "timeout" to on.copy(networkReason = "Проверка пути не получила ответа"),
            "applying" to on.copy(applying = true),
            "offline" to on.copy(networkReason = "Исходная сеть недоступна", networkRecovering = true),
            "stopping" to on.copy(phase = ExpertSessionPhase.STOPPING, desiredEnabled = false),
            "stopFailed" to on.copy(
                phase = ExpertSessionPhase.FAILED, desiredEnabled = false,
                networkReason = "Остановка туннеля не подтверждена"
            ),
        )
        var state by mutableStateOf(on)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(100, true) {
                    ExpertScreen(
                        ExpertUiState(runtime = state, inventory = bundle),
                        remember { SnackbarHostState() },
                        navigation = ExpertNavigation(onVpn = {}, selectedSection = ExpertSection.OVERVIEW),
                        session = ExpertSessionActions(
                            onIntent = {},
                            onStart = {},
                            onExport = {},
                            onAndroidSettings = {},
                            permissionDenied = false,
                        ),
                    )
                }
            }
        }
        for ((key, runtime) in cases) {
            rule.runOnIdle { state = runtime }
            val status = ExpertPult.status(runtime)
            val headline = if (key == "stopFailed") {
                "Остановка туннеля не подтверждена"
            } else if (key == "offline") {
                "Туннель включён · ждём сеть"
            } else {
                ExpertPult.headline(status)
            }
            rule.onAllNodesWithText(headline)[0].assertIsDisplayed()
            capture("android-expert-visual-$key.png")
        }
    }

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/$name")
        file.parentFile?.mkdirs()
        rule.waitForIdle()
        rule.runOnUiThread {
            val view = if (dialog) {
                requireNotNull(ShadowDialog.getLatestDialog()?.window).decorView
            } else {
                rule.activity.window.decorView
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun checkJournalFilters() {
        rule.onNodeWithTag("expert_events_actions").performClick()
        rule.onNodeWithText("14.12.2026 · 14:08:03").assertIsDisplayed()
        val latest = rule.onNodeWithTag("expert_action_19").fetchSemanticsNode().boundsInRoot
        val older = rule.onNodeWithTag("expert_action_18").fetchSemanticsNode().boundsInRoot
        assertThat(latest.top).isLessThan(older.top)
        capture("android-expert-actions.png")
        rule.onNodeWithTag("expert_actions_journal").performScrollToIndex(9)
        rule.onNodeWithTag("expert_actions_top").assertIsDisplayed().performClick()
        rule.onNodeWithTag("expert_actions_important").performClick()
        rule.onNodeWithTag("expert_action_19").assertDoesNotExist()
        rule.onNodeWithTag("expert_action_18").assertIsDisplayed()
        rule.onNodeWithTag("expert_action_17").assertIsDisplayed()
        rule.onNodeWithTag("expert_actions_search").performTextReplacement("РЕЗЕРВ")
        rule.onNodeWithTag("expert_action_17").assertDoesNotExist()
        rule.onNodeWithTag("expert_action_18").assertIsDisplayed()
        capture("android-expert-actions-filter.png")
        rule.onNodeWithTag("expert_actions_search").performTextReplacement("14:08:03")
        rule.onNodeWithText("Совпадений нет").assertIsDisplayed()
        rule.onNodeWithTag("empty_action").performScrollTo().performClick()
        rule.onNodeWithTag("expert_action_19").assertIsDisplayed()
        rule.onNodeWithTag("expert_events_connections").performClick()
    }

    private fun showRunningPolicy(current: () -> ExpertSection, select: (ExpertSection) -> Unit, settings: () -> Unit) {
        val policy = NetworkPolicy()
        val decisions = expertActionFixture()
        rule.setContent {
            LerNetTheme {
                ExpertScreen(
                    ExpertUiState(
                        runtime = ExpertRuntimeState(
                            saved = policy,
                            appliedPolicy = policy,
                            appliedRevision = policy.revision,
                            phase = ExpertSessionPhase.RUNNING,
                            desiredEnabled = true,
                            runningSinceEpochMs = System.currentTimeMillis() - ((14 * 24 + 6) * 60 + 5) * 60_000L,
                            tun = TunIdentity("tun"),
                            reasons = decisions,
                        ),
                        inventory = bundle,
                        appliedTemplateId = PolicyWorkspace.DEFAULT_TEMPLATE_ID,
                    ),
                    remember { SnackbarHostState() },
                    navigation = ExpertNavigation(
                        onVpn = {},
                        selectedSection = current(),
                        onSectionChange = select,
                        onSettings = settings,
                    ),
                    session = ExpertSessionActions(
                        onIntent = {},
                        onStart = {},
                        onExport = {},
                        onAndroidSettings = {},
                        permissionDenied = false,
                    ),
                )
            }
        }
    }
}
