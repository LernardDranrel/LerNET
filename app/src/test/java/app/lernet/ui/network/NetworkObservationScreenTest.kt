package app.lernet.ui.network

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToIndex
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.ui.theme.LerNetTheme
import com.google.common.truth.Truth.assertThat
import java.io.File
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
        listOf(AndroidNetworkRecord("fixture-wifi", "wlan0", listOf("Wi-Fi"), true, true, true, false, false,
            listOf("192.0.2.10/24"), listOf("1.1.1.1"), listOf("0.0.0.0/0" to "192.0.2.1"), 1500, "Не указан", "Активен"))
    }.collect { 1000L }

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
            listOf(AndroidNetworkRecord("fixture-wifi", "wlan0", listOf("Wi-Fi"), true, true, true, false, false,
                listOf("192.0.2.10/24"), listOf("192.0.2.1"), listOf("0.0.0.0/0" to "192.0.2.1"), 1400, "192.0.2.5:3128", "Активен"))
        }.collect { 1000L }
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = odd), {}, {}, {}, {}) } }
        rule.onNodeWithText("Значений вне обычного диапазона · 2").assertIsDisplayed()
        capture("android-network-unusual.png")
        rule.onNodeWithTag("report-actions").performTouchInput { click(center) }
        rule.onNodeWithText("Скопировать всё").performTouchInput { click(center) }
        rule.runOnIdle {
            val clip = rule.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip
            val text = clip?.getItemAt(0)?.text?.toString().orEmpty()
            assertThat(text).contains("MTU: 1400 байт (обычно: 1500) — необычно")
            assertThat(text).contains("HTTP-прокси сети: 192.0.2.5:3128")
        }
    }

    @Test fun firstReadingHasOneRefreshActionAndLosingTheViewedSourceReturnsToFindings() {
        var refreshes = 0
        var state by mutableStateOf(NetworkObservationUiState())
        rule.setContent { LerNetTheme { NetworkObservationScreen(state, {}, { refreshes++; state = state.copy(snapshot = snapshot) }, {}, {}) } }
        rule.onNodeWithTag("report-actions").assertDoesNotExist()
        rule.onNodeWithText("Прочитать настройки").performTouchInput { click(center) }
        rule.runOnIdle { assertThat(refreshes).isEqualTo(1) }
        openPage("source-dns")
        rule.onNodeWithTag("network-guide-dns").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(snapshot = snapshot.copy(sources = snapshot.sources.filterNot { it.id == "dns" })) }
        rule.onNodeWithTag("network-guide-dns").assertDoesNotExist()
        rule.onNodeWithText("Выводы").assertIsDisplayed()
    }

    @Test fun externalObserverIsContactedOnlyAfterExplicitConfirmation() {
        var checks = 0
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, { checks++ }, {}) } }
        // This item starts outside LazyColumn's composed viewport. Find it through the list,
        // then interact with the actual button; no callback bypasses the confirmation dialog.
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Проверить внешний IP"))
        rule.onNodeWithText("Проверить внешний IP").performScrollTo().performClick()
        rule.onNodeWithText("Проверить внешний IP?").assertIsDisplayed()
        rule.runOnIdle { assertThat(checks).isEqualTo(0) }
        rule.onNodeWithText("Проверить", substring = false).performClick()
        rule.runOnIdle { assertThat(checks).isEqualTo(1) }
    }

    @Test fun hiddenWifiNameOffersLocationOnlyByButton() {
        var asks = 0
        val withRadio = AndroidNetworkCollector(radioReader = { AndroidRadio(wifi = true, rssiDbm = -60, frequencyMhz = 2437) }) { emptyList() }.collect { 1000L }
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = withRadio), {}, {}, {}, {}, onAllowLocation = { asks++ }) } }
        rule.runOnIdle { assertThat(asks).isEqualTo(0) }
        rule.onNodeWithTag("report_pages").performScrollToNode(hasText("Разрешить, чтобы видеть имя Wi-Fi"))
        rule.onNodeWithText("Разрешить, чтобы видеть имя Wi-Fi").performClick()
        rule.runOnIdle { assertThat(asks).isEqualTo(1) }
    }

    @Test fun exportSelectsConnectionEvidenceBeforeOpeningTheFilePicker() {
        var selected: app.lernet.engine.net.observation.ReportContents? = null
        rule.setContent { LerNetTheme { NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot), {}, {}, {}, { selected = it }) } }
        rule.onNodeWithTag("report-actions").performTouchInput { click(center) }
        rule.onNodeWithText("Состав отчёта и экспорт").performTouchInput { click(center) }
        rule.onNodeWithText("Сведения о соединениях").performClick()
        capture("android-network-export.png", dialog = true)
        rule.onNodeWithText("Сохранить в файл").performClick()
        rule.runOnIdle { assertThat(selected).isEqualTo(app.lernet.engine.net.observation.ReportContents(connections = true)) }
    }

    @Test fun evidenceSheetReturnsToTheSelectedFindingInALongIndexAndOpensItsSource() {
        val selected = snapshot.findings.first { finding -> finding.sourceIds.any { id -> snapshot.sources.any { it.id == id } } }
        val findings = (1..28).map { number ->
            if (number == 20) selected else NetworkFinding("fixture-$number", "Наблюдение $number", "Из текущего снимка", FindingKind.FACT,
                sourceIds = listOf("dns"), reason = "Запись $number", impact = "Разрешение адреса")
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

    @Test fun longDnsSourceScrollsAsOnePageAtLargeType() {
        val dns = snapshot.sources.first { it.id == "dns" }.copy(rows = (1..180).map {
            app.lernet.engine.net.observation.EvidenceRow("row-$it", "Интерфейс $it", mapOf("DNS" to "192.0.2.$it"))
        })
        rule.setContent { LerNetTheme { app.lernet.ui.controls.InstrumentAppearance(150, true) {
            NetworkObservationScreen(NetworkObservationUiState(snapshot = snapshot.copy(sources = listOf(dns))), {}, {}, {}, {})
        } } }
        rule.onNodeWithTag("report-chapter-Путь").performTouchInput { click(center) }
        val page = rule.onNodeWithTag("report_pages")
        page.performScrollToNode(hasTestTag("network-row-row-180"))
        val row = rule.onNodeWithTag("network-row-row-180")
        row.assertIsDisplayed()
        capture("android-network-large-type-last.png")
        row.performClick()
        rule.onNodeWithText("192.0.2.180").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("К записям").performClick()
        row.assertIsDisplayed()
    }

    private fun openPage(id: String, frame: String? = null) {
        val chapter = if (id.startsWith("source-") && id != "sources") "Путь" else "История"
        rule.onNodeWithTag("report-chapter-$chapter").performTouchInput { click(center) }
        frame?.let { capture(it, dialog = true) }
        rule.onNodeWithTag("report-page-$id").assertIsDisplayed().performTouchInput { click(center) }
    }

    private fun capture(name: String, dialog: Boolean = false) {
        val file = File("build/reports/ui/$name")
        file.parentFile?.mkdirs()
        rule.runOnIdle {
            val view = if (dialog) android.view.inspector.WindowInspector.getGlobalWindowViews().last {
                it.isShown && it.width > 0 && it.height > 0 && it !== rule.activity.window.decorView
            } else rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }
}
