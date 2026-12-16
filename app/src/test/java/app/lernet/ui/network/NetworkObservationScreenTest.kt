package app.lernet.ui.network

import android.app.Application
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.config.net.AppTraffic
import app.lernet.engine.net.LocalAsn
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.ReportFileReader
import app.lernet.engine.net.observation.ReportFileState
import app.lernet.engine.net.observation.SourceState
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.IpCheckPath
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.controls.NetworkReportViewer
import app.lernet.ui.controls.ReportFileWindow
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Detached Compose fixture: no LerNetApp, engine, collector, VPN or live network calls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkObservationScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val snapshot = AndroidNetworkCollector {
        listOf(
            AndroidNetworkRecord(
                "fixture-wifi", "wlan0", listOf("Wi-Fi"), true, true, true, false, false,
                listOf("192.0.2.10/24"), listOf("1.1.1.1"), listOf(AndroidRoute("0.0.0.0/0", "192.0.2.1", 1)), 1500, "Не указан", "Активен"
            )
        )
    }.collect { 1000L }

    @Test fun offlineReportCanBeReadComparedAndClosedWithoutChangingTheLiveSnapshot() {
        fun shot(id: String, time: Long, address: String) = snapshot.copy(
            id = id, startedAt = time, finishedAt = time,
            sources = listOf(
                ObservationSource(
                    "dns", "Домашний DNS", "",
                    rows = listOf(
                        EvidenceRow("wifi", "Домашняя сеть", mapOf("ServerAddresses" to address))
                    )
                )
            ),
            findings = emptyList()
        )
        val file = shot("second", 90_000, "192.0.2.6").copy(baseline = shot("first", 30_000, "192.0.2.5"))
        val live = shot("third", 91_000, "192.0.2.7")
        var showing by mutableStateOf(false)
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = live), {}, { error("refresh") }, { error("ip") },
                    { error("export") }, onOpenReport = { showing = true }
                )
                if (showing) NetworkReportViewer(file, live) { showing = false }
            }
        }
        rule.onNodeWithTag("report-actions").performClick()
        rule.onNodeWithTag("network-file-open").performClick()
        rule.onNodeWithTag("file-source-dns").performScrollTo().performClick()
        rule.onNodeWithText("Домашняя сеть").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("report-file-close").performClick()
        rule.onNodeWithTag("report-file-CHANGES").performScrollTo().performClick()
        rule.onNodeWithText("192.0.2.5 → 192.0.2.6").performScrollTo().assertIsDisplayed()
        capture("android-network-file.png", dialog = true)
        rule.onNodeWithTag("report-file-list").performScrollToIndex(0)
        rule.onNodeWithTag("report-file-NOW").performScrollTo().performClick()
        rule.onNodeWithText("192.0.2.6 → 192.0.2.7").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("report-file-close").performClick()
        rule.onNodeWithTag("report-file").assertDoesNotExist()
        rule.onNodeWithText("Анализ сети").assertIsDisplayed()
    }

    @Test fun comparePinnedPairSearchByOldValueAndInspectBothRowsWithoutConnecting() {
        val dns = ObservationSource(
            "dns", "Серверы DNS", "",
            rows = listOf(
                EvidenceRow("wifi", "Домашняя сеть", mapOf("ServerAddresses" to "192.0.2.100")),
                EvidenceRow("lan", "Проводная сеть", mapOf("ServerAddresses" to "192.0.2.200"))
            )
        )
        val first = snapshot.copy(id = "s1", sources = listOf(dns))
        val second = first.copy(
            id = "s2", finishedAt = 91_000L,
            sources = listOf(
                dns.copy(rows = listOf(EvidenceRow("wifi", "Домашняя сеть", mapOf("ServerAddresses" to "192.0.2.5"))))
            )
        )
        var state by mutableStateOf(NetworkObservationUiState(snapshot = first))
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(state, {}, {
                    state = state.copy(previous = state.snapshot, snapshot = second)
                }, {}, {}, onToggleBaseline = { state = state.copy(anchor = if (state.anchor == null) state.snapshot else null) })
            }
        }
        openPage("history")
        rule.onNodeWithTag("comparison-pin").performScrollTo().performClick()
        rule.onNodeWithTag("comparison-refresh").performScrollTo().performClick()
        rule.onNodeWithText("Открепить").assertIsDisplayed()
        capture("android-network-pinned-pair.png")
        val list = rule.onNodeWithTag("report_pages")
        list.performScrollToNode(hasTestTag("change-search"))
        rule.onNodeWithTag("change-search").performTextInput("нет совпадений")
        list.performScrollToNode(hasTestTag("comparison-filter-GONE"))
        rule.onNodeWithTag("comparison-filter-GONE").performClick()
        list.performScrollToNode(hasText("Показать все изменения"))
        rule.onNodeWithText("Показать все изменения").performClick()
        list.performScrollToNode(hasTestTag("network-change-1"))
        rule.onNodeWithTag("network-change-1").assertExists()
        list.performScrollToNode(hasTestTag("change-search"))
        rule.onNodeWithTag("change-search").performTextInput("192.0.2.100")
        list.performScrollToNode(hasTestTag("network-change-0"))
        rule.onNodeWithTag("network-change-0").performClick()
        rule.onNode(hasText("192.0.2.100") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        rule.onNodeWithText("192.0.2.5").assertIsDisplayed()
        capture("android-network-before-after.png", dialog = true)
        rule.onNodeWithText("К изменениям").performClick()
        list.performScrollToNode(hasTestTag("comparison-pin"))
        rule.onNodeWithTag("comparison-pin").performClick()
        rule.runOnIdle { assertThat(state.anchor).isNull() }
    }

    @Test fun tableShowsParametersAndDataTabKeepsEvidenceWithoutAnEngine() {
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, {}, {}) } }
        rule.onNodeWithText("Анализ сети").assertIsDisplayed()
        rule.onNodeWithText("Параметры видимых сетей").assertIsDisplayed()
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("192.0.2.10/24"))
        rule.onNodeWithText("192.0.2.10/24").performScrollTo().assertIsDisplayed()
        capture("android-network-overview.png")
        openPage("source-dns", "android-network-index.png")
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("wlan0"))
        rule.onNodeWithText("wlan0").performScrollTo().performClick()
        rule.onNodeWithText("1.1.1.1").performScrollTo().assertIsDisplayed()
        capture("android-dns-record.png", dialog = true)
        rule.onNodeWithText("К записям").performClick()
        capture("android-network-dns-explanation.png")
        openPage("history")
        rule.onNodeWithText("Нужны два снимка.", substring = true).assertIsDisplayed()
        capture("android-network-changes.png")
    }

    @Test fun lookupInLinkPropertiesDoesNotClaimAndroidWillUseTheObservedRoute() {
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, {}, {}) } }
        openPage("source-routes")
        val list = rule.onNodeWithTag("report_pages")
        list.performScrollToNode(hasTestTag("snapshot_dns_example"))
        rule.onNodeWithTag("snapshot_dns_example").performScrollTo().performClick()
        rule.onNodeWithTag("snapshot_run").performScrollTo().performClick()
        list.performScrollToNode(hasTestTag("path_reason_0"))
        rule.onNodeWithText("Совпадение по адресу").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Приоритет по таблице").assertDoesNotExist()
        capture("android-network-route-lookup.png")
    }

    @Test fun unusualValuesAreCountedAndCopiedAsText() {
        val odd = AndroidNetworkCollector {
            listOf(
                AndroidNetworkRecord(
                    "fixture-wifi", "wlan0", listOf("Wi-Fi"), true, true, true, false, false,
                    listOf("192.0.2.10/24"),
                    listOf("192.0.2.1"), listOf(AndroidRoute("0.0.0.0/0", "192.0.2.1", 1)), 1400, "192.0.2.5:3128", "Активен"
                )
            )
        }.collect { 1000L }
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = odd), {}, {}, {}, {}) } }
        rule.onNodeWithText("Значений вне обычного диапазона · 2").assertIsDisplayed()
        capture("android-network-unusual.png")
        rule.onNodeWithTag("report-actions").performTouchInput { click(center) }
        rule.onNodeWithText("Скопировать таблицу").performTouchInput { click(center) }
        rule.runOnIdle {
            val clip = rule.activity.getSystemService(ClipboardManager::class.java).primaryClip
            assertThat(clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE")).isTrue()
            val text = clip?.getItemAt(0)?.text?.toString().orEmpty()
            assertThat(text).contains("MTU: 1400 байт (обычно: 1500) — необычно")
            assertThat(text).contains("HTTP-прокси сети: 192.0.2.5:3128")
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aSlowSnapshotNeverMovesAChapterUnderTheUsersFinger() {
        var state by mutableStateOf(NetworkObservationUiState(collecting = true))
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    NetworkObservationScreen(state, {}, {}, { error("No network check requested") }, {})
                }
            }
        }
        fun tab(name: String) = rule.onNodeWithTag("report-chapter-$name")
        fun positions() = listOf("Выводы", "Путь", "Устройство", "История").associateWith {
            tab(it).assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        }
        val collecting = positions()
        tab("Путь").assertIsNotEnabled().performTouchInput { click(center) }
        tab("Устройство").assertIsNotEnabled()
        tab("История").assertIsEnabled()
        rule.onNodeWithTag("report-page-source-dns").assertDoesNotExist()
        capture("android-network-collecting-150.png")
        rule.runOnIdle { state = NetworkObservationUiState(snapshot = snapshot) }
        assertThat(positions()).isEqualTo(collecting)
        tab("Путь").assertIsEnabled()
        tab("Устройство").assertIsEnabled()
        rule.runOnIdle { state = state.copy(collecting = true) }
        assertThat(positions()).isEqualTo(collecting)
        openPage("source-dns")
        rule.onNodeWithTag("network-source-query").assertIsDisplayed()
    }

    @Test fun firstReadingHasOneRefreshActionAndLosingTheViewedSourceReturnsToFindings() {
        var refreshes = 0
        var state by mutableStateOf(NetworkObservationUiState())
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(state, {}, {
                    refreshes++
                    state = state.copy(snapshot = snapshot)
                }, {}, {})
            }
        }
        rule.onNodeWithTag("report-actions").assertDoesNotExist()
        rule.onNodeWithText("Прочитать настройки").performTouchInput { click(center) }
        rule.runOnIdle { assertThat(refreshes).isEqualTo(1) }
        openPage("source-dns")
        rule.onNodeWithTag("network-guide-dns").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(snapshot = snapshot.copy(sources = snapshot.sources.filterNot { it.id == "dns" })) }
        rule.onNodeWithTag("network-guide-dns").assertDoesNotExist()
        rule.onNodeWithText("Выводы").assertIsDisplayed()
    }

    @Test fun changingRulesInvalidatesEvenAnOpenConfirmationOnTheSameSystemTunnel() {
        val handover = AppTraffic.Handover()
        AppTraffic.set(AppTraffic.Route.Direct)
        var checks = 0
        try {
            handover.begin()
            handover.ready()
            rule.setContent {
                LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, { checks++ }, {}) }
            }
            rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("По правилам Эксперта").assertIsDisplayed()
            rule.onNodeWithText("Проверить").assertIsEnabled()
            capture("android-network-ip-policy.png", dialog = true)
            rule.runOnIdle { handover.revised() }
            rule.onNodeWithText("Проверить").assertIsNotEnabled()
            rule.onNodeWithText("Отмена").performClick()
            rule.runOnIdle { assertThat(checks).isEqualTo(0) }
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("Проверить").assertIsEnabled().performClick()
            rule.runOnIdle { assertThat(checks).isEqualTo(1) }
        } finally {
            handover.finish()
        }
    }

    @Test fun aNewNetworkRequiresNewConsentEvenAfterReturningToTheSamePath() {
        AppTraffic.set(AppTraffic.Route.Direct)
        var checks = 0
        try {
            rule.setContent {
                LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, { checks++ }, {}) }
            }
            rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("Проверить").assertIsEnabled()
            rule.runOnIdle {
                AppTraffic.set(AppTraffic.Route.Closed)
                AppTraffic.set(AppTraffic.Route.Direct)
            }
            rule.onNodeWithText("Проверить").assertIsNotEnabled()
            capture("android-network-ip-changed.png", dialog = true)
            rule.onNodeWithText("Отмена").performClick()
            rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
            rule.onNodeWithText("Проверить").assertIsEnabled().performClick()
            rule.runOnIdle { assertThat(checks).isEqualTo(1) }
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @Test fun fileCanCompareAgainstALateSnapshotButDoesNotRewriteAnOpenComparison() {
        fun shot(name: String, time: Long, address: String) = snapshot.copy(
            id = name, startedAt = time, finishedAt = time,
            sources = listOf(
                ObservationSource(
                    "dns", "Домашний DNS", "",
                    rows = listOf(
                        EvidenceRow("wifi", "Домашняя сеть", mapOf("ServerAddresses" to address))
                    )
                )
            ),
            findings = emptyList()
        )
        val file = shot("file", 100, "192.0.2.1")
        var live by mutableStateOf<NetworkSnapshot?>(null)
        rule.setContent { LerNetTheme { NetworkReportViewer(file, live) {} } }
        rule.onNodeWithTag("report-file-NOW").assertDoesNotExist()
        rule.runOnIdle { live = shot("first", 200, "192.0.2.2") }
        rule.onNodeWithTag("report-file-NOW").performScrollTo().performClick()
        rule.runOnIdle { live = shot("newer", 300, "192.0.2.3") }
        rule.onNodeWithText("192.0.2.1 → 192.0.2.2").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("report-file-list").performScrollToIndex(0)
        rule.onNodeWithTag("report-compare-latest").performScrollTo().performClick()
        rule.onNodeWithText("192.0.2.1 → 192.0.2.3").performScrollTo().assertIsDisplayed()
    }

    private fun requestByLabel(text: String) = rule.onNodeWithText(text)
        .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    @Test fun externalObserverIsContactedOnlyAfterExplicitConfirmation() {
        var checks = 0
        rule.setContent {
            LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, { checks++ }, {}) }
        }
        // This item starts outside LazyColumn's composed viewport. Find it through the list,
        // then interact with the actual button; no callback bypasses the confirmation dialog.
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
        rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
        rule.onNodeWithText("Проверить внешний IP?").assertIsDisplayed()
        rule.runOnIdle { assertThat(checks).isEqualTo(0) }
        val cancel = requestByLabel("Отмена")
        val stale = requestByLabel("Проверить")
        rule.runOnIdle {
            check(cancel())
            check(stale())
            assertThat(checks).isEqualTo(0)
        }
        rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
        val approve = requestByLabel("Проверить")
        rule.runOnIdle {
            check(stale())
            assertThat(checks).isEqualTo(0)
            check(approve())
            check(approve())
        }
        rule.runOnIdle { assertThat(checks).isEqualTo(1) }
    }

    @Test fun theExitNetworkHasASnapshotDateAndDisappearsWithTheAddress() {
        val assets = rule.activity.assets
        val network = LocalAsn { assets.open(LocalAsn.FILE_NAME) }.find("8.8.8.8")
        var state by mutableStateOf(
            NetworkObservationUiState(
                snapshot = snapshot, externalIp = "8.8.8.8", countryCode = "US", ipSource = IpCheckPath.LISTENER,
                externalIpAt = 123456L, origin = requireNotNull(network),
            )
        )
        rule.setContent {
            LerNetTheme { NetworkObservationScreen(state, {}, {}, { error("Unexpected lookup") }, {}) }
        }
        val list = rule.onNodeWithTag("report_pages")
        list.performScrollToNode(hasTestTag("observation_exit_network"))
        rule.onNodeWithTag("observation_exit_network").performScrollTo().assertTextContains("AS15169", substring = true)
        rule.onNodeWithTag("observation_exit_network_source").performScrollTo()
            .assertTextContains("IPtoASN · 01.11.2026", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Проверить внешний IP").performScrollTo()
        rule.onNodeWithText("Страна выхода · ", substring = true).assertExists()
        rule.onNodeWithText("United States", substring = true).assertDoesNotExist()
        capture("android-network-exit.png")
        rule.runOnIdle { state = NetworkObservationUiState(snapshot = snapshot) }
        list.performScrollToNode(hasText("Проверить внешний IP"))
        rule.onNodeWithTag("observation_exit_network").assertDoesNotExist()
        rule.onNodeWithTag("observation_exit_network_source").assertDoesNotExist()
    }

    @Test fun chooseAnotherInterfaceFromTheSnapshotByItsDnsAndCopyOnlyThatTable() {
        val selected = ObservedAdapter(
            "vpn-id", 8, "tun8", "VPN",
            up = true, virtual = true, addresses = listOf("fd00::10/128"), dns = listOf("fd00::53")
        )
        val live = snapshot.copy(
            adapters = snapshot.adapters + selected + List(5) {
                selected.copy(
                    id = "eth-$it", index = 20 + it, name = "eth$it", description = "Кабель",
                    up = false, virtual = false, addresses = emptyList(), dns = emptyList()
                )
            }
        )
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = live), {},
                    { error("refresh") }, { error("ip") }, {}
                )
            }
        }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network-interface"))
        rule.onNodeWithTag("network-interface").performScrollTo().performClick()
        rule.onNodeWithTag("network-interface-search").performTextInput("fd00::53")
        rule.onNodeWithText("tun8").assertIsDisplayed()
        capture("android-network-interfaces.png", dialog = true)
        rule.onNodeWithTag("network-interface-choice-0").performClick()
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("fd00::10/128"))
        rule.onNodeWithText("fd00::10/128").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("report-actions").performClick()
        rule.onNodeWithText("Скопировать таблицу").performClick()
        rule.runOnIdle {
            val text = rule.activity.getSystemService(ClipboardManager::class.java).primaryClip
                ?.getItemAt(0)?.text?.toString().orEmpty()
            assertThat(text).contains("fd00::53")
            assertThat(text).doesNotContain("192.0.2.10")
        }
    }

    @Test fun hiddenCellularDetailsOfferAccessOnlyAfterAUserTap() {
        var asks = 0
        val withRadio = AndroidNetworkCollector(radioReader = { AndroidRadio(wifi = false, cellular = true) }) { emptyList() }
            .collect { 1000L }
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = withRadio), {}, {}, {}, {},
                    onAllowPhone = { asks++ }
                )
            }
        }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network_allow_phone"))
        rule.runOnIdle { assertThat(asks).isEqualTo(0) }
        rule.onNodeWithTag("network_allow_phone").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(asks).isEqualTo(1) }
    }

    @Test fun hiddenWifiNameOffersLocationOnlyByButton() {
        var asks = 0
        val withRadio = AndroidNetworkCollector(
            radioReader = { AndroidRadio(wifi = true, rssiDbm = -60, frequencyMhz = 2437) }
        ) { emptyList() }.collect { 1000L }
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(NetworkObservationUiState(snapshot = withRadio), {}, {}, {}, {}, onAllowLocation = { asks++ })
            }
        }
        rule.runOnIdle { assertThat(asks).isEqualTo(0) }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Разрешить, чтобы видеть имя Wi-Fi"))
        rule.onNodeWithText("Разрешить, чтобы видеть имя Wi-Fi").performClick()
        rule.runOnIdle { assertThat(asks).isEqualTo(1) }
    }

    @Test fun wifiSettingsAreOfferedOnlyOnAnExplicitTapAndReflectTheNewReading() {
        fun sample(access: Boolean, location: Boolean, name: String? = null) =
            AndroidNetworkCollector(radioReader = {
                AndroidRadio(wifi = true, ssid = name, locationGranted = access, locationOn = location, frequencyMhz = 5180)
            }) { emptyList() }.collect { 1000L }
        var state by mutableStateOf(NetworkObservationUiState(snapshot = sample(true, false)))
        var requests = 0
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    state, {}, {}, {}, {},
                    onAllowLocation = { requests++ }, onAllowPhone = { error("Phone access") }
                )
            }
        }
        val list = rule.onNodeWithTag("report_pages")
        val tag = "network_allow_location"
        list.performScrollToNode(hasTestTag(tag))
        rule.runOnIdle { assertThat(requests).isEqualTo(0) }
        rule.onNodeWithText("Открыть настройки геолокации").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(requests).isEqualTo(1) }
        openPage("source-wlan")
        list.performScrollToNode(hasTestTag(tag))
        rule.onNodeWithText("Открыть настройки геолокации").performScrollTo().assertIsDisplayed()
        capture("android-network-wifi-location-off.png")
        rule.runOnIdle {
            assertThat(requests).isEqualTo(1)
            state = state.copy(snapshot = sample(false, true))
        }
        list.performScrollToNode(hasTestTag(tag))
        rule.onNodeWithText("Разрешить, чтобы видеть имя Wi-Fi").performScrollTo().performClick()
        rule.runOnIdle {
            assertThat(requests).isEqualTo(2)
            state = state.copy(snapshot = sample(true, true, "Workshop"))
        }
        rule.onNodeWithTag(tag).assertDoesNotExist()
        list.performScrollToNode(hasTestTag("network-row-wifi"))
        rule.onNodeWithTag("network-row-wifi").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Workshop").assertIsDisplayed()
        capture("android-network-wifi-granted.png", dialog = true)
        rule.runOnIdle { assertThat(requests).isEqualTo(2) }
    }

    @Test fun aCellularSourceDoesNotRequestLocationOrPhoneAccessWhenOpened() {
        val sample = AndroidNetworkCollector(radioReader = { AndroidRadio(false, cellular = true) }) { emptyList() }
            .collect { 2000L }
        var requests = 0
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = sample),
                    {}, {}, {}, {}, onAllowPhone = { requests++ }, onAllowLocation = { error("Location") }
                )
            }
        }
        openPage("source-wlan")
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network_allow_phone"))
        rule.runOnIdle { assertThat(requests).isEqualTo(0) }
        rule.onNodeWithTag("network_allow_phone").performScrollTo().assertIsDisplayed().performClick()
        rule.runOnIdle { assertThat(requests).isEqualTo(1) }
    }

    @Test fun aChangedExportScopeNeedsANewSavePressEvenAfterRotation() {
        val reports = mutableListOf<ReportContents>()
        val recreation = StateRestorationTester(rule)
        recreation.setContent {
            LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, {}, { reports.add(it) }) }
        }
        rule.onNodeWithTag("report-actions").performClick()
        rule.onNodeWithText("Состав отчёта и экспорт").performClick()
        val old = requestByLabel("Сохранить в файл")
        val withApps = requestByLabel("Сведения о соединениях")
        val noRoutes = requestByLabel("Системные маршруты")
        rule.runOnIdle {
            check(withApps())
            check(noRoutes())
            check(old())
            assertThat(reports).isEmpty()
        }
        val beforeRotation = requestByLabel("Сохранить в файл")
        recreation.emulateSavedInstanceStateRestore()
        val fresh = requestByLabel("Сохранить в файл")
        rule.runOnIdle {
            check(old())
            check(beforeRotation())
            assertThat(reports).isEmpty()
            check(fresh())
            check(fresh())
            assertThat(reports).containsExactly(ReportContents(routes = false, connections = true))
        }
    }

    @Test fun anOldExportCannotFileAnotherSnapshot() {
        var current by mutableStateOf(snapshot)
        var files = 0
        rule.setContent {
            LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = current), {}, {}, {}, { files++ }) }
        }
        rule.onNodeWithTag("report-actions").performClick()
        rule.onNodeWithText("Состав отчёта и экспорт").performClick()
        val expired = requestByLabel("Сохранить в файл")
        rule.runOnIdle { current = snapshot.copy(id = "fresh") }
        rule.onNodeWithText("Сохранить в файл").assertDoesNotExist()
        rule.runOnIdle {
            check(expired())
            assertThat(files).isEqualTo(0)
        }
    }

    @Test fun exportSelectsConnectionEvidenceBeforeOpeningTheFilePicker() {
        var selected: ReportContents? = null
        rule.setContent {
            LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, {}, { selected = it }) }
        }
        rule.onNodeWithTag("report-actions").performTouchInput { click(center) }
        rule.onNodeWithText("Состав отчёта и экспорт").performTouchInput { click(center) }
        rule.onNodeWithText("Сведения о соединениях").performClick()
        capture("android-network-export.png", dialog = true)
        rule.onNodeWithText("Сохранить в файл").performClick()
        rule.runOnIdle { assertThat(selected).isEqualTo(ReportContents(connections = true)) }
    }

    @Test fun refreshRetainsTheSelectedCategoryAndOffersAnExitFromAnEmptyGroup() {
        val fact = NetworkFinding("fact", "Доступен адрес", "Из текущего снимка", FindingKind.FACT, listOf("dns"))
        val conflict = fact.copy(code = "conflict", title = "Два пути", kind = FindingKind.POTENTIAL_CONFLICT)
        var state by mutableStateOf(NetworkObservationUiState(snapshot = snapshot.copy(findings = listOf(fact, conflict))))
        rule.setContent { LerNetTheme { NetworkObservationScreen(state, {}, {}, {}, {}) } }
        val list = rule.onNodeWithTag("report_pages")
        list.performScrollToNode(hasTestTag("report-finding-POTENTIAL_CONFLICT"))
        rule.onNodeWithTag("report-finding-INSUFFICIENT_DATA").assertIsNotEnabled()
        rule.onNodeWithTag("report-finding-POTENTIAL_CONFLICT").assertIsDisplayed().performClick()
        rule.onNodeWithTag("network-finding-fact").assertDoesNotExist()
        list.performScrollToNode(hasTestTag("network-finding-conflict"))
        capture("android-network-finding-filter.png")
        rule.runOnIdle { state = state.copy(snapshot = snapshot.copy(id = "next", findings = listOf(fact))) }
        list.performScrollToNode(hasTestTag("report-finding-reset"))
        rule.onNodeWithTag("report-finding-reset").assertIsDisplayed().performClick()
        list.performScrollToNode(hasTestTag("network-finding-fact"))
        rule.onNodeWithTag("network-finding-fact").assertIsDisplayed().performClick()
        rule.onNodeWithText("Основания из снимка").assertIsDisplayed()
    }

    @Test fun theFileReaderCanSeparateRepeatedCodesByCategoryWithoutExchangingTheirEvidence() {
        val fact = NetworkFinding(
            "record", "Первый путь", "Из файла", FindingKind.FACT, listOf("dns"),
            evidence = listOf("Первая запись")
        )
        val conflict = fact.copy(
            title = "Второй путь", kind = FindingKind.POTENTIAL_CONFLICT,
            evidence = listOf("Вторая запись")
        )
        val sample = snapshot.copy(findings = listOf(fact, conflict))
        rule.setContent { LerNetTheme { NetworkReportViewer(sample, null) {} } }
        val list = rule.onNodeWithTag("report-file-list")
        list.performScrollToNode(hasTestTag("report-finding-POTENTIAL_CONFLICT"))
        rule.onNodeWithTag("report-finding-POTENTIAL_CONFLICT").assertIsDisplayed().performClick()
        list.performScrollToNode(hasTestTag("network-finding-record"))
        rule.onNodeWithTag("network-finding-record").assertIsDisplayed().performClick()
        rule.onNodeWithText("Вторая запись").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Первая запись").assertDoesNotExist()
        rule.onNodeWithTag("report_finding_close").performClick()
        list.performScrollToNode(hasTestTag("report-finding-FACT"))
        rule.onNodeWithTag("report-finding-FACT").assertIsDisplayed().performClick()
        list.performScrollToNode(hasTestTag("network-finding-record"))
        rule.onNodeWithTag("network-finding-record").assertIsDisplayed().performClick()
        rule.onNodeWithText("Первая запись").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Вторая запись").assertDoesNotExist()
    }

    @Test fun fullEvidenceOpensInBatchesAndStillLetsMeInspectTheLastSource() {
        val source = snapshot.sources.first { it.id == "dns" }
        val finding = NetworkFinding(
            "many", "Много записей DNS", "Из текущего снимка", FindingKind.FACT,
            sourceIds = listOf("dns"), reason = "Записи сервера", impact = "Разрешение адреса",
            relatedItems = (1..13).map { EvidenceRow("row-$it", "Сервер № $it", mapOf("Адрес" to "192.0.2.$it")) }
        )
        val sample = snapshot.copy(findings = listOf(finding))
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = sample), {}, {}, {}, {}) } }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network-finding-many"))
        rule.onNodeWithTag("network-finding-many").performClick()
        rule.onNodeWithText("Сервер № 5").assertDoesNotExist()
        rule.onNodeWithText("Ещё 8").performScrollTo().performClick()
        rule.onNodeWithText("Сервер № 13").assertDoesNotExist()
        rule.onNodeWithText("Ещё 1").performScrollTo().performClick()
        rule.onNodeWithText("192.0.2.13").performScrollTo().assertIsDisplayed()
        val open = rule.onNodeWithTag("report-source-dns").performScrollTo()
        capture("android-finding-last-source.png", dialog = true)
        open.assertIsDisplayed().performClick()
        rule.onNodeWithTag("network-guide-" + source.id).assertIsDisplayed()
    }

    @Test fun evidenceSheetReturnsToTheSelectedFindingInALongIndexAndOpensItsSource() {
        val selected = snapshot.findings.first { finding -> finding.sourceIds.any { id -> snapshot.sources.any { it.id == id } } }
        val findings = (1..28).map { number ->
            if (number == 20) {
                selected
            } else {
                NetworkFinding(
                    "fixture-$number", "Наблюдение $number", "Из текущего снимка", FindingKind.FACT,
                    sourceIds = listOf("dns"), reason = "Запись $number", impact = "Разрешение адреса"
                )
            }
        }
        val sample = snapshot.copy(findings = findings)
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = sample), {}, {}, {}, {}) } }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasTestTag("network-finding-${selected.code}"))
        val row = rule.onNodeWithTag("network-finding-${selected.code}")
        row.assertIsDisplayed().performClick()
        rule.onNodeWithText("Основания из снимка").assertIsDisplayed()
        capture("android-finding-sheet.png", dialog = true)
        rule.onNodeWithTag("report_finding_close").performClick()
        row.assertIsDisplayed().performClick()
        val source = sample.sources.first { it.id in selected.sourceIds }
        rule.onNodeWithTag("report-source-${source.id}").performScrollTo().performClick()
        rule.onNodeWithTag("network-guide-" + source.id).assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        row.assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp-xhdpi")
    fun aLargeChapterNameDoesNotSplitTheWordOrMoveItsMenuToAnotherTab() {
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, {}, {})
                }
            }
        }
        capture("android-network-chapters-150.png")
        for (page in listOf("Выводы", "Путь", "Устройство", "История")) {
            val layouts = mutableListOf<TextLayoutResult>()
            rule.onNode(hasText(page) and hasAnyAncestor(hasTestTag("report-index")), useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertThat(layouts.single().lineCount).isEqualTo(1)
            assertThat(layouts.single().isLineEllipsized(0)).isFalse()
        }
        openPage("source-dns")
        rule.onNodeWithTag("network-source-query").assertIsDisplayed()
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("wlan0"))
        rule.onNodeWithText("wlan0").performScrollTo().performClick()
        rule.onNodeWithText("1.1.1.1").performScrollTo().assertIsDisplayed()
    }

    @Test fun longDnsSourceScrollsAsOnePageAtLargeType() {
        val dns = snapshot.sources.first { it.id == "dns" }.copy(
            rows = (1..180).map {
                EvidenceRow("row-$it", "Интерфейс $it", mapOf("DNS" to "192.0.2.$it"))
            }
        )
        rule.setContent {
            LerNetTheme {
                InstrumentAppearance(150, true) {
                    NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot.copy(sources = listOf(dns))), {}, {}, {}, {})
                }
            }
        }
        rule.onNodeWithTag("report-chapter-Путь").performTouchInput { click(center) }
        val page = rule.onNodeWithTag("report_pages")
        page.performScrollToNode(hasTestTag("network-row-row-180"))
        val row = rule.onNodeWithTag("network-row-row-180")
        row.assertIsDisplayed()
        val start = rule.onNodeWithTag("report-chapter-Выводы").fetchSemanticsNode().boundsInWindow
        val next = rule.onNodeWithTag("report-chapter-Путь").fetchSemanticsNode().boundsInWindow
        val gutter = ((start.right + next.left) / 2).toInt()
        // Leave the page bar's one-dp bevel out of the flat area, also on high-density devices.
        val inset = with(rule.density) { 2.dp.roundToPx() }
        capture("android-network-large-type-last.png") { image ->
            for (y in start.top.toInt() + inset until start.bottom.toInt() - inset) {
                assertThat(image.getPixel(gutter, y)).isEqualTo(LightGuide.background.toArgb())
            }
        }
        // An underlying row occupies this gap at the end of the report.
        val header = rule.onNodeWithTag("report-index")
        val strip = header.fetchSemanticsNode().boundsInWindow
        header.performTouchInput { click(Offset(gutter - strip.left, center.y)) }
        rule.onNodeWithText("К записям").assertDoesNotExist()
        row.performClick()
        rule.onNodeWithText("192.0.2.180").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("К записям").performClick()
        row.assertIsDisplayed()
    }

    @Test fun resultReturnsToTheExactSearchAndTheIndexRetainsItsOwnFilter() {
        val dns = ObservationSource(
            "dns", "Серверы DNS", "",
            rows = (1..180).map {
                EvidenceRow("id-$it", "Сеть $it", mapOf("ServerAddresses" to "192.0.2.$it"))
            }
        )
        val sample = snapshot.copy(
            sources = listOf(dns, ObservationSource("links", "Адаптеры", "")),
            findings = listOf(
                NetworkFinding(
                    "report", "Состояние", "Проверка", FindingKind.FACT,
                    sourceIds = listOf("dns"), reason = "Только локальная проверка", nextSteps = listOf("Сверить наклейку")
                )
            )
        )
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = sample), {}, {}, {}, {}) } }
        fun tap(tag: String) = rule.onNodeWithTag(tag).performScrollTo().performClick()
        fun result() {
            rule.waitUntil(5_000) { rule.onAllNodesWithTag("report-hit-0").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("report-hit-0").performScrollTo().assertIsDisplayed()
        }
        fun back() = rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        val search = rule.onNodeWithTag("report_search")
        search.performTextReplacement("192.0.2.1")
        search.performTextReplacement("dns 192.0.2.179")
        result()
        rule.onNodeWithTag("report-hit-1").assertDoesNotExist()
        tap("report-hit-0")
        rule.onNodeWithText("192.0.2.179").assertIsDisplayed()
        capture("android-network-found-record.png", dialog = true)
        rule.onNodeWithTag("report-hit-source").assertIsDisplayed().performClick()
        rule.onNodeWithTag("network-guide-dns").assertIsDisplayed()
        back()
        result()
        search.assertTextContains("dns 192.0.2.179")
        search.performTextReplacement("наклейку")
        result()
        tap("report-hit-0")
        rule.onNodeWithText("Сверить наклейку", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("report-hit-close").assertIsDisplayed().performClick()
        search.performTextReplacement("")
        openPage("sources")
        rule.onNodeWithTag("network_sources_search").performTextReplacement("dns")
        rule.onNodeWithTag("network-source-links").assertDoesNotExist()
        tap("network-source-dns")
        rule.onNodeWithTag("network-source-query").performTextReplacement("192.0.2.178")
        rule.onNodeWithTag("network-row-id-178").assertIsDisplayed()
        back()
        rule.onNodeWithTag("network_sources_search").assertTextContains("dns")
        rule.onNodeWithTag("network-source-links").assertDoesNotExist()
    }

    @Test fun unavailableEvidenceDoesNotBecomeADeletionAndTheFirstFrameCanStayPrivate() {
        val old = ObservationSource(
            "dns", "Серверы DNS", "",
            rows = listOf(
                EvidenceRow("wifi", "Домашняя сеть", mapOf("Адрес" to "192.0.2.15"))
            )
        )
        val first = snapshot.copy(id = "s1", sources = listOf(old))
        val after = first.copy(
            id = "s2", finishedAt = 91_000L,
            sources = listOf(
                old.copy(state = SourceState.ACCESS_DENIED, rows = emptyList())
            )
        )
        var saved: ReportContents? = null
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = after, previous = first),
                    {}, {}, {}, { saved = it }
                )
            }
        }
        openPage("history")
        rule.onNodeWithTag("comparison-gaps").performScrollTo().performClick()
        rule.onNodeWithText("Доступ запрещён", substring = true).performScrollTo().assertIsDisplayed()
        capture("android-network-missing-pair.png", dialog = true)
        rule.onNodeWithText("К сравнению").performClick()
        rule.onNodeWithTag("report-actions").performClick()
        rule.onNodeWithText("Состав отчёта и экспорт").performClick()
        rule.onNodeWithText("Первый снимок и разница").performScrollTo().performClick()
        rule.onNodeWithText("Системные маршруты").performScrollTo().performClick()
        rule.onNodeWithText("Сохранить в файл").performClick()
        rule.runOnIdle { assertThat(saved).isEqualTo(ReportContents(routes = false, comparison = false)) }
    }

    @Test fun closingASlowFileAndFailingTheNextOneDoesNotEchoTheContentsOrLoseTheLocalView() {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val reader = ReportFileReader(scope)
        val wait = CountDownLatch(1)
        try {
            rule.setContent { LerNetTheme { ReportFileWindow(reader, snapshot) } }
            rule.runOnIdle {
                reader.open {
                    wait.await(5, TimeUnit.SECONDS)
                    "private-fixture".byteInputStream()
                }
            }
            rule.onNodeWithText("Читаем отчёт").assertIsDisplayed()
            rule.onNodeWithText("Отмена").performClick()
            wait.countDown()
            rule.runOnIdle { reader.open { "private-fixture".byteInputStream() } }
            rule.waitUntil(5_000) { reader.state.value is ReportFileState.Failed }
            rule.onNodeWithText("Отчёт не открыт").assertIsDisplayed()
            rule.onNodeWithText("private-fixture", substring = true).assertDoesNotExist()
            capture("android-network-file-rejected.png", dialog = true)
            rule.onNodeWithText("К снимку").performClick()
            rule.onNodeWithText("Отчёт не открыт").assertDoesNotExist()
        } finally {
            wait.countDown()
            reader.close()
            scope.coroutineContext[Job]?.cancel()
        }
    }

    private fun openPage(id: String, frame: String? = null) {
        val chapter = if (id.startsWith("source-") && id != "sources") "Путь" else "История"
        rule.onNodeWithTag("report-chapter-$chapter").performTouchInput { click(center) }
        frame?.let { capture(it, dialog = true) }
        rule.onNodeWithTag("report-page-$id").assertIsDisplayed().performTouchInput { click(center) }
    }

    private fun capture(name: String, dialog: Boolean = false, inspect: (Bitmap) -> Unit = {}) {
        val file = File("build/reports/ui/$name")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = if (dialog) {
                WindowInspector.getGlobalWindowViews().last {
                    it.isShown && it.width > 0 && it.height > 0 && it !== rule.activity.window.decorView
                }
            } else {
                rule.activity.window.decorView
            }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            recordFrame(name, view)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            inspect(bitmap)
            bitmap.recycle()
        }
    }
}
