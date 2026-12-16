package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.SourceState
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.NetworkReportViewer
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

internal class NetworkObservationRenderTest : NetworkReportFixture() {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun twoProcessesWithTheSameNameHaveSeparatePathsInTheSnapshot() {
        val base = fixtureSnapshot()
        val rows = listOf("Офис", "Дома").mapIndexed { index, folder ->
            EvidenceRow(
                "client-$index", "Редактор.exe · PID ${600 + index}",
                linkedMapOf(
                    "ExecutablePath" to """\\fixture\$folder\Редактор.exe""",
                    "ProcessId" to (600 + index).toString()
                )
            )
        }
        val programs = ObservationSource("processes", "Программы и родители", "Тестовый снимок", rows = rows)
        val snapshot = base.copy(sources = listOf(programs))
        val scene = ImageComposeScene(670, 720) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    DesktopReport(snapshot, previous = null, busy = false, error = null),
                    DesktopReportActions(onRefresh = {}, onExport = {}),
                    DesktopAddressReading(onProbe = {}, probeResult = null),
                    DesktopTraceReading(
                        onStartTrace = {},
                        onStopTrace = {},
                        traceRunning = false,
                        traceStatus = "",
                    ),
                )
            }
        }
        try {
            pumpFrames(scene)
            selectPage(scene, "APPS")
            val output = File("build/observation-previews").apply { mkdirs() }
            saveFrame(scene, File(output, "network-programs.png"))
            rows.forEachIndexed { index, row ->
                clickTag(scene, "network-row-${row.id}", scroll = true)
                assertText(scene, row.fields.getValue("ExecutablePath"))
                if (index == 1) saveFrame(scene, File(output, "network-program-path.png"))
                clickText(scene, "К записям")
            }
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun theLastDnsRecordUsesTheWholeViewportAtLargeType() {
        val base = fixtureSnapshot()
        val dns = base.sources.first { it.id == "dns" }.copy(
            rows = (1..180).map {
                EvidenceRow("row-$it", "DNS · интерфейс $it", mapOf("ServerAddresses" to "192.0.2.$it"))
            }
        )
        val scene = ImageComposeScene(670, 520) {
            InstrumentAppearance(150, true) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    DesktopNetworkObservation(
                        DesktopReport(
                            base.copy(sources = listOf(dns)),
                            previous = null,
                            busy = false,
                            error = null,
                        ),
                        DesktopReportActions(onRefresh = {}, onExport = {}),
                        DesktopAddressReading(onProbe = {}, probeResult = null),
                        DesktopTraceReading(
                            onStartTrace = {},
                            onStopTrace = {},
                            traceRunning = false,
                            traceStatus = "",
                        ),
                    )
                }
            }
        }
        try {
            pumpFrames(scene)
            selectPage(scene, "DNS")
            val page = allNodes(scene).single { tag(it) == "report_pages" }
            assertTrue(page.boundsInRoot.height >= 515f)
            // Start near the bottom, then use ordinary viewport-sized scrolling to reach the final record.
            checkNotNull(page.config[SemanticsActions.ScrollToIndex].action).invoke(dns.rows.lastIndex)
            pumpFrames(scene)
            val viewport = page.boundsInRoot
            fun atEnd(): Boolean {
                val nodes = allNodes(scene)
                val last = nodes.singleOrNull { tag(it) == "network-row-row-180" }?.boundsInRoot ?: return false
                val menuVisible = nodes.filter { tag(it) == "network-menu" }.map { it.boundsInRoot }
                    .any { it.width > 0f && it.height > 0f && it.overlaps(viewport) }
                return last.width > 0f && last.height > 0f && last.top >= viewport.top && last.bottom <= viewport.bottom && !menuVisible
            }
            var remaining = 10
            while (!atEnd() && remaining-- > 0) {
                checkNotNull(page.config[SemanticsActions.ScrollBy].action).invoke(0f, viewport.height)
                pumpFrames(scene)
            }
            val visibleTags = allNodes(scene).filter { node ->
                val bounds = node.boundsInRoot
                tag(node) != null && bounds.width > 0 && bounds.height > 0 && bounds.overlaps(viewport)
            }.joinToString { "${tag(it)}@${it.boundsInRoot}" }
            assertTrue("Final DNS row should be visible in $viewport. Visible controls: $visibleTags", atEnd())
            assertTrue(allNodes(scene).count { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) } == 1)
            saveFrame(scene, File("build/observation-previews/network-large-type-last.png"))
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun returningFromASourceKeepsItsPositionInALongDirectory() {
        val snapshot = fixtureSnapshot().copy(
            sources = List(52) { index ->
                ObservationSource("fixture-$index", "Источник $index", "Управляемый снимок", rows = listOf(EvidenceRow("entry", "Запись")))
            }
        )
        val scene = ImageComposeScene(690, 800, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors) {
                DesktopNetworkObservation(
                    DesktopReport(snapshot, previous = null, busy = false, error = null),
                    DesktopReportActions(onRefresh = {}, onExport = {}),
                    DesktopAddressReading(onProbe = {}, probeResult = null),
                    DesktopTraceReading(
                        onStartTrace = {},
                        onStopTrace = {},
                        traceRunning = false,
                        traceStatus = "",
                    ),
                )
            }
        }
        try {
            pumpFrames(scene)
            selectPage(scene, "ALL")
            val list = allNodes(scene).single { tag(it) == "report_pages" }
            val index = list.config[SemanticsProperties.IndexForKey]("source:fixture-38")
            list.config[SemanticsActions.ScrollToIndex].action!!.invoke(index)
            pumpFrames(scene)
            val row = "network-source-fixture-38"
            val before = allNodes(scene).single { tag(it) == row }.boundsInRoot.top
            saveFrame(scene, File("build/observation-previews/network-all.png"))
            clickTag(scene, row)
            clickText(scene, "К источникам раздела")
            val after = allNodes(scene).single { tag(it) == row }.boundsInRoot.top
            assertTrue("Source returned at $after, previously $before", abs(after - before) <= 1f)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun offlineFileUsesItsOwnBaselineAndNeverComparesDifferentPlatforms() {
        val before = fixtureSnapshot()
        val file = before.copy(
            id = "new", finishedAt = before.finishedAt + 5_000, baseline = before,
            sources = before.sources.map { if (it.id == "dns") it.copy(rows = emptyList(), state = SourceState.EMPTY) else it },
            diagnosticLog = listOf("Изолированный замер")
        )
        var closed = false
        val scene = ImageComposeScene(width = 820, height = 870) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                NetworkReportViewer(file, before.copy(platform = "Android")) { closed = true }
            }
        }
        try {
            pumpFrames(scene)
            assertTrue(allNodes(scene).none { tag(it) == "report-file-NOW" })
            clickTag(scene, "report-file-CHANGES")
            assertText(scene, "Убрано")
            File("build/observation-previews").mkdirs()
            saveFrame(scene, File("build/observation-previews/network-report-file.png"))
            clickTag(scene, "report-file-LOG")
            assertText(scene, "Изолированный замер")
            clickTag(scene, "report-file-close")
            assertTrue(closed)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun renderPinnedBeforeAndAfterWithoutOpeningApplication() {
        File("build/observation-previews").mkdirs()
        val before = fixtureSnapshot()
        val after = before
            .copy(
                finishedAt = before.finishedAt + 60_000, adapters = before.adapters.map { it.copy(dns = listOf("127.0.0.1")) },
                sources = before.sources.map {
                    if (it.id == "dns") {
                        it.copy(
                            rows = it.rows.map { row -> row.copy(fields = row.fields + ("ServerAddresses" to "127.0.0.1")) }
                        )
                    } else {
                        it
                    }
                }
            )
        for (width in listOf(1240, 560)) {
            val scene = ImageComposeScene(width = width, height = 900) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    DesktopNetworkObservation(
                        DesktopReport(
                            after,
                            previous = before,
                            busy = false,
                            error = null,
                            baselinePinned = true,
                        ),
                        DesktopReportActions(onRefresh = {}, onExport = {}, onPinBaseline = {}),
                        DesktopAddressReading(onProbe = {}, probeResult = null),
                        DesktopTraceReading(
                            onStartTrace = {},
                            onStopTrace = {},
                            traceRunning = false,
                            traceStatus = "",
                        ),
                    )
                }
            }
            try {
                pumpFrames(scene)
                selectPage(scene, "CHANGES")
                assertText(scene, "Что поменялось?")
                assertText(scene, "Открепить")
                assertText(scene, "Что стоит проверить")
                saveFrame(scene, File("build/observation-previews/network-$width-comparison.png"))
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun aRefreshKeepsTheFilterVisibleAndAllEvidenceIsReachable() {
        val fact = NetworkFinding(
            "fact", "Доступен адрес", "Из текущего снимка", FindingKind.FACT,
            sourceIds = listOf("dns"), evidence = (1..15).map { "Запись №$it · 192.0.2.$it" }
        )
        val issue = fact.copy(code = "issue", title = "Два пути", kind = FindingKind.POTENTIAL_CONFLICT)
        val snapshot = mutableStateOf(fixtureSnapshot().copy(findings = listOf(fact, issue)))
        val destination = File("build/observation-previews").apply { mkdirs() }
        val scene = ImageComposeScene(620, 860) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    DesktopReport(snapshot.value, previous = null, busy = false, error = null),
                    DesktopReportActions(onRefresh = {}, onExport = {}),
                    DesktopAddressReading(onProbe = {}, probeResult = null),
                    DesktopTraceReading(
                        onStartTrace = {},
                        onStopTrace = {},
                        traceRunning = false,
                        traceStatus = "",
                    ),
                )
            }
        }
        try {
            pumpFrames(scene)
            clickTag(scene, "report-finding-POTENTIAL_CONFLICT", scroll = true)
            assertText(scene, issue.title)
            assertTrue(allNodes(scene).none { tag(it) == "network-finding-fact" })
            assertTrue(
                allNodes(scene).first { tag(it) == "report-finding-INSUFFICIENT_DATA" }
                    .config.contains(SemanticsProperties.Disabled)
            )
            snapshot.value = snapshot.value.copy(id = "next", findings = listOf(fact))
            pumpFrames(scene)
            assertText(scene, "В этой группе нет наблюдений")
            saveFrame(scene, File(destination, "network-filter-after-refresh.png"))
            clickTag(scene, "report-finding-reset")
            clickTag(scene, "network-finding-fact", scroll = true)
            assertText(scene, "Ещё 8")
            clickTag(scene, "report-finding-more")
            assertText(scene, "Ещё 3")
            clickTag(scene, "report-finding-more")
            assertText(scene, "192.0.2.15")
            assertTrue(allNodes(scene).none { tag(it) == "report-finding-more" })
            clickTag(scene, "report-source-dns", scroll = true)
            assertText(scene, "DNS-серверы")
        } finally {
            scene.close()
        }
    }
}
