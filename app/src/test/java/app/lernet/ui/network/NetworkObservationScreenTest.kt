package app.lernet.ui.network

import android.app.Application
import android.content.ClipboardManager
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
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.LightGuide
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkObservationScreenTest : NetworkReportFixture() {
    @Test fun tableShowsParametersAndDataTabKeepsEvidenceWithoutAnEngine() {
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = snapshot),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = snapshot),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = odd),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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
                    NetworkObservationScreen(
                        state,
                        {},
                        actions = ObservationActions(
                            onRefresh = {},
                            onCheckIp = { error("No network check requested") },
                            onExport = {},
                        ),
                    )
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
                NetworkObservationScreen(
                    state,
                    {},
                    actions = ObservationActions(
                        onRefresh = {
                            refreshes++
                            state = state.copy(snapshot = snapshot)
                        },
                        onCheckIp = {},
                        onExport = {},
                    ),
                )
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
                    NetworkObservationUiState(snapshot = live),
                    {},
                    actions = ObservationActions(
                        onRefresh = { error("refresh") },
                        onCheckIp = { error("ip") },
                        onExport = {},
                    ),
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

    @Test fun refreshRetainsTheSelectedCategoryAndOffersAnExitFromAnEmptyGroup() {
        val fact = NetworkFinding("fact", "Доступен адрес", "Из текущего снимка", FindingKind.FACT, listOf("dns"))
        val conflict = fact.copy(code = "conflict", title = "Два пути", kind = FindingKind.POTENTIAL_CONFLICT)
        var state by mutableStateOf(NetworkObservationUiState(snapshot = snapshot.copy(findings = listOf(fact, conflict))))
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    state,
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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

    @Test fun fullEvidenceOpensInBatchesAndStillLetsMeInspectTheLastSource() {
        val source = snapshot.sources.first { it.id == "dns" }
        val finding = NetworkFinding(
            "many", "Много записей DNS", "Из текущего снимка", FindingKind.FACT,
            sourceIds = listOf("dns"), reason = "Записи сервера", impact = "Разрешение адреса",
            relatedItems = (1..13).map { EvidenceRow("row-$it", "Сервер № $it", mapOf("Адрес" to "192.0.2.$it")) }
        )
        val sample = snapshot.copy(findings = listOf(finding))
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = sample),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = sample),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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
                    NetworkObservationScreen(
                        NetworkObservationUiState(snapshot = snapshot),
                        {},
                        actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                    )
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
                    NetworkObservationScreen(
                        NetworkObservationUiState(snapshot = snapshot.copy(sources = listOf(dns))),
                        {},
                        actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                    )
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
        rule.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = sample),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = {}),
                )
            }
        }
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
}
