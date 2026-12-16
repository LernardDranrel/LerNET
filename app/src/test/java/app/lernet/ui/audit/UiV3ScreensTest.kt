package app.lernet.ui.audit

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.lernet.LibraryIssue
import app.lernet.LibraryRead
import app.lernet.R
import app.lernet.config.model.DnsPolicy
import app.lernet.config.model.Group
import app.lernet.config.model.NormalizedOutbound
import app.lernet.config.model.Profile
import app.lernet.config.model.ProfileExtensions
import app.lernet.config.model.ProfileFacts
import app.lernet.config.model.ProfileSource
import app.lernet.config.net.LocalProxyAccess
import app.lernet.config.parse.ImportPlan
import app.lernet.config.repo.LibrarySnapshot
import app.lernet.config.repo.RuleNodeRecord
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.update.ClientRelease
import app.lernet.config.update.ReleaseUpdates
import app.lernet.config.update.UpdateMonitor
import app.lernet.engine.ConnectionSnapshot
import app.lernet.engine.ConnectionState
import app.lernet.engine.RunMode
import app.lernet.engine.boost.BoostNetwork
import app.lernet.engine.compile.ConfigTruth
import app.lernet.engine.compile.DnsDraft
import app.lernet.engine.compile.DnsServerDraft
import app.lernet.engine.live.ChannelHealth
import app.lernet.engine.live.LiveConn
import app.lernet.engine.live.LiveConnStatus
import app.lernet.engine.live.LiveFeed
import app.lernet.engine.live.LiveRecorder
import app.lernet.engine.live.LiveVia
import app.lernet.engine.pathOrigin
import app.lernet.engine.policy.HealthEndpoint
import app.lernet.engine.policy.SessionTrail
import app.lernet.engine.policy.TunnelReachability
import app.lernet.engine.policy.VpnStatus
import app.lernet.engine.site.SiteAddress
import app.lernet.engine.site.SiteCheck
import app.lernet.engine.site.SiteCheckSession
import app.lernet.engine.site.SiteContext
import app.lernet.engine.site.SiteExit
import app.lernet.engine.site.SiteObservation
import app.lernet.engine.site.SiteProbeIssue
import app.lernet.engine.site.SiteProbeOutcome
import app.lernet.engine.site.SiteProbeStage
import app.lernet.engine.site.SiteReading
import app.lernet.engine.site.SiteRoute
import app.lernet.engine.site.SiteTimings
import app.lernet.engine.site.TrafficEntry
import app.lernet.review.recordFrame
import app.lernet.routing.CompiledRoute
import app.lernet.routing.RouteAction
import app.lernet.routing.RoutePlatform
import app.lernet.routing.RuleMatch
import app.lernet.routing.RuleNode
import app.lernet.routing.policy.BoardPacketPreview
import app.lernet.routing.policy.PolicyRoutePreview
import app.lernet.routing.policy.PolicyScope
import app.lernet.routing.policy.PolicyTarget
import app.lernet.settings.SettingsStore
import app.lernet.ui.components.InstrumentMessages
import app.lernet.ui.config.ConfigEditorScreen
import app.lernet.ui.config.ConfigEditorUiState
import app.lernet.ui.controls.CompareProfiles
import app.lernet.ui.controls.ComparisonSlot
import app.lernet.ui.controls.DnsServersEditor
import app.lernet.ui.controls.EmptyCassetteSlot
import app.lernet.ui.controls.FirstProfilePanel
import app.lernet.ui.controls.HomeConsoleHeading
import app.lernet.ui.controls.HomeTracePanel
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.InstrumentNumberField
import app.lernet.ui.controls.JournalTape
import app.lernet.ui.controls.ModeChangeDialog
import app.lernet.ui.controls.NetworkHostField
import app.lernet.ui.controls.PcbPacketDialog
import app.lernet.ui.controls.PcbProbeMemory
import app.lernet.ui.controls.ProfileExtensionsEditor
import app.lernet.ui.controls.ProfileJsonPanel
import app.lernet.ui.controls.ProfileProperty
import app.lernet.ui.controls.ProxyCredentialsEditor
import app.lernet.ui.controls.RunningProxyPanel
import app.lernet.ui.controls.SessionHistoryDialog
import app.lernet.ui.controls.SettingPanel
import app.lernet.ui.controls.SiteCheckWorkspace
import app.lernet.ui.controls.SubscriptionDetails
import app.lernet.ui.controls.TraceSurface
import app.lernet.ui.controls.TrafficSummaryKey
import app.lernet.ui.controls.instrumentDesk
import app.lernet.ui.controls.pathReadings
import app.lernet.ui.controls.rememberTrafficSummary
import app.lernet.ui.controls.sessionMeterSlot
import app.lernet.ui.diag.AppFace
import app.lernet.ui.diag.DiagIntent
import app.lernet.ui.diag.DiagSample
import app.lernet.ui.diag.DiagScreen
import app.lernet.ui.diag.DiagUiState
import app.lernet.ui.diag.JournalOwner
import app.lernet.ui.diag.JournalOwners
import app.lernet.ui.diag.JournalPath
import app.lernet.ui.diag.JournalPing
import app.lernet.ui.diag.JournalPingStage
import app.lernet.ui.home.ConfigDrawer
import app.lernet.ui.home.DrawerActions
import app.lernet.ui.home.HomeScreen
import app.lernet.ui.home.HomeUiState
import app.lernet.ui.home.LibraryOpening
import app.lernet.ui.home.LibraryRecovery
import app.lernet.ui.home.RecoveryProgress
import app.lernet.ui.importcfg.ImportIntent
import app.lernet.ui.importcfg.ImportScreen
import app.lernet.ui.importcfg.ImportUiState
import app.lernet.ui.nav.Dest
import app.lernet.ui.nav.LocalWorkspaceStatus
import app.lernet.ui.nav.PendingCrashDialog
import app.lernet.ui.nav.SessionInspectorDrawer
import app.lernet.ui.nav.StripStatus
import app.lernet.ui.nav.StripTone
import app.lernet.ui.nav.VpnSectionBar
import app.lernet.ui.nav.WorkspaceFrame
import app.lernet.ui.nav.WorkspaceToolbar
import app.lernet.ui.nav.stripStatus
import app.lernet.ui.routes.RouteEditorScreen
import app.lernet.ui.routes.RouteEditorUiState
import app.lernet.ui.settings.AndroidUpdatePrompt
import app.lernet.ui.settings.AppsThroughVpnScreen
import app.lernet.ui.settings.DeviceApp
import app.lernet.ui.settings.SettingField
import app.lernet.ui.settings.SettingIssue
import app.lernet.ui.settings.SettingsIntent
import app.lernet.ui.settings.SettingsScreen
import app.lernet.ui.settings.SettingsUiState
import app.lernet.ui.settings.SettingsWriteNotice
import app.lernet.ui.settings.SettingsWriter
import app.lernet.ui.settings.SettingsWrites
import app.lernet.ui.settings.UpdatesRows
import app.lernet.ui.theme.LerNetTheme
import app.lernet.vpn.BootRestorePreference
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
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

    private fun show(
        dest: Dest,
        scale: Int = 100,
        session: (@Composable () -> StripStatus)? = null,
        secondary: () -> Boolean = { true },
        content: @Composable () -> Unit
    ) {
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(scale, false) {
                    SessionInspectorDrawer("Проверка пути", emptyList(), {}) {
                        CompositionLocalProvider(
                            LocalWorkspaceStatus provides
                                (session?.invoke() ?: StripStatus("Отключено", StripTone.OFF))
                        ) {
                            WorkspaceFrame(secondary(), true, header = {
                                WorkspaceToolbar(false, {}, null, {}, {}, {})
                            }, footer = { VpnSectionBar(dest, true) {} }) { content() }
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
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it !== activity && it.isShown && it.width > 0 && it.height > 0
                }
            } else {
                activity
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(file.name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-mdpi")
    fun openingIsDistinctFromFirstImportAndRetryDoesNotMountAnEmptyLibrary() {
        val issue = mutableStateOf<LibraryIssue?>(null)
        var retries = 0
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    LibraryOpening(issue.value, {
                        retries++
                        issue.value = null
                    })
                }
            }
        }
        rule.onNodeWithTag("first_review").assertDoesNotExist()
        rule.onNodeWithTag("library_retry").assertDoesNotExist()
        shot("android-library-opening-150")
        rule.runOnIdle { issue.value = LibraryIssue.CONFIGS }
        rule.onNodeWithText("Не удалось прочитать библиотеку").assertExists()
        shot("android-library-unavailable-150")
        rule.onNodeWithTag("library_retry").performTouchInput { click(center) }
        rule.onNodeWithText("Открываем библиотеку…").assertExists()
        rule.runOnIdle { check(retries == 1) }
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun openingWindowFloatsAboveTheLastMountedContentAtLargeSize() {
        val issue = mutableStateOf<LibraryIssue?>(LibraryIssue.PREFERENCES)
        val edits = mutableStateOf("Первая правка")
        var count = 0
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    val original = remember { ++count }
                    Text("$original · ${edits.value}")
                    issue.value?.let {
                        LibraryOpening(
                            it,
                            { issue.value = LibraryIssue.RETRYING }, overlay = true
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("Не удалось прочитать настройки").assertExists()
        shot("android-library-retry-land-150", dialog = true)
        rule.onNodeWithTag("library_retry").performTouchInput { click(center) }
        rule.onNodeWithTag("library_retry").assertDoesNotExist()
        rule.runOnIdle { issue.value = null }
        rule.onNodeWithText("1 · Первая правка").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h720dp-mdpi")
    fun openingACorruptFileAsksBeforeStartingTheDocumentPicker() {
        val activity = rule.activity
        val scope = CoroutineScope(SupervisorJob())
        val issue = LibraryIssue.DAMAGED
        val data = LibraryRead<LibrarySnapshot>(pending = false, failure = issue)
        val action = LibraryRecovery(scope, Mutex(), { data }) { error("no file") }
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, false) {
                    LibraryOpening(issue, {}, recovery = action)
                }
            }
        }
        val shadow = Shadows.shadowOf(activity)
        rule.onNodeWithTag("library_copy").performScrollTo().performClick()
        shot("android-library-copy-warning-125", dialog = true)
        rule.onNodeWithTag("library_copy_cancel").performClick()
        check(shadow.nextStartedActivityForResult == null)
        shot("android-library-corrupt-125")
        rule.onNodeWithTag("library_copy").performScrollTo().performClick()
        rule.onNodeWithTag("library_copy_confirm").performClick()
        val request = checkNotNull(shadow.nextStartedActivityForResult)
        check(request.intent.action == Intent.ACTION_CREATE_DOCUMENT)
        check(request.intent.type == "application/zip")
        rule.runOnIdle { shadow.receiveResult(request.intent, Activity.RESULT_CANCELED, Intent()) }
        rule.onNodeWithTag("library_copy").assertExists()
        check(action.progress.value == RecoveryProgress.IDLE)
        scope.coroutineContext[Job]?.cancel()
    }

    private val dossier = SiteObservation(
        "chosen", requireNotNull(SiteAddress.parse("paper.example")),
        SiteRoute.VPN, "Офис", "Рабочие адреса", 1712345000000L, 119L, 18L, false, port = 443, transport = "TCP"
    )
    private val previousSite = dossier.copy(id = "prior", startedAtMs = 1712344720000L, download = 29895L, port = 8443)
    private val otherSite = previousSite.copy(id = "other", address = requireNotNull(SiteAddress.parse("music.example")))

    private fun testConnection(revision: Long, size: Int) = object : SiteCheckSession {
        override val context = SiteContext(4, BoostNetwork("wifi", "Wi-Fi · Дома"), revision)
        override val primary = SiteExit("a", "Основная")
        override val reserves = (1..size).map { SiteExit("b$it", "Кассета $it", if (it == 11) "NL" else "DE") }
        override fun route(address: SiteAddress) = SiteRoute.VPN
        override fun current(exitId: String) = exitId == primary.id || reserves.any { it.id == exitId }
        override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
            error("Opening the drawer must not send a request")
        }
    }

    @Test fun siteHistoryRemainsReadableWhenLiveRowsAreEvicted() {
        val recent = mutableStateOf(listOf(dossier, previousSite))
        lateinit var device: SiteCheck
        show(Dest.SiteCheck) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, dossier) }
            SiteCheckWorkspace(dossier, recent.value, { null }, { null }, {}, retainedCheck = device)
        }
        rule.onNodeWithTag("site_history").performScrollTo().performClick()
        rule.onNodeWithTag("site_history_prior").assertIsDisplayed()
        rule.runOnIdle { recent.value = emptyList() }
        rule.onNodeWithTag("site_history_prior").assertIsDisplayed().performClick()
        rule.runOnIdle { check(device.state.value.observation == previousSite && device.state.value.measured == null) }
        rule.onNodeWithTag("site_history").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w350dp-h600dp-mdpi")
    fun aSiteReadingCanCatchUpWithoutSendingOrConfusingTwoConnectionsWithTheSameId() {
        val open = dossier.copy(open = true, download = 0)
        val recent = mutableStateOf(listOf(dossier.copy(startedAtMs = 77L)))
        lateinit var device: SiteCheck
        var opened = 0
        show(Dest.SiteCheck, 115) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, open) }
            SiteCheckWorkspace(
                open, recent.value, { null }, { error("Offline session opened") }, {},
                onOpenJournal = { opened++ }, retainedCheck = device
            )
        }
        rule.onNodeWithTag("site_refresh_observation").assertDoesNotExist()
        rule.runOnIdle { recent.value = listOf(dossier) }
        val refresh = rule.onNodeWithTag("site_refresh_observation")
        refresh.performScrollTo().assertIsDisplayed()
        shot("android-site-refresh-reading")
        refresh.performClick()
        rule.runOnIdle { check(device.state.value.observation == dossier && device.state.value.measured == null) }
        refresh.assertDoesNotExist()
        rule.onNodeWithTag("site_check_apply").performScrollTo().performClick()
        rule.onNode(hasText("Журнал") and hasAnyAncestor(isDialog())).performClick()
        rule.runOnIdle { check(opened == 1 && device.state.value.measured == null) }
    }

    @Test
    @Config(qualifiers = "w350dp-h580dp-mdpi")
    fun siteRecentKeepsTheAddressUnderTheFingerUntilDismissed() {
        val recent = mutableStateOf(listOf(dossier, previousSite, otherSite))
        val session = testConnection(1, 4)
        lateinit var device: SiteCheck
        var opened = 0
        show(Dest.SiteCheck, 115) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, dossier).also { it.useSession(session) } }
            SiteCheckWorkspace(
                dossier, recent.value, { session.context }, { session }, {},
                onOpenRules = { opened++ }, retainedCheck = device
            )
        }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
        tap("site_check_apply")
        rule.onNodeWithTag("site_recent_other").assertIsDisplayed()
        rule.runOnIdle { recent.value = listOf(dossier) }
        shot("android-site-frozen-recent", dialog = true)
        rule.onNodeWithTag("site_recent_other").assertIsDisplayed().performClick()
        rule.runOnIdle { check(device.state.value.observation == otherSite) }
        tap("site_fact_dns")
        rule.onNodeWithText("В записи указано имя music.example", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Закрыть").performClick()
        tap("site_fact_rule")
        shot("android-site-observed-policy", dialog = true)
        tap("site_open_rules")
        rule.runOnIdle { check(device.state.value.measured == null && opened == 1) }
    }

    @Test
    @Config(qualifiers = "w355dp-h590dp-mdpi")
    fun siteReserveFilterCannotOutliveTheDisplayedNetworkOrHideItsReplacement() {
        var active: SiteCheckSession = testConnection(1, 12)
        lateinit var device: SiteCheck
        show(Dest.SiteCheck, 120) {
            val scope = rememberCoroutineScope()
            device = remember { SiteCheck(scope, dossier).also { it.useSession(active) } }
            SiteCheckWorkspace(
                dossier, listOf(dossier), { active.context }, { active }, {},
                retainedCheck = device
            )
        }
        fun pick() = rule.onNodeWithTag("site_pick_reserve").performScrollTo().assertIsDisplayed().performClick()
        pick()
        rule.onNodeWithContentDescription("Найти кассету").performTextReplacement("nl")
        rule.onNodeWithTag("site_reserve_b11").assertIsDisplayed()
        rule.onNodeWithTag("site_reserve_b2").assertDoesNotExist()
        rule.runOnIdle {
            active = testConnection(2, 2)
            device.useSession(active)
        }
        rule.onNodeWithTag("site_reserve_b11").assertDoesNotExist()
        rule.onNodeWithText("Подключение изменилось", substring = true).assertIsDisplayed()
        shot("android-site-reserve-changed", dialog = true)
        rule.onNodeWithText("Закрыть").performClick()
        pick()
        rule.onNodeWithTag("site_reserve_b2").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { check(device.state.value.reserve?.id == "b2" && device.state.value.measured == null) }
    }

    @Test fun twoExitsKeepTheirOwnStagesAndOpeningHistoryNeverSendsAProbe() {
        val host = requireNotNull(SiteAddress.parse("news.example"))
        val chosen = SiteObservation(
            "start", host, SiteRoute.VPN, "Работа", "Новости", 1712345000000L, 119L, 0, false,
            port = 443, transport = "TCP"
        )
        val previous = chosen.copy(id = "prior", startedAtMs = 1712344720000L, download = 29895L, port = 8443)
        val blocked = previous.copy(id = "blocked", startedAtMs = 1712344610000L, download = 0, route = SiteRoute.BLOCK)
        val calls = mutableListOf<String>()
        val connection = object : SiteCheckSession {
            override val context = SiteContext(4, BoostNetwork("wifi", "Wi-Fi · Дома"), 2)
            override val primary = SiteExit("a", "Основная")
            override val reserves = listOf(SiteExit("b", "Резервная"), SiteExit("c", "Третья"))
            override fun route(address: SiteAddress) = SiteRoute.VPN
            override fun current(exitId: String) = true
            override suspend fun measure(exitId: String, address: SiteAddress, onStage: (SiteProbeStage) -> Unit): SiteReading {
                check(address == host)
                calls += exitId
                return if (exitId == "a") {
                    SiteReading(
                        SiteProbeOutcome.ERROR, 73L, reached = SiteProbeStage.CONNECT,
                        timings = SiteTimings(12L, null, null), issue = SiteProbeIssue.CERTIFICATE
                    )
                } else {
                    SiteReading(SiteProbeOutcome.REPLY, 97L, 204, timings = SiteTimings(13L, 58L, 26L))
                }
            }
        }
        show(Dest.SiteCheck) {
            val scope = rememberCoroutineScope()
            val check = remember { SiteCheck(scope, chosen) { 1712345011000L }.also { it.useSession(connection) } }
            SiteCheckWorkspace(
                chosen, listOf(chosen, previous, blocked), { connection.context }, { connection },
                {}, retainedCheck = check
            )
        }
        rule.onNodeWithTag("site_measure").performClick()
        rule.onNodeWithText("Через резерв есть ответ").assertExists()
        check(rule.onAllNodesWithText("Не прошла проверка сертификата TLS", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("site_socket_a").performScrollTo()
        shot("android-site-cert")
        rule.onNodeWithTag("site_socket_b").performScrollTo().performClick()
        rule.onNodeWithTag("site_timing_strip").performScrollTo()
        rule.onNodeWithText("58 мс").assertIsDisplayed()
        shot("android-site-phases")
        rule.onNodeWithTag("site_history").performScrollTo().performClick()
        shot("android-site-history", dialog = true)
        rule.onNodeWithTag("site_history_blocked").performClick()
        rule.onNodeWithTag("site_measure").assertDoesNotExist()
        check(rule.onAllNodesWithText("Путь заблокирован").fetchSemanticsNodes().isNotEmpty())
        rule.runOnIdle { check(calls == listOf("a", "b")) }
        rule.onNodeWithTag("site_history").performScrollTo().performClick()
        rule.onNodeWithTag("site_history_prior").performClick()
        rule.onNodeWithTag("site_pick_reserve").performScrollTo().performClick()
        rule.onNodeWithText("Только основной выход").performClick()
        rule.onNodeWithTag("site_measure").performClick()
        rule.runOnIdle { check(calls == listOf("a", "b", "a")) }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aPreviousCrashAndAConnectionDecisionComeBeforeTheAutomaticRelease() {
        val release = ClientRelease("2.0.0", ReleaseUpdates.RELEASES + "/tag/v2.0.0", "Пример", emptyList())
        val monitor = UpdateMonitor("1.0.0", { true }, {}, { 0L }, {}, { release }, { 90_000_000L })
        runBlocking { monitor.check() }
        val step = mutableStateOf(1)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    AndroidUpdatePrompt(monitor, available = step.value != 3)
                    PendingCrashDialog(step.value == 1, {}, { step.value = 2 }, {})
                    if (step.value == 2) {
                        ModeChangeDialog(true, { step.value = 3 }, { error("No user confirmation") })
                    }
                }
            }
        }
        check(monitor.state.value.announce)
        rule.onNodeWithTag("crash_dismiss").assertIsDisplayed()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.onNodeWithTag("crash_dismiss").performClick()
        rule.onNodeWithTag("mode_change_dialog").assertIsDisplayed()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.runOnIdle { step.value = 3 }
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.runOnIdle { step.value = 4 }
        rule.onNodeWithTag("update_later").assertIsDisplayed().performClick()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w480dp-h300dp-mdpi")
    fun updatePromptAtLargeSizeCanDismissOrRetryWithAnExplicitBrowserChoice() {
        val page = ReleaseUpdates.RELEASES + "/tag/v2.0.0"
        val release = ClientRelease("2.0.0", page, "Две проверки", emptyList())
        val monitor = UpdateMonitor("1.0.0", { true }, {}, { 0L }, {}, { release }, { 90_000_000L })
        runBlocking { monitor.check() }
        val opened = mutableListOf<String>()
        val opener = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
                if (opened.size == 1) error("No browser")
            }
        }
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, false) {
                    CompositionLocalProvider(LocalUriHandler provides opener) {
                        AndroidUpdatePrompt(monitor)
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            UpdatesRows(monitor)
                        }
                    }
                }
            }
        }
        check(monitor.state.value.announce) { "Expected the controlled release to be announced" }
        shot("android-update-ask-150", dialog = true)
        rule.onNodeWithTag("update_later").assertIsDisplayed()
        rule.onNodeWithTag("update_release").assertIsDisplayed().performClick()
        rule.onNodeWithText("Не удалось открыть браузер").performScrollTo().assertIsDisplayed()
        shot("android-update-browser-unavailable", dialog = true)
        rule.onNodeWithTag("update_release").performClick()
        rule.onNodeWithTag("update_later").assertDoesNotExist()
        rule.onNodeWithTag("settings_release_notes").performScrollTo().performClick()
        rule.onNodeWithText("Две проверки").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("settings_release_open").performScrollTo().performClick()
        rule.runOnIdle { check(opened == listOf(page, page, page)) }
    }

    @Test
    @Config(qualifiers = "w347dp-h632dp-mdpi")
    fun trafficSearchRemainsOnTheSelectedPageWhenDrillingAndReturning() {
        val values = (1..30).map { index ->
            TrafficEntry(
                index.toString(), "Проигрыватель $index", "h$index.example", "База", 10L, 15L,
                false, 1712345000000L + index, policyRevision = 4L
            )
        }
        var result: String? = null
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, false) {
                    val state = rememberTrafficSummary<TrafficEntry> { result = it.id }
                    TrafficSummaryKey(state, values, { it })
                }
            }
        }
        rule.onNodeWithTag("traffic_summary").performClick()
        val search = rule.onNodeWithTag("flow_summary_search")
        search.performScrollTo().performTextReplacement("00")
        rule.onNodeWithText("Нет совпадений").performScrollTo().assertIsDisplayed()
        search.performScrollTo().performTextReplacement("28 проиг")
        rule.onNodeWithTag("flow_summary_matches").assertTextContains("1 из 30", substring = true)
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().assertIsDisplayed()
        shot("android-summary-filter", dialog = true)
        rule.onNodeWithTag("breakdown_group_0").performClick()
        rule.onNodeWithTag("breakdown_back").performClick()
        search.assertTextContains("28 проиг")
        rule.onNodeWithTag("breakdown_group_0").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_entry_0").performScrollTo().performClick()
        rule.runOnIdle { check(result == "28") }
    }

    @Test fun siteOfflineAllowsEditingAndLeavingWithoutAProbe() {
        var back = false
        val source = SiteObservation(
            "local",
            requireNotNull(SiteAddress.parse("news.example")),
            SiteRoute.VPN, "Работа", "Новости", 1712345000000, 189, 29000, false
        )
        show(Dest.SiteCheck) {
            SiteCheckWorkspace(
                source, listOf(source), { null }, { error("Offline session opened") },
                { back = true }, onOpenJournal = {}
            )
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

    @Test
    @Config(qualifiers = "w480dp-h320dp-mdpi")
    fun aShortConsoleKeepsTheAssemblyControlAndTheTraceJumpReachable() {
        var site = 0
        var opened = 0
        val page = ScrollState(0)
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(125, false) {
                    val anchor = remember { BringIntoViewRequester() }
                    Column(Modifier.fillMaxSize().verticalScroll(page)) {
                        HomeConsoleHeading("Пульт", anchor) { site++ }
                        Spacer(Modifier.height(680.dp))
                        HomeTracePanel({ opened++ }, anchor) {
                            Spacer(Modifier.height(720.dp))
                        }
                    }
                }
            }
        }
        fun tap(name: String) = rule.onNodeWithTag(name).assertIsDisplayed().performTouchInput { click(center) }
        tap("site_check_open")
        tap("home_console_menu")
        tap("cassette_cutaway")
        rule.onNodeWithTag("cassette_mesh").assertIsDisplayed()
        shot("android-cutaway-lower", dialog = true)
        tap("cassette_explode_true")
        rule.waitForIdle()
        shot("android-cutaway-split-lower", dialog = true)
        rule.onNodeWithText("Закрыть").performClick()
        tap("home_console_menu")
        tap("home_trace_jump")
        rule.waitForIdle()
        tap("home_trace_details")
        rule.runOnIdle { check(site == 1 && opened == 1) }
    }

    @Test fun traceImportKeepsBadTextForCorrectionAndReturnsToTheJournal() {
        var journal = false
        show(Dest.Trace) {
            TraceSurface({}, { journal = true }) {}
        }
        rule.onNodeWithTag("trace_origin_server").performClick()
        rule.onNodeWithTag("trace_guide").performClick()
        shot("android-trace-inbox")
        rule.onNodeWithTag("trace_exit_journal").performClick()
        rule.runOnIdle { check(journal) }
        rule.onNodeWithTag("trace_import").performClick()
        rule.onNodeWithTag("trace_import_text").performTextReplacement("example.org")
        rule.onNodeWithTag("trace_import_confirm").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("trace_import_problem").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Переходы не найдены", substring = true).assertExists()
        rule.onNodeWithText("example.org").assertExists()
        shot("android-trace-invalid", dialog = true)
        rule.onNodeWithTag("trace_import_text").performTextReplacement("1  192.0.2.1  2 ms\n2  * * *\n3  192.0.2.42  18 ms")
        rule.onNodeWithTag("trace_import_confirm").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("trace_hops_summary").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Без ответа · 1", substring = true).assertExists()
        shot("android-trace-open")
    }

    @Test fun settingsBasic() {
        show(Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        rule.onNodeWithTag("settings_open_vpn-apps").assertExistsCompat()
        shot("android-settings-basic")
    }

    @Test fun settingsSearchSurvivesNavigationAndHasARecoverableEmptyState() {
        show(Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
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
                "Порт DNS", number.value, { number.value = it },
                1..65535, initial = 53, blankUsesDefault = true, onCommit = { committed += it }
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

    @Test
    @Config(qualifiers = "w360dp-h720dp-xhdpi")
    fun aTapOnTheVisibleHistoryMarkerReadsTheLastEventAtThatTime() {
        var clock = 1_755_153_600_000L
        var near: Long? = null
        val trail = SessionTrail { clock }
        trail.record(VpnStatus.ONLINE, "first", exitName = SessionTrail.ExitName.of("Берлин"))
        clock += 7_500
        trail.record(VpnStatus.CHECKING, "first", exitName = SessionTrail.ExitName.of("Берлин"))
        trail.record(VpnStatus.WAITING_NETWORK, null)
        clock += 2_500
        trail.record(VpnStatus.RECONNECTING, "first")
        show(Dest.Home) {
            SessionHistoryDialog(trail, null, openNear = { near = it }) {}
        }
        fun tap(fraction: Float, status: VpnStatus) {
            rule.onNodeWithTag("session_chart").performTouchInput {
                val edge = 2.dp.toPx()
                click(Offset(edge + fraction * (width - 2 * edge), center.y))
            }
            rule.onNodeWithTag("session_status").assertTextEquals(status.text)
        }
        tap(.5f, VpnStatus.ONLINE)
        tap(.75f, VpnStatus.WAITING_NETWORK)
        rule.onNodeWithTag("session_previous").performScrollTo().performClick()
        rule.onNodeWithTag("session_status").assertTextEquals(VpnStatus.CHECKING.text)
        tap(1f, VpnStatus.RECONNECTING)
        rule.runOnIdle {
            clock += 1_000
            trail.record(VpnStatus.OFF, null)
            clock += 1_000
            trail.record(VpnStatus.ONLINE, "first", exitName = SessionTrail.ExitName.of("Рига"))
        }
        rule.onNodeWithTag("session_refresh").performClick()
        rule.onNodeWithTag("session_exit").assertTextEquals("Выход · Рига")
        shot("android-history-reused-new", dialog = true)
        tap(.3f, VpnStatus.ONLINE)
        rule.onNodeWithTag("session_exit").assertTextEquals("Выход · Берлин")
        shot("android-history-reused-old", dialog = true)
        rule.onNodeWithTag("session_journal").performScrollTo().performClick()
        rule.runOnIdle { check(near == 1_755_153_600_000L) }
    }

    @Test fun historyKeepsOneMomentUnderTheFingerUntilRefresh() {
        var clock = System.currentTimeMillis() - 90_000
        val trail = SessionTrail { clock }
        val firstName = SessionTrail.ExitName.of("Нидерланды")
        val secondName = SessionTrail.ExitName.of("Германия")
        repeat(90) { i ->
            val status = when (i) {
                in 15..27 -> VpnStatus.WAITING_NETWORK
                in 28..32 -> VpnStatus.CHECKING
                in 60..66 -> VpnStatus.RETRYING
                in 67..72 -> VpnStatus.RECONNECTING
                else -> VpnStatus.ONLINE
            }
            trail.record(
                status, if (i < 73) "a" else "b", if (i < 73) 1L else 2L,
                i * 12_000L + i % 4 * 3_900L, i * i * 4096L, if (i < 73) firstName else secondName
            )
            clock += 1_000
        }
        show(Dest.Home) {
            sessionMeterSlot(trail, {})?.invoke()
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
        fun control(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        val cancel = control("session_clear_cancel")
        val expired = control("session_clear_yes")
        val before = trail.snapshot()
        rule.runOnIdle {
            check(cancel())
            check(expired())
            check(trail.snapshot() == before)
        }
        rule.onNodeWithText(VpnStatus.WAITING_NETWORK.text).assertIsDisplayed()
        rule.onNodeWithTag("session_refresh").performClick()
        rule.onNodeWithText(VpnStatus.OFF.text).assertIsDisplayed()
        rule.onNodeWithTag("session_clear").performScrollTo().performClick()
        val accept = control("session_clear_yes")
        rule.runOnIdle {
            check(expired())
            check(trail.snapshot() == before)
            check(accept())
            check(accept())
        }
        rule.runOnIdle { check(trail.snapshot().isEmpty()) }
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
        show(Dest.Settings, 150) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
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

    @Test fun settingsAppsThroughVpn() {
        val packages = Shadows.shadowOf(rule.activity.packageManager)
        val browser = "org.example.browser"
        val office = "org.example.office"
        listOf(browser to "Браузер", office to "Офисный клиент").forEach { (id, label) ->
            packages.installPackage(
                PackageInfo().apply {
                    packageName = id
                    applicationInfo = ApplicationInfo().apply {
                        packageName = id
                        nonLocalizedLabel = label
                    }
                }
            )
        }
        val bypass = mutableStateOf(setOf(office))
        show(Dest.Apps) { AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}) }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Офисный клиент").fetchSemanticsNodes().isNotEmpty() }
        shot("android-settings-vpn-apps")
        rule.onNodeWithTag("app_" + office).performClick()
        rule.runOnIdle { Assert.assertTrue(bypass.value.isEmpty()) }
    }

    @Test
    @Config(qualifiers = "w320dp-h670dp-mdpi")
    fun unavailableAppsCanBeRetriedAndHiddenExceptionsNeedAnExplicitReset() {
        val listed = "org.example.game"
        val absent = "org.example.editor"
        val bypass = mutableStateOf(setOf(listed, absent))
        val failed = mutableStateOf(false)
        val reads = AtomicInteger()
        show(Dest.Apps, 150) {
            val failure = if (failed.value) SettingIssue(SettingField.APPS, 1) else null
            AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}, failure) {
                if (reads.incrementAndGet() == 1) throw SecurityException("not available")
                listOf(
                    DeviceApp("Игра", listed, false),
                    DeviceApp("Архив", "org.example.tools", true)
                )
            }
        }
        fun reveal(tag: String) = rule.onNodeWithTag("apps_list").performScrollToNode(hasTestTag(tag))
        fun tap(tag: String) {
            reveal(tag)
            rule.onNodeWithTag(tag).assertIsDisplayed().performTouchInput { click(center) }
        }
        rule.waitUntil(10_000) { reads.get() != 0 }
        tap("apps_retry")
        rule.waitUntil(10_000) { reads.get() > 1 }
        reveal("app_$absent")
        rule.onNodeWithTag("app_$absent").assertIsOff().assertTextContains(rule.activity.getString(R.string.apps_missing))
        shot("android-settings-apps-absent")
        tap("apps_exceptions")
        reveal("apps_query")
        rule.onNodeWithTag("apps_query").performTextReplacement("editor")
        tap("apps_reset")
        rule.onNodeWithText(rule.activity.getString(R.string.apps_reset_detail, 2)).assertIsDisplayed()
        shot("android-settings-apps-reset", dialog = true)
        rule.onNodeWithTag("apps_reset_cancel").performClick()
        rule.runOnIdle { Assert.assertEquals(setOf(listed, absent), bypass.value) }
        tap("apps_reset")
        rule.onNodeWithTag("apps_reset_confirm").performClick()
        rule.runOnIdle { Assert.assertTrue(bypass.value.isEmpty()) }
        reveal("apps_query")
        rule.onNodeWithText(rule.activity.getString(R.string.search_profiles_empty)).assertExists()
        rule.onNodeWithTag("apps_query").performTextClearance()
        tap("apps_system")
        reveal("app_org.example.tools")
        rule.onNodeWithTag("app_org.example.tools").assertIsOn()
        rule.runOnIdle { failed.value = true }
        rule.onNodeWithText(rule.activity.getString(R.string.settings_save_failed)).assertIsDisplayed()
        shot("android-settings-apps-write-failed")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun aSecondTapOnTheSameApplicationDoesNotChangeTheNeighbour() {
        val bypass = mutableStateOf(emptySet<String>())
        val packages = listOf("org.example.archive", "org.example.browser", "org.example.mail")
        val labels = listOf("Архив", "Браузер", "Почта")
        val busy = mutableStateOf(false)
        show(Dest.Apps) {
            AppsThroughVpnScreen(bypass.value, {
                bypass.value = it
                busy.value = true
            }, {}, saving = busy.value) {
                packages.mapIndexed { i, id -> DeviceApp(labels[i], id, false) }
            }
        }
        fun rows() = packages.map { rule.onNodeWithTag("app_$it").assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val last = "app_" + packages.last()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(last).fetchSemanticsNodes().isNotEmpty() }
        val before = rows()
        shot("android-settings-apps-all")
        rule.onNodeWithTag(last).assertIsOn().performTouchInput { click(center) }
        rule.runOnIdle { check(bypass.value == setOf(packages.last())) }
        rule.onNodeWithText(rule.activity.getString(R.string.settings_saving_apps)).assertIsDisplayed()
        shot("android-settings-apps-saving")
        Assert.assertEquals(before, rows())
        rule.runOnIdle { busy.value = false }
        shot("android-settings-apps-exception")
        Assert.assertEquals(before, rows())
        rule.onNodeWithTag(last).assertIsOff().performTouchInput { click(center) }
        rule.runOnIdle { check(bypass.value.isEmpty()) }
        Assert.assertEquals(before, rows())
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun aFilteredCheckboxCanBeUndoneInPlaceEvenForAnAppMissingFromTheCatalogue() {
        val listed = "org.example.mail"
        val missing = "org.example.archived"
        val original = setOf(listed, missing)
        val bypass = mutableStateOf(original)
        show(Dest.Apps) {
            AppsThroughVpnScreen(bypass.value, { bypass.value = it }, {}) {
                listOf(DeviceApp("Почта", listed, false))
            }
        }
        val filter = rule.onNodeWithTag("apps_exceptions")
        fun item(id: String) = rule.onNodeWithTag("app_$id")
        fun bounds() = listOf(listed, missing).map { item(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Почта").fetchSemanticsNodes().isNotEmpty() }
        filter.performClick()
        val before = bounds()
        shot("android-settings-review-before")
        item(listed).assertIsOff().performTouchInput { click(center) }
        item(listed).assertIsOn()
        Assert.assertEquals(before, bounds())
        item(missing).assertIsOff().performTouchInput { click(center) }
        shot("android-settings-review-after")
        item(missing).assertIsOn()
        rule.runOnIdle { check(bypass.value.isEmpty()) }
        Assert.assertEquals(before, bounds())
        item(listed).performTouchInput { click(center) }
        rule.runOnIdle { check(bypass.value == setOf(listed)) }
        filter.performClick()
        item(missing).assertDoesNotExist()
    }

    @Test fun rapidAppTogglesOnlyChangeThePackagesShownAtEachTap() {
        val shown = setOf("org.mail", "org.game")
        val first = SettingsIntent.SetBypassApps(shown, shown - "org.mail")
        val second = SettingsIntent.SetBypassApps(shown, shown + "org.voice")
        val current = shown.toList() + "org.other"
        val kept = listOf("org.game", "org.other", "org.voice")
        Assert.assertEquals(kept, second.merge(first.merge(current)))
        Assert.assertEquals(kept, first.merge(second.merge(current)))
        val reset = SettingsIntent.SetBypassApps(shown, emptySet())
        Assert.assertEquals(listOf("org.other"), reset.merge(current))
    }

    @Test fun settingsProbeAddressOnlyChangesOnExplicitCommitAndDoesNotRelabelTheRunningSession() {
        val saved = mutableStateOf(SettingsUiState(runningHealthUrl = "https://old.example/"))
        val changes = mutableListOf<String>()
        show(Dest.Settings, 125) {
            SettingsScreen(saved.value, { intent ->
                if (intent is SettingsIntent.SetHealthUrl) {
                    changes += intent.value
                    saved.value = saved.value.copy(settings = saved.value.settings.copy(healthUrl = intent.value))
                }
            }, {}, {})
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
                    SettingsScreen(SettingsUiState(writes = writes), { event ->
                        if (event is SettingsIntent.Acknowledge) {
                            receipts += event.issue
                            failed.value = null
                        }
                    }, {}, {})
                } else {
                    val state = HomeUiState(
                        profiles = profiles, activeProfile = profiles.first(), loading = false, engineAvailable = true,
                    )
                    HomeScreen(state, {}, {}, {}, {}, {}, onOpenExpert = {})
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
        show(Dest.Settings, 135) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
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
            SettingsScreen(setting.value.copy(writes = writes), { intent ->
                if (intent is SettingsIntent.SetBootRestore) writer.submit(intent)
                if (intent is SettingsIntent.SetEdgeAlert) {
                    changes += intent.enabled
                    setting.value = setting.value.copy(settings = setting.value.settings.copy(edgeAlert = intent.enabled))
                }
            }, {}, {})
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
            SettingsScreen(SettingsUiState(), { actions += it }, {}, {})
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
            SettingsScreen(saved.value, { intent ->
                when (intent) {
                    is SettingsIntent.ProposeJournal -> {
                        proposed += intent.mb
                        saved.value = saved.value.copy(pendingJournalMb = intent.mb)
                    }
                    SettingsIntent.DismissJournal -> saved.value = saved.value.copy(pendingJournalMb = null)
                    else -> error("Only a proposal and cancellation are expected")
                }
            }, {}, {})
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
        show(Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
        rule.onNodeWithTag("settings_open_defaults").performScrollTo().performClick()
        for (octet in 0..3) rule.onNodeWithTag("dns_ipv4_$octet").assertExistsCompat()
        shot("android-settings-advanced")
    }

    @Test fun openSettingsFromDirectoryAndReturnWithoutLosingThePage() {
        show(Dest.Settings) { SettingsScreen(SettingsUiState(), {}, {}, {}) }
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

    private fun conn(id: String, app: String, host: String, via: LiveVia, rule: String?, status: LiveConnStatus) = LiveConn(
        id = id, app = app, uid = 10123,
        destHost = host, destPort = 443, domain = host, outbound = if (via == LiveVia.PROXY) "proxy" else "direct",
        via = via, uplink = 2400,
        downlink = 81000, rule = rule, status = status, protocol = "tls", transport = "tcp", createdAt = 1_700_000_000_000,
    )

    private val rows = listOf(
        conn("1", "org.telegram.messenger", "149.154.167.50", LiveVia.PROXY, "Иначе", LiveConnStatus.OPEN),
        conn("2", "com.android.chrome", "youtube.com", LiveVia.PROXY, "YouTube", LiveConnStatus.CLOSED),
        conn("3", "ru.sberbankmobile", "online.sberbank.ru", LiveVia.DIRECT, "Банки напрямую", LiveConnStatus.OPEN),
        conn("4", "com.android.chrome", "ya.ru", LiveVia.DIRECT, "Страна: RU", LiveConnStatus.UNFINISHED),
    )

    @Test fun technicalJournalReadsOnDemandAndRetainsSearchAcrossRefresh() {
        var reads = 0
        val intents = mutableListOf<DiagIntent>()
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(), { intents += it }, { error("Back must first return to requests") }, emptyFlow(),
                readSessionJournal = { listOf("Открыт сеанс", "DNS · замер ${++reads}") }
            )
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
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Сохранить весь журнал").assertIsDisplayed()
        rule.onNodeWithText("Скопировать найденное · 1").performClick()
        rule.runOnIdle { check((intents.single() as DiagIntent.CopyTechnical).entries == listOf("DNS · замер 2")) }
        rule.onNodeWithTag("technical_search").performTextReplacement("not present")
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Скопировать найденное · 0").assertIsNotEnabled()
        rule.onNodeWithText("Обновить журнал").performClick()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText(rule.activity.getString(R.string.diag_need_vpn)).assertIsDisplayed()
        rule.onNodeWithTag("technical_search").assertDoesNotExist()
        rule.onNodeWithTag("journal_search").assertDoesNotExist()
    }

    @Test fun journalCopyFreezesTheFilteredRowsAndTheFullReportIsASeparateChoice() {
        val intents = mutableListOf<DiagIntent>()
        val source = mutableStateOf(rows)
        show(Dest.Diag, scale = 125) {
            DiagScreen(DiagUiState(rows = source.value, recording = true), { intents += it }, {}, emptyFlow())
        }
        fun prompt() {
            rule.onNodeWithTag("journal_more").performClick()
            rule.onNodeWithText("Скопировать…").performClick()
        }
        rule.onNodeWithTag("journal_search").performTextReplacement("youtube")
        prompt()
        rule.onNodeWithTag("journal_copy_cancel").performClick()
        rule.runOnIdle { check(intents.isEmpty()) }
        prompt()
        rule.onNodeWithTag("journal_copy_selection").assertTextContains("Запросы по фильтру · 1")
        shot("android-journal-copy-choice", dialog = true)
        rule.runOnIdle { source.value = listOf(rows[3], rows[2]) }
        rule.onNodeWithTag("journal_copy_selection").performTouchInput { click(center) }
        rule.runOnIdle {
            val command = intents.single() as DiagIntent.CopyRequests
            check(!command.full && command.rows == listOf(rows[1]))
        }
        prompt()
        rule.onNodeWithTag("journal_copy_selection").assertIsNotEnabled()
        rule.onNodeWithTag("journal_copy_full").performScrollTo().performClick()
        rule.runOnIdle {
            val command = intents.last() as DiagIntent.CopyRequests
            check(command.full && command.rows == source.value)
        }
    }

    @Test fun anEmptyJournalKeepsOnlyActiveFiltersUntilTheUserResetsThem() {
        val source = mutableStateOf(emptyList<LiveConn>())
        show(Dest.Diag) { DiagScreen(DiagUiState(rows = source.value), {}, {}, emptyFlow()) }
        val search = rule.onNodeWithTag("journal_search")
        val filter = rule.onNodeWithTag("journal_filter_direct")
        val reset = rule.onNodeWithTag("journal_restore_all")
        search.assertDoesNotExist()
        filter.assertDoesNotExist()
        reset.assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.diag_need_vpn)).assertIsDisplayed()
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

    @Test fun filteredClearProtectsHiddenRequestsAndTrafficArrivingDuringConfirmation() {
        val feed = LiveFeed()
        feed.setRecording(true)
        feed.apply(true, rows)
        show(Dest.Diag, scale = 125) {
            DiagScreen(
                DiagUiState(
                    rows = feed.journal.collectAsState().value,
                    recorded = feed.recorded.collectAsState().value, recording = true
                ),
                { intent ->
                    check(intent is DiagIntent.ClearRequests)
                    feed.clearJournal(intent.requests, intent.recording)
                }, {}, emptyFlow()
            )
        }
        fun prompt() {
            rule.onNodeWithTag("journal_more").performClick()
            rule.onNodeWithText("Очистить запросы").performClick()
        }
        rule.onNodeWithTag("journal_search").performTextReplacement("youtube")
        prompt()
        val count = rule.onNodeWithTag("journal_clear_count")
        count.assertTextContains("· 1", substring = true)
        val hidden = rule.onNodeWithTag("journal_clear_hidden")
        hidden.assertIsOff().performClick()
        count.assertTextContains("· 2", substring = true)
        hidden.performClick()
        rule.onNodeWithTag("journal_clear_recording").performScrollTo().performClick()
        rule.runOnIdle {
            feed.apply(
                false,
                listOf(
                    rows[1].copy(
                        id = "later", destHost = "later.youtube.test",
                        domain = "later.youtube.test"
                    ),
                    rows[2].copy(status = LiveConnStatus.CLOSED)
                )
            )
        }
        count.performScrollTo().assertTextContains("· 1", substring = true)
        shot("android-journal-clear-filtered", dialog = true)
        rule.onNodeWithTag("journal_clear_yes").performTouchInput { click(center) }
        rule.runOnIdle {
            check(feed.journal.value.map { it.id.substringAfter(':') }.toSet() == setOf("1", "3", "4", "later"))
            check(feed.recordedCount.value == 2 && feed.recording.value)
        }
        rule.onNodeWithTag("journal_search").performTextReplacement("missing.fixture")
        prompt()
        count.assertTextContains("· 0", substring = true)
        rule.onNodeWithTag("journal_clear_yes").assertIsNotEnabled()
        hidden.performClick()
        rule.onNodeWithTag("journal_clear_yes").assertIsEnabled().performClick()
        rule.runOnIdle {
            check(feed.journal.value.single().status == LiveConnStatus.OPEN)
            check(feed.recordedCount.value == 2)
        }
    }

    @Test fun openAMomentFromTheMeterAndClearOnlyTheHistoryTheUserSelected() {
        val deck = JournalTape()
        val active = mutableStateOf(false)
        val now = rows[1].createdAt
        val trail = SessionTrail { now }
        trail.record(VpnStatus.ONLINE, "a", exitName = SessionTrail.ExitName.of("Работа"))
        val intents = mutableListOf<DiagIntent>()
        val timed = listOf(rows[1], rows[3].copy(createdAt = now + 30_001L))
        val recorded = LiveRecorder().apply {
            setRecording(true)
            apply(false, List(24) { rows[1] })
        }.window()
        show(Dest.Diag) {
            if (!active.value) {
                sessionMeterSlot(trail, {}, {
                    deck.focus(it)
                    active.value = true
                })?.invoke()
            } else {
                DiagScreen(DiagUiState(rows = timed, recorded = recorded), { intents += it }, {}, emptyFlow(), deck = deck)
            }
        }
        rule.onNodeWithTag("session_meter").performClick()
        rule.onNodeWithTag("session_journal").performClick()
        rule.onNodeWithTag("journal_moment").assertIsDisplayed()
        rule.onNodeWithText("youtube.com", substring = true).assertIsDisplayed()
        rule.onNodeWithText("ya.ru", substring = true).assertDoesNotExist()
        shot("android-journal-moment")
        rule.onNodeWithTag("journal_moment_reset").performClick()
        rule.onNodeWithText("ya.ru", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Очистить запросы").performClick()
        rule.onNodeWithTag("journal_clear_cancel").performClick()
        rule.runOnIdle { check(intents.isEmpty()) }
        rule.onNodeWithTag("journal_more").performClick()
        rule.onNodeWithText("Очистить запросы").performClick()
        rule.onNodeWithTag("journal_clear_recording").performClick()
        shot("android-journal-clear", dialog = true)
        rule.onNodeWithTag("journal_clear_yes").performClick()
        rule.runOnIdle {
            val request = intents.single() as DiagIntent.ClearRequests
            check(request.recording == recorded && request.requests == timed.toSet())
        }
    }

    @Test fun adjacentPeriodsFollowAFingerAndKeepTheSelectedRecordAfterEviction() {
        val timed = (0..27).map { i ->
            rows[1].copy(
                id = "trace-$i", createdAt = 1_755_153_600_000L - i * 22_000L,
                downlink = if (i < 2) 0 else 28_000,
                status = if (i < 2) LiveConnStatus.UNFINISHED else LiveConnStatus.CLOSED,
            )
        }
        val source = mutableStateOf(timed)
        show(Dest.Diag, 115) {
            DiagScreen(DiagUiState(rows = source.value), {}, {}, emptyFlow())
        }
        rule.onNodeWithTag("traffic_summary").performScrollTo().performClick()
        rule.onNodeWithTag("breakdown_compare").performClick()
        rule.onNodeWithTag("period_minutes_1").performClick()
        rule.runOnIdle { source.value = emptyList() }
        rule.onNodeWithTag("period_newer").assertIsNotEnabled()
        shot("android-summary-periods", dialog = true)
        rule.onNodeWithTag("period_chart").performTouchInput {
            down(center)
            moveTo(Offset(width * .875f, center.y))
            up()
        }
        rule.onNodeWithTag("period_newer").assertIsEnabled().performClick()
        rule.onNodeWithTag("period_newer").assertIsNotEnabled()
        rule.onNodeWithTag("period_list").performScrollToIndex(5)
        rule.onNodeWithTag("period_group_0").performScrollTo().performClick()
        shot("android-summary-period-details", dialog = true)
        rule.onNodeWithTag("period_back").performClick()
        rule.onNodeWithTag("period_list").performScrollToIndex(5)
        rule.onNodeWithTag("period_group_0").performScrollTo().performClick()
        rule.onNodeWithTag("period_entry_0_0").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
    }

    @Test fun summaryKeepsItsOwnRowsEvenWhenTheJournalDropsThem() {
        val source = mutableStateOf(rows)
        show(Dest.Diag) {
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

    @Test fun ownerResolutionDoesNotBlockCompositionOrResolveEveryPacketIndependently() {
        val threads = ConcurrentLinkedQueue<Thread>()
        val owners = JournalOwners { key ->
            threads.add(Thread.currentThread())
            AppFace.Uid(requireNotNull(key.uid))
        }
        val request = rows.first()
        val sources = (1..2000).map { JournalOwner.of(request.copy(pid = it.toLong())) }.toSet()
        check(sources.size == 1)
        val current = Thread.currentThread()
        runBlocking {
            repeat(2) { check(owners.resolve(sources).size == 1) }
        }
        check(threads.single() !== current)
    }

    @Test fun sharedOwnersAndUnknownRowsDoNotMasqueradeAsAConfirmedAppOrTheSystem() {
        val manager = Shadows.shadowOf(rule.activity.packageManager)
        for ((name, title) in listOf("org.reader.news" to "Новости", "org.reader.book" to "Книги")) {
            manager.installPackage(
                PackageInfo().apply {
                    packageName = name
                    applicationInfo = ApplicationInfo().apply {
                        packageName = name
                        uid = 10_251
                        nonLocalizedLabel = title
                    }
                }
            )
        }
        manager.setPackagesForUid(10_251, "org.reader.news", "org.reader.book")
        val shared = rows[0].copy(app = "?", uid = 10_251)
        val unknown = rows[1].copy(app = "?", uid = null)
        show(Dest.Diag, 150) {
            DiagScreen(DiagUiState(rows = listOf(shared, unknown)), {}, {}, emptyFlow())
        }
        val label = "Общий uid 10251"
        rule.waitUntil(5000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Приложение не определено").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Системное приложение").assertDoesNotExist()
        shot("android-journal-shared-150")
        val badges = rule.onAllNodes(hasAnyAncestor(hasTestTag("journal_list")) and hasText("VPN"), useUnmergedTree = true)
            .fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
        Assert.assertEquals(2, badges.size)
        listOf(label, "Приложение не определено").forEachIndexed { index, text ->
            val owner = rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val route = badges[index].boundsInRoot
            Assert.assertTrue(
                "Owner $owner and route $route must not overlap",
                route.top >= owner.bottom || route.left >= owner.right
            )
        }
        rule.onNodeWithTag("journal_search").performScrollTo().performTextInput("книги")
        rule.onNodeWithText("Приложение не определено").assertDoesNotExist()
        rule.onNodeWithText(label).performScrollTo().performClick()
        rule.onNodeWithText("org.reader.news").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("org.reader.book").performScrollTo().assertIsDisplayed()
        shot("android-journal-shared-detail-150", dialog = true)
    }

    @Test fun requestDetailsKeepTheirOwnerAndLastReadingEvenAfterEviction() {
        val browser = "org.offline.player"
        Shadows.shadowOf(rule.activity.packageManager).installPackage(
            PackageInfo().apply {
                packageName = browser
                applicationInfo = ApplicationInfo().apply {
                    packageName = browser
                    uid = 10123
                    nonLocalizedLabel = "Проигрыватель"
                }
            }
        )
        val sample = rows[1].copy(app = browser, pid = 8234, status = LiveConnStatus.OPEN)
        val data = mutableStateOf(listOf(sample))
        val session = ConnectionSnapshot.idle().copy(
            state = ConnectionState.CONNECTED,
            reachability = TunnelReachability.VERIFIED,
            channel = ChannelHealth.PIPE_SILENT, pipeSilentCount = 1, pipeTunnelCount = 3
        )
        show(Dest.Diag, 115, { stripStatus(session, "Германия", null) }) {
            DiagScreen(DiagUiState(snapshot = session, rows = data.value, vpnUp = true, dnsOk = true), {}, {}, emptyFlow())
        }
        rule.waitUntil(5000) { rule.onAllNodesWithText("Проигрыватель").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Без ответа через основной выход · 1 из 3 запросов").assertIsDisplayed()
        shot("android-journal-identified-player")
        rule.onNodeWithText("Проигрыватель").performScrollTo().performClick()
        rule.onNodeWithText("pid 8234").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { data.value = listOf(sample.copy(status = LiveConnStatus.CLOSED, pid = 8234, downlink = 55_555)) }
        rule.waitForIdle()
        rule.runOnIdle { data.value = emptyList() }
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        rule.runOnIdle { data.value = listOf(sample.copy(domain = "other.example", createdAt = sample.createdAt + 1)) }
        rule.onNodeWithTag("journal_snapshot").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("other.example").assertDoesNotExist()
        val details = hasAnyAncestor(hasTestTag("journal_details"))
        rule.onNode(details and hasText("youtube.com:443")).assertExistsCompat()
        rule.onNode(details and hasText("youtube.com")).assertDoesNotExist()
        rule.onNode(details and hasText("Проигрыватель")).assertExistsCompat()
        rule.onNode(details and hasText("↓ 54,3 КБ", substring = true)).assertExistsCompat()
        shot("android-journal-frozen-entry", dialog = true)
        rule.onNodeWithTag("journal_close").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertDoesNotExist()
    }

    @Test fun theJournalNeverMergesOldScreenshotExamplesIntoPersonalTraffic() {
        rule.activity.intent.putExtra("lernet_diag_sample", true)
        val example = DiagSample.rows(rule.activity.packageManager, rule.activity.packageName)
        check(example.any { it.uid == 10_245 } && example.any { it.uid == 1000 })
        show(Dest.Diag) { DiagScreen(DiagUiState(), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("journal_search").assertDoesNotExist()
        rule.onNodeWithText("203.0.113.50", substring = true).assertDoesNotExist()
    }

    @Test fun relatedRequestsUseTheWholeJournalAndRespectExactAddressesAsNewRowsArrive() {
        val first = rows[1].copy(id = "fresh", domain = "radio.example", rule = "Радио", observedExit = "Швеция · №2")
        val second = rows[2].copy(domain = "Radio.Example", rule = "Плеер")
        val other = rows[0].copy(domain = "old.radio.example", rule = "Радио")
        val source = mutableStateOf(listOf(first, second, other))
        show(Dest.Diag, 130) {
            DiagScreen(DiagUiState(rows = source.value), {}, {}, emptyFlow())
        }
        rule.onNodeWithTag("journal_filter_vpn").performScrollTo().performClick()
        rule.onNodeWithText("Швеция · №2").assertIsDisplayed()
        rule.onNodeWithText("radio.example · правило «Радио»").performClick()
        rule.onNodeWithText("через VPN · Швеция · №2").performScrollTo().assertIsDisplayed()
        shot("android-journal-observed-exit", dialog = true)
        fun related() = rule.onNodeWithTag("journal_related").performScrollTo().assertIsDisplayed().performTouchInput { click(center) }
        related()
        rule.onNodeWithTag("related_exit").assertExists()
        shot("android-journal-related-choices", dialog = true)
        rule.onNodeWithTag("related_cancel").performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        related()
        rule.onNodeWithTag("related_address").performScrollTo().performClick()
        rule.onNodeWithTag("journal_details").assertDoesNotExist()
        rule.onNodeWithTag("related_filter").assertIsDisplayed()
        rule.onNodeWithText("Адрес · 2").assertIsDisplayed()
        shot("android-journal-related-address")
        rule.runOnIdle { source.value = listOf(other) }
        rule.onNodeWithText("Адрес · 0").assertIsDisplayed()
        rule.onNodeWithTag("journal_restore_all").assertExistsCompat()
        shot("android-journal-related-evicted")
        rule.runOnIdle { source.value = listOf(second, other) }
        rule.onNodeWithText("Адрес · 1").assertIsDisplayed()
        rule.onNodeWithTag("related_clear").performClick()
        rule.onNodeWithTag("related_filter").assertDoesNotExist()
        rule.onNodeWithText("old.radio.example", substring = true).assertExistsCompat()
    }

    @Test fun diagWithRows() {
        show(Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("journal_search").assertExistsCompat()
        shot("android-diag-rows")
    }

    @Test fun connectionTapeStopsAtTheSameAddressAndReturnsToTheJournal() {
        val deck = JournalTape()
        val latest = rows[1].copy(id = "later", createdAt = 1_700_000_010_000)
        val pending = latest.copy(id = "pending", createdAt = 1_700_000_009_000, downlink = 0, status = LiveConnStatus.OPEN)
        val previous = pending.copy(id = "first", createdAt = 1_700_000_008_000, status = LiveConnStatus.UNFINISHED)
        val source = mutableStateOf(listOf(latest, pending, previous))
        var checked: String? = null
        show(Dest.Diag) {
            DiagScreen(
                DiagUiState(rows = source.value), {}, { error("Back should close tape") }, emptyFlow(),
                onCheckSite = { checked = it.id }, deck = deck
            )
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

    @Test fun anExplicitSeekPausesThePlayerThatOwnsTheFilteredTape() {
        val deck = JournalTape()
        show(Dest.Diag) {
            DiagScreen(DiagUiState(), {}, {}, emptyFlow(), deck = deck)
        }
        rule.onNodeWithTag("tape_open").performTouchInput { click(center) }
        val play = rule.onNodeWithTag("tape_play")
        repeat(2) {
            rule.onNodeWithTag("tape_focus").performScrollTo().performClick()
            play.performScrollTo().performClick()
            play.assertContentDescriptionEquals("Пауза")
            rule.onNodeWithTag("tape_seek").performScrollTo().performTouchInput { click(Offset(2f, center.y)) }
            play.assertContentDescriptionEquals("Воспроизвести")
            rule.mainClock.advanceTimeBy(1_500L)
            rule.runOnIdle { check(deck.position?.index == 0) }
        }
    }

    @Test fun tapeDemoIsPlayableOnAnEmptyPhoneWithoutOpeningAnyService() {
        val deck = JournalTape()
        show(Dest.Diag) {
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
        rule.onNodeWithTag("tape_seek").performScrollTo().performTouchInput { click(Offset(2f, center.y)) }
        rule.runOnIdle { check(deck.position?.index == 0) }
        rule.onNodeWithTag("tape_close").performClick()
        rule.onNodeWithTag("journal_list").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h570dp-xhdpi")
    fun largePrintOnAShortScreenStillAllowsScrubbingAndReturning() {
        show(Dest.Diag, 150) { DiagScreen(DiagUiState(), {}, {}, emptyFlow()) }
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
        show(Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithTag("journal_filter_direct").performClick()
        shot("android-diag-filter-direct")
    }

    @Test fun recordedDomainAndEndpointStaySeparateAndOpeningTheSiteKeepsThePort() {
        val sample = rows[1].copy(
            domain = "radio.example", destHost = "2001:db8::8", destPort = 8443,
            method = "GET /test", headers = "Accept: text/plain", body = "sample", protocol = "http", rule = null
        )
        var site: SiteObservation? = null
        show(Dest.Diag, 130) {
            DiagScreen(DiagUiState(rows = listOf(sample)), {}, {}, emptyFlow(), onCheckSite = { site = it })
        }
        rule.onNodeWithTag("journal_search").performTextInput("2001:db8")
        rule.onNodeWithText("radio.example").performScrollTo().performClick()
        rule.onNodeWithText("[2001:db8::8]:8443").performScrollTo().assertIsDisplayed()
        shot("android-journal-ipv6", dialog = true)
        rule.onNodeWithText("GET /test", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("journal_content").performScrollTo().performClick()
        rule.onNodeWithText("GET /test", substring = true).performScrollTo().assertIsDisplayed()
        shot("android-journal-included", dialog = true)
        rule.onNodeWithTag("journal_content").performScrollTo().performClick()
        rule.onNodeWithText("GET /test", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("site_check_open").performScrollTo().performClick()
        rule.runOnIdle {
            check(site?.address?.host == "radio.example")
            check(site.port == 8443)
        }
    }

    @Test fun expertJournalConfirmationUsesTheCurrentRevisionAndHonoursCancellation() {
        val path = JournalPath(ConnectionSnapshot.idle().pathOrigin(1), JournalPath.Channel.POLICY, Any())
        val data = mutableStateOf(DiagUiState(rows = listOf(rows[1]), probePath = path))
        val intents = mutableListOf<DiagIntent>()
        show(Dest.Diag, 125) { DiagScreen(data.value, { intents.add(it) }, {}, emptyFlow()) }
        rule.onNodeWithText("youtube.com · правило «YouTube»").performClick()
        fun probe() = rule.onNodeWithTag("journal_ping").performScrollTo().performClick()
        fun action() = rule.onNodeWithTag("journal_direct_confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        probe()
        rule.onNodeWithTag("journal_direct_warning").assertTextContains("youtube.com:443", substring = true)
        rule.onNodeWithText("Проверить по правилам Эксперта?").assertIsDisplayed()
        shot("android-journal-policy-confirm", dialog = true)
        val cancelled = action()
        rule.onNodeWithTag("journal_direct_cancel").performClick()
        probe()
        val stale = action()
        val next = path.copy(lifetime = Any())
        rule.runOnIdle { data.value = data.value.copy(probePath = next) }
        rule.onNodeWithTag("journal_direct_confirm").assertDoesNotExist()
        probe()
        val current = action()
        rule.runOnIdle {
            cancelled()
            stale()
            check(intents.isEmpty())
            current()
            current()
            check((intents.single() as DiagIntent.Ping).probe.path == next)
        }
    }

    @Test fun disconnectedRequestReviewNeedsDirectConsentAndDiscardsItOnAPathChange() {
        val idle = ConnectionSnapshot.idle()
        val path = JournalPath(idle.pathOrigin(4), JournalPath.Channel.DIRECT, Any())
        val data = mutableStateOf(DiagUiState(rows = listOf(rows[1]), probePath = path))
        val intents = mutableListOf<DiagIntent>()
        show(Dest.Diag, 125) {
            DiagScreen(data.value, { intents.add(it) }, {}, emptyFlow())
        }
        rule.onNodeWithText("youtube.com · правило «YouTube»").performClick()
        fun probe() = rule.onNodeWithTag("journal_ping").performScrollTo().performClick()
        probe()
        rule.onNodeWithTag("journal_direct_warning").assertTextContains("youtube.com:443", substring = true)
        shot("android-journal-direct-confirm", dialog = true)
        rule.onNodeWithTag("journal_direct_cancel").performClick()
        probe()
        rule.runOnIdle { data.value = data.value.copy(probePath = null) }
        rule.onNodeWithTag("journal_direct_confirm").assertDoesNotExist()
        rule.onNodeWithTag("journal_ping").assertDoesNotExist()
        rule.runOnIdle {
            check(intents.isEmpty())
            data.value = data.value.copy(probePath = path)
        }
        probe()
        rule.onNodeWithTag("journal_direct_confirm").performClick()
        rule.onNodeWithText("youtube.com").assertDoesNotExist()
        val direct = rule.runOnIdle { (intents.single() as DiagIntent.Ping).probe }
        rule.runOnIdle {
            check(direct.path == path && direct.owner.endpoint.host == "youtube.com")
            data.value = data.value.copy(ping = JournalPing(direct, JournalPingStage.CHECKING))
        }
        rule.onNodeWithTag("journal_ping").assertIsNotEnabled()
        rule.runOnIdle { data.value = data.value.copy(ping = JournalPing(direct, JournalPingStage.ACCEPTED, 52)) }
        rule.onNodeWithTag("journal_ping_result").performScrollTo().assertTextContains("52 мс", substring = true)
        val connected = idle.copy(state = ConnectionState.CONNECTED, counterGeneration = 2L)
        val routed = JournalPath(connected.pathOrigin(5), JournalPath.Channel.LISTENER, Any())
        rule.runOnIdle { data.value = data.value.copy(probePath = routed, snapshot = connected) }
        rule.onNodeWithTag("journal_ping_result").performScrollTo().assertTextContains("Путь изменился", substring = true)
        probe()
        rule.onNodeWithTag("journal_direct_confirm").assertDoesNotExist()
        rule.runOnIdle {
            check((intents.last() as DiagIntent.Ping).probe.path == routed)
            data.value = data.value.copy(ping = JournalPing(direct.copy(path = routed), JournalPingStage.ACCEPTED, 23))
        }
        rule.onNodeWithTag("journal_ping_result").performScrollTo().assertTextContains("23 мс", substring = true)
        shot("android-journal-tcp-current", dialog = true)
    }

    @Test fun diagDetailsSheet() {
        show(Dest.Diag) { DiagScreen(DiagUiState(rows = rows, vpnUp = true, dnsOk = true), {}, {}, emptyFlow()) }
        rule.onNodeWithText("youtube.com · правило «YouTube»", substring = true).performClick()
        rule.onNodeWithTag("journal_details").assertExistsCompat()
        shot("android-diag-details", dialog = true)
    }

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
                "Работа", url, 8, { entry }, { refresh = it },
                schedule = { _, hours -> entry.copy(localHours = hours) }, close = {}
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
                "Работа", entry.url, 8, { entry }, { requests++ },
                schedule = { _, hours ->
                    changes.add(hours)
                    if (changes.size == 1) error("PRIVATE")
                    entry.copy(localHours = hours).also { entry = it }
                }, waitForConnection = { _, enabled ->
                    entry.copy(waitForLerNet = enabled).also { entry = it }
                }, close = {}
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

    @Test fun reachableServerDoesNotMarkTunnelHealthy() {
        val readings = pathReadings(false, 24L, TunnelReachability.NO_REPLY)
        check(readings.single { it.label == "Сервер VPN" }.value == "Ответ за 24 мс")
        check(readings.single { it.label == "Трафик через VPN" }.value == "Нет ответа")
    }

    @Test fun configEditor() {
        val out = NormalizedOutbound(
            "proxy", "proxy", "vless",
            """{"type":"vless","tag":"proxy","server":"nl.example.net","server_port":443,""" +
                """"tls":{"enabled":true,"server_name":"www.microsoft.com"}}"""
        )
        val preview = ConfigTruth.preview(
            out,
            CompiledRoute(emptyList(), RouteAction.PROXY, emptyList()),
            RunMode.FULL_VPN, "warn",
            """{"servers":[{"type":"tls","tag":"Основной","server":"192.0.2.53","server_port":853}]}""",
            DnsPolicy.PROFILE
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
                PcbPacketDialog(emptyList(), {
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
                }, {
                    clicked = it
                    visible.value = false
                }, { visible.value = false }, memory)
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

    @Test fun changingHostOrCancellingRetiresTheAddressReplacement() {
        val host = mutableStateOf("resolver.example")
        val changes = mutableListOf<String>()
        show(Dest.Config) {
            NetworkHostField("Сервер", host.value, {
                changes.add(it)
                host.value = it
            })
        }
        fun command(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        fun prepare() {
            rule.onNodeWithTag("host_dial").performClick()
            rule.onNodeWithTag("dns_ipv4_0").performTextReplacement("192.0.2.77")
            rule.onNodeWithTag("host_dial_set").assertIsEnabled()
        }
        prepare()
        val cancel = command("host_dial_cancel")
        val old = command("host_dial_set")
        rule.runOnIdle {
            cancel()
            old()
            check(changes.isEmpty())
        }
        prepare()
        val beforeSwitch = command("host_dial_set")
        rule.runOnIdle { host.value = "another.example" }
        rule.onNodeWithTag("host_dial_set").assertDoesNotExist()
        rule.runOnIdle { beforeSwitch() }
        rule.onNodeWithTag("host_address").assertTextContains("another.example")
        prepare()
        val earlier = command("host_dial_set")
        rule.onNodeWithTag("dns_ipv4_3").performTextReplacement("78")
        rule.runOnIdle {
            earlier()
            check(changes.isEmpty())
        }
        val fresh = command("host_dial_set")
        rule.runOnIdle {
            fresh()
            fresh()
            check(changes == listOf("192.0.2.78"))
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h690dp-xhdpi")
    fun anAmbiguousIpCanBeReviewedInDecimalWithoutOverwritingTheInput() {
        val host = mutableStateOf("010.000.1.8")
        show(Dest.Config, 125) {
            NetworkHostField("IP назначения", host.value, { host.value = it }, numericOnly = true)
        }
        rule.onNodeWithText("10.0.1.8", substring = true).assertIsDisplayed()
        shot("android-address-leading-zero")
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("host_dial_set").assertIsEnabled()
        rule.onNodeWithTag("dns_ipv4_0").assertTextContains("10")
        rule.onNodeWithTag("dns_ipv4_1").assertTextContains("0")
        shot("android-address-leading-zero-review", dialog = true)
        rule.onNodeWithTag("host_dial_cancel").performClick()
        rule.runOnIdle { check(host.value == "010.000.1.8") }
        rule.onNodeWithTag("host_dial").performClick()
        rule.onNodeWithTag("host_dial_set").performClick()
        rule.runOnIdle { check(host.value == "10.0.1.8") }
    }

    @Test fun switchingToDrumsCanBeCancelledAndAFullAddressCanBePasted() {
        val host = mutableStateOf("resolver.example")
        show(Dest.Config) {
            NetworkHostField("Сервер", host.value, { host.value = it })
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
        val rows = mutableStateOf(
            listOf(
                DnsServerDraft(0, "tls", "Первый", "dns.example", "", "5353"),
                DnsServerDraft(1, "udp", "Второй", "other.example", "")
            )
        )
        show(Dest.Config) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
            ) {
                DnsServersEditor(rows.value) { rows.value = it }
            }
        }
        rule.onNodeWithTag("dns_primary_1").performScrollTo().performClick()
        rule.runOnIdle {
            check(DnsDraft.primary(rows.value)?.index == 1)
            check(rows.value.first().port == "5353")
        }
        rule.onNodeWithTag("dns_inherit_0").performScrollTo().performClick()
        rule.runOnIdle { check(rows.value.first().port.isEmpty()) }
        shot("android-dns-primary")
    }

    @Test fun largeJsonRequiresDisclosureAndCopiesTheEntireTextEvenWhileSearching() {
        val raw = """{"long":"${"a".repeat(90_000 - 11)}переход${"b".repeat(20_000)}","end":"Проверка"}"""
        var copied: String? = null
        show(Dest.Config, 125) {
            ProfileJsonPanel(raw) {
                copied = it
                true
            }
        }
        fun search(value: String) {
            rule.onNodeWithTag("profile_json_query").performTextReplacement(value)
            rule.mainClock.advanceTimeBy(180)
            rule.waitUntil(10_000) {
                rule.onAllNodesWithTag("profile_json_fragment_0").fetchSemanticsNodes().isNotEmpty()
            }
        }
        rule.onNodeWithTag("profile_json_fragment_0").assertDoesNotExist()
        rule.onNodeWithTag("profile_reveal_json").performClick()
        search("переход")
        rule.onNodeWithTag("profile_json_feedback").assertTextContains("Фрагментов с совпадениями · 2")
        search("Проверка")
        rule.onNodeWithTag("profile_json_fragment_0").assertTextContains("Проверка", substring = true)
        shot("android-long-json-125", true)
        rule.onNodeWithTag("profile_json_copy_all").performClick()
        rule.runOnIdle { check(copied == null) }
        rule.onNodeWithTag("profile_cancel_copy").performClick()
        rule.onNodeWithTag("profile_json_fragment_0").assertDoesNotExist()
        rule.onNodeWithTag("profile_reveal_json").performClick()
        search("Проверка")
        rule.onNodeWithTag("profile_json_copy_all").performClick()
        rule.onNodeWithTag("profile_confirm_copy").performClick()
        rule.runOnIdle { check(copied == raw) }
    }

    @Test fun propertySearchNeverMatchesTheHiddenValueAndKeepsTheOriginalIndex() {
        val fields = (1..800).joinToString(",") { """"opt-$it":"hidden-$it"""" }
        val draft = mutableStateOf("{$fields}")
        show(Dest.Config, 150) {
            ProfileExtensionsEditor(draft.value) { draft.value = it }
        }
        rule.onNodeWithTag("extension_row_799").assertDoesNotExist()
        rule.onNodeWithTag("extension_list").performClick()
        rule.onNodeWithTag("extension_search").performTextReplacement("hidden-800")
        rule.onNodeWithTag("extension_row_799").assertDoesNotExist()
        rule.onNodeWithText("Совпадений нет").assertIsDisplayed()
        rule.onNodeWithTag("extension_search").performTextReplacement("opt-800")
        shot("android-property-search-150", true)
        rule.onNodeWithTag("extension_row_799").assertIsDisplayed().performClick()
        rule.onNodeWithTag("extension_value").performTextReplacement("picked")
        rule.onNodeWithTag("extension_apply").performClick()
        rule.runOnIdle {
            val result = ProfileExtensions.parse(draft.value)
            check(result.size == 800 && result["opt-800"].toString() == "\"picked\"")
            check(result["opt-799"].toString() == "\"hidden-799\"")
        }
    }

    @Test fun simplePropertyEntryDoesNotRequireJsonAndPreservesUnknownData() {
        val draft = mutableStateOf("""{"keep":{"nested":true}}""")
        show(Dest.Config) {
            ProfileExtensionsEditor(draft.value) { draft.value = it }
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
        fun slot(id: String, name: String, host: String) = ComparisonSlot(id, name, "Работа", "VLESS") {
            val json = """{"server":"$host","server_port":443,"type":"vless","uuid":"private","tls":{"enabled":true}}"""
            ProfileFacts.of(
                NormalizedOutbound("id", "main", "vless", json),
                1, null, "TUNNEL", false, false, false
            )
        }
        val slots = listOf(
            slot("nl", "Нидерланды", "nl.example"), slot("de", "Германия", "de.example"),
            slot("de2", "Резерв", "nl.example")
        )
        var closed = false
        show(Dest.Home) { CompareProfiles("nl", slots) { closed = true } }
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
        val actions = DrawerActions(
            noop1, {}, noop1, {}, {}, noop1, noop1, noop1, noop1, noop1, {}, {}, { _, _ -> }, {},
            { _, _, _ -> }, { _, _ -> }, {}, { _, _ -> }, { _, _ -> }, { _, _ -> }
        )
        rule.setContent {
            LerNetTheme {
                Box(Modifier.fillMaxSize().instrumentDesk()) {
                    ModalDrawerSheet { ConfigDrawer(profiles, groups, "nl", emptyMap(), actions) }
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        shot("android-drawer")
    }

    private fun SemanticsNodeInteraction.assertExistsCompat() {
        assertExists()
    }
}
