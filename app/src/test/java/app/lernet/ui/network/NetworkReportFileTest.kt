package app.lernet.ui.network

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.ReportFileReader
import app.lernet.engine.net.observation.ReportFileState
import app.lernet.engine.net.observation.SourceState
import app.lernet.ui.controls.NetworkReportViewer
import app.lernet.ui.controls.ReportFileWindow
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w390dp-h844dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkReportFileTest : NetworkReportFixture() {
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
                    NetworkObservationUiState(snapshot = live),
                    {},
                    actions = ObservationActions(
                        onRefresh = { error("refresh") },
                        onCheckIp = { error("ip") },
                        onExport = { error("export") },
                        onOpenReport = { showing = true },
                    ),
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
                NetworkObservationScreen(
                    state,
                    {},
                    actions = ObservationActions(
                        onRefresh = {
                            state = state.copy(previous = state.snapshot, snapshot = second)
                        },
                        onCheckIp = {},
                        onExport = {},
                        onToggleBaseline = { state = state.copy(anchor = if (state.anchor == null) state.snapshot else null) },
                    ),
                )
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

    @Test fun aChangedExportScopeNeedsANewSavePressEvenAfterRotation() {
        val reports = mutableListOf<ReportContents>()
        val recreation = StateRestorationTester(rule)
        recreation.setContent {
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = snapshot),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = { reports.add(it) }),
                )
            }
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
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = current),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = { files++ }),
                )
            }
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
            LerNetTheme {
                NetworkObservationScreen(
                    NetworkObservationUiState(snapshot = snapshot),
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = { selected = it }),
                )
            }
        }
        rule.onNodeWithTag("report-actions").performTouchInput { click(center) }
        rule.onNodeWithText("Состав отчёта и экспорт").performTouchInput { click(center) }
        rule.onNodeWithText("Сведения о соединениях").performClick()
        capture("android-network-export.png", dialog = true)
        rule.onNodeWithText("Сохранить в файл").performClick()
        rule.runOnIdle { assertThat(selected).isEqualTo(ReportContents(connections = true)) }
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
                    {},
                    actions = ObservationActions(onRefresh = {}, onCheckIp = {}, onExport = { saved = it }),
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
}
