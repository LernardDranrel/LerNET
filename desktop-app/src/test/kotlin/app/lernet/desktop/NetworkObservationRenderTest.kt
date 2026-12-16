package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.net.AppTraffic
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.observation.WindowsObservationTrace
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.FindingKind
import app.lernet.engine.net.observation.NetworkFinding
import app.lernet.engine.net.observation.NetworkObservationAnalysis
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ObservedAdapter
import app.lernet.engine.net.observation.ObservedRoute
import app.lernet.engine.net.observation.ReportContents
import app.lernet.engine.net.observation.SourceState
import app.lernet.review.recordFrame
import app.lernet.ui.controls.InstrumentAppearance
import app.lernet.ui.controls.NetworkReportViewer
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Test

/** Detached render only: no window, controller, VPN service, system command or network request. */
class NetworkObservationRenderTest {
    private var frameTime = 0L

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
                DesktopNetworkObservation(snapshot, null, false, null, {}, {}, {}, null, {}, {}, false, "")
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
                    DesktopNetworkObservation(base.copy(sources = listOf(dns)), null, false, null, {}, {}, {}, null, {}, {}, false, "")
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
                DesktopNetworkObservation(snapshot, null, false, null, {}, {}, {}, null, {}, {}, false, "")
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
                        after, before, false, null, {}, {}, {}, null, {}, {}, false, "",
                        onPinBaseline = {}, baselinePinned = true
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
                DesktopNetworkObservation(snapshot.value, null, false, null, {}, {}, {}, null, {}, {}, false, "")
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

    private class Actions {
        var requests = 0
        var recordings = 0
        val files = mutableListOf<ReportContents>()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun withNetworkReview(review: (ImageComposeScene, Actions) -> Unit) {
        val actions = Actions()
        val snapshot = fixtureSnapshot()
        AppTraffic.set(AppTraffic.Route.Direct)
        val scene = ImageComposeScene(920, 920) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    snapshot, null, false, null,
                    onRefresh = {}, onExport = { actions.files.add(it) }, onProbe = { actions.requests++ }, probeResult = null,
                    onStartTrace = { actions.recordings++ }, onStopTrace = {}, traceRunning = false, traceStatus = ""
                )
            }
        }
        try {
            pumpFrames(scene)
            review(scene, actions)
        } finally {
            scene.close()
            AppTraffic.set(AppTraffic.Route.Direct)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun action(scene: ImageComposeScene, name: String): () -> Boolean {
        val node = allNodes(scene).single {
            it.config.contains(SemanticsActions.OnClick) &&
                (
                    tag(it) == name ||
                        it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text -> text.text == name } == true
                    )
        }
        return requireNotNull(node.config[SemanticsActions.OnClick].action)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun aRevisedPolicyNeverInheritsAnEarlierAddressLookupConfirmation() = withNetworkReview { scene, actions ->
        val handover = AppTraffic.Handover()
        try {
            handover.begin()
            handover.ready()
            clickTag(scene, "network-check-ip", scroll = true)
            val queued = action(scene, "network-ip-confirm")
            assertTrue(
                allNodes(scene).any {
                    it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text ->
                        text.text == "По правилам Эксперта"
                    } == true
                }
            )
            saveFrame(scene, File("build/observation-previews/network-ip-policy.png").apply { parentFile.mkdirs() })
            handover.revised()
            check(queued())
            assertTrue(actions.requests == 0)
            pumpFrames(scene)
            clickTag(scene, "network-ip-cancel")
            clickTag(scene, "network-check-ip", scroll = true)
            clickTag(scene, "network-ip-confirm")
            assertTrue(actions.requests == 1)
        } finally {
            handover.finish()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun cancellingAddressLookupRetiresAnAlreadyQueuedConfirmation() = withNetworkReview { scene, actions ->
        clickTag(scene, "network-check-ip", scroll = true)
        val cancel = action(scene, "network-ip-cancel")
        val stale = action(scene, "network-ip-confirm")
        check(cancel())
        check(stale())
        pumpFrames(scene)
        assertTrue("Unexpected lookups: ${actions.requests}", actions.requests == 0)
        clickTag(scene, "network-check-ip", scroll = true)
        val fresh = action(scene, "network-ip-confirm")
        check(stale())
        assertTrue(actions.requests == 0)
        check(fresh())
        check(fresh())
        assertTrue(actions.requests == 1)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun systemEventRecordingCannotStartAfterCancellation() = withNetworkReview { scene, actions ->
        selectPage(scene, "EVENTS")
        clickTag(scene, "network-trace-start", scroll = true)
        val cancel = action(scene, "Отмена")
        val stale = action(scene, "Начать запись")
        check(cancel())
        check(stale())
        pumpFrames(scene)
        assertTrue("Unexpected recordings: ${actions.recordings}", actions.recordings == 0)
        clickTag(scene, "network-trace-start", scroll = true)
        val fresh = action(scene, "Начать запись")
        check(stale())
        assertTrue(actions.recordings == 0)
        check(fresh())
        check(fresh())
        assertTrue(actions.recordings == 1)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun connectionDetailsNeedConfirmationOfTheDisplayedReportScope() = withNetworkReview { scene, actions ->
        clickTag(scene, "network-menu")
        clickTag(scene, "network-export")
        val stale = action(scene, "Сохранить в файл")
        val changeConnections = action(scene, "Сведения о соединениях")
        val changeRoutes = action(scene, "Системные маршруты")
        check(changeConnections())
        check(changeRoutes())
        check(stale())
        pumpFrames(scene)
        assertTrue(actions.files.toString(), actions.files.isEmpty())
        val fresh = action(scene, "Сохранить в файл")
        check(stale())
        assertTrue(actions.files.isEmpty())
        check(fresh())
        check(fresh())
        assertTrue(actions.files == listOf(ReportContents(routes = false, connections = true)))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun aClosedReportCannotOpenTheSavePickerEvenBeforeAnotherFrame() = withNetworkReview { scene, actions ->
        clickTag(scene, "network-menu")
        clickTag(scene, "network-export")
        val cancel = action(scene, "Отмена")
        val stale = action(scene, "Сохранить в файл")
        check(cancel())
        check(stale())
        assertTrue(actions.files.toString(), actions.files.isEmpty())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun renderReadingFlowAtDesktopAndCompactWidths() {
        val snapshot = fixtureSnapshot()
        val destination = File("build/observation-previews").apply { mkdirs() }
        for (width in listOf(1240, 780, 560)) {
            frameTime = 0L
            var exported: ReportContents? = null
            val scene = ImageComposeScene(width = width, height = 900) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    DesktopNetworkObservation(
                        snapshot, null, false, null,
                        onRefresh = {}, onExport = { exported = it }, onProbe = {}, probeResult = null,
                        onStartTrace = {}, onStopTrace = {}, traceRunning = false, traceStatus = ""
                    )
                }
            }
            try {
                pumpFrames(scene)
                saveFrame(scene, File(destination, "network-$width.png"))
                val menuKey = allNodes(scene).single { tag(it) == "network-menu" }
                assertTrue(menuKey.config[SemanticsProperties.ContentDescription].contains("Меню отчёта"))
                assertTrue(allNodes(scene).none { tag(it) == "network-export" })
                val tabs = allNodes(scene).single { tag(it) == "report-index" }.boundsInRoot
                assertTrue(menuKey.boundsInRoot.bottom <= tabs.top)
                val center = menuKey.boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, center, buttons = PointerButtons(isPrimaryPressed = true))
                scene.sendPointerEvent(PointerEventType.Release, center)
                pumpFrames(scene)
                assertTrue(allNodes(scene).single { tag(it) == "report-index" }.boundsInRoot == tabs)
                saveFrame(scene, File(destination, "network-$width-menu.png"))
                clickText(scene, "Состав отчёта")
                clickText(scene, "Сведения о соединениях")
                saveFrame(scene, File(destination, "network-$width-export.png"))
                clickText(scene, "Сохранить в файл")
                assertTrue(exported == ReportContents(connections = true))
                val indexList = allNodes(scene).first { node ->
                    (node.config.getOrElseNullable(SemanticsProperties.IndexForKey) { null }?.invoke("finding:inactive-route") ?: -1) >= 0
                }
                val itemIndex = indexList.config[SemanticsProperties.IndexForKey]("finding:inactive-route")
                checkNotNull(indexList.config[SemanticsActions.ScrollToIndex].action).invoke(itemIndex)
                pumpFrames(scene)
                clickTag(scene, "network-finding-inactive-route", scroll = true)
                assertText(scene, "Как мы это определили")
                assertText(scene, "На что это может повлиять")
                saveFrame(scene, File(destination, "network-$width-explanation.png"))
                clickTag(scene, "report_finding_close")
                clickTag(scene, "network-finding-inactive-route", scroll = true)
                clickTag(scene, "report-source-routes", scroll = true)
                val pages = linkedMapOf(
                    "ADAPTERS" to "adapters", "APPS" to "vpn-user", "ROUTES" to "routes",
                    "DNS" to "dns", "FILTERS" to "wfp", "SYSTEM" to "bindings", "EVENTS" to "events"
                )
                pages.forEach { (page, source) ->
                    scroll(scene, -10000f)
                    pumpFrames(scene)
                    selectPage(scene, page)
                    val list = allNodes(scene).first { tag(it) == "report_pages" }
                    if (list.config[SemanticsProperties.IndexForKey]("source:$source") >= 0) {
                        clickTag(scene, "network-source-$source", scroll = true)
                    }
                    saveFrame(scene, File(destination, "network-$width-section-$page.png"))
                    clickTag(scene, "network-guide-$source", scroll = true)
                    assertText(scene, "На что смотрим")
                    clickText(scene, "К записям")
                    if (page == "DNS") {
                        clickTag(scene, "network-row-wifi-dns", scroll = true)
                        assertText(scene, "DNS-серверы")
                        saveFrame(scene, File(destination, "network-$width-dns-record.png"))
                        clickText(scene, "К записям")
                    }
                    if (page == "DNS") scroll(scene, 520f)
                    if (page == "ADAPTERS" || page == "DNS") saveFrame(scene, File(destination, "network-$width-$source-guide.png"))
                }
                scroll(scene, -10000f)
                pumpFrames(scene)
                selectPage(scene, "ROUTES")
                saveFrame(scene, File(destination, "network-$width-routes.png"))
                assertTrue(allNodes(scene).any { tag(it) == "network-route-playground" })
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun onlyExplicitlyChosenLogsAndRecordingEventsReachTheExportedFile() {
        val dir = Files.createTempDirectory("lernet-observation-scope")
        val outputs = List(4) { dir.resolve("observation-$it.json") }
        val events = ObservationSource(
            "trace-events", "События короткой записи", "", rows = listOf(EvidenceRow("one", "fixture-recording"))
        )
        val sample = fixtureSnapshot().let { it.copy(sources = it.sources + events) }
        var issued = 0
        var logsRead = 0
        val fake = DesktopObservationAccess(
            snapshot = { sample },
            select = { _, name ->
                requireNotNull(name)
                outputs[issued++]
            },
            trace = { WindowsObservationTrace(dir.toFile(), runner = { _, _ -> error("Do not start a system trace") }) },
            readEvents = { error("Do not query system events") },
            publicIp = { _, _, _ -> error("Do not inspect external IP") }
        )
        val scene = ImageComposeScene(740, 830, Density(1f, 1.25f)) {
            DesktopNetworkWindow(
                null, { ClientObservationContext("Локальная папка", "fixture-program") },
                {
                    logsRead++
                    List(410) { "fixture-log-$it" }
                }, reducedMotion = true, access = fake
            )
        }
        try {
            fun until(label: String, condition: () -> Boolean) {
                val deadline = System.nanoTime() + 8_000_000_000L
                do {
                    pumpFrames(scene)
                } while (!condition() && System.nanoTime() < deadline)
                assertTrue(label, condition())
            }
            until("First snapshot") { allNodes(scene).any { tag(it) == "report_search" } }
            val shots = File("build/observation-previews").apply { mkdirs() }
            val recording = "События короткой записи"
            val log = "Журнал LerNET · до 400 строк"
            fun export(index: Int, choose: () -> Unit): NetworkSnapshot {
                clickTag(scene, "network-menu")
                clickTag(scene, "network-export")
                clickText(scene, "Сведения о соединениях")
                choose()
                val output = outputs[index]
                val approve = action(scene, "Сохранить в файл")
                check(approve())
                check(approve())
                until("File $index") {
                    Files.exists(output) &&
                        allNodes(scene).any {
                            it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text ->
                                text.text.contains("Отчёт сохранён") && text.text.contains(output.fileName.toString())
                            } == true
                        }
                }
                assertTrue(issued == index + 1)
                return Files.newInputStream(output).use(NetworkReportFile::read)
            }
            fun NetworkSnapshot.hasRecording() = sources.any { it.id == "trace-events" && it.rows.single().title == "fixture-recording" }
            val ordinary = export(0) {}
            assertTrue(logsRead == 0 && !ordinary.hasRecording() && ordinary.diagnosticLog.isEmpty())
            assertTrue(ordinary.diagnosticLogCapturedAt == null)
            assertTrue(ordinary.sources.any { it.id == "lernet-context" })
            val recorded = export(1) {
                clickText(scene, recording)
                saveFrame(scene, File(shots, "network-export-events-125.png"))
            }
            assertTrue(logsRead == 0 && recorded.hasRecording() && recorded.diagnosticLog.isEmpty())
            val disabled = export(2) {
                clickText(scene, log)
                clickText(scene, "Системные маршруты")
                saveFrame(scene, File(shots, "network-export-no-routes-125.png"))
                clickText(scene, "Системные маршруты")
            }
            assertTrue(logsRead == 0 && disabled.diagnosticLog.isEmpty() && !disabled.hasRecording())
            val journal = export(3) { clickText(scene, log) }
            assertTrue(logsRead == 1 && !journal.hasRecording())
            assertTrue(journal.diagnosticLogCapturedAt != null)
            assertTrue(journal.diagnosticLog == List(400) { "fixture-log-${it + 10}" })
        } finally {
            scene.close()
            outputs.forEach { Files.deleteIfExists(it) }
            Files.deleteIfExists(dir)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun mountedWorkspaceInspectsOnlyTheConfirmedAddressAndReopensTheExactSelectedFile() {
        val dir = Files.createTempDirectory("lernet-observation-fixture")
        val output = dir.resolve("evidence.json")
        val file = fixtureSnapshot().copy(id = "fresh")
        val requests = CopyOnWriteArrayList<AppTraffic.Binding>()
        val picked = mutableListOf<String?>()
        var logsRead = 0
        val fake = DesktopObservationAccess(
            snapshot = { file },
            select = { _, name ->
                picked += name
                output
            },
            trace = { WindowsObservationTrace(dir.toFile(), runner = { _, _ -> error("Trace was not requested") }) },
            readEvents = { error("No real event reader") },
            publicIp = { binding, _, _ ->
                requests += binding
                ObservationExternalIp.read(null, openConnection = {
                    object : HttpURLConnection(URI.create("https://example.invalid").toURL()) {
                        override fun disconnect() = Unit
                        override fun usingProxy() = false
                        override fun connect() = Unit
                        override fun getResponseCode() = 200
                        override fun getInputStream() = ByteArrayInputStream("8.8.8.8".toByteArray())
                    }
                }, guard = binding::requireCurrent)
            },
        )
        AppTraffic.set(AppTraffic.Route.Direct)
        val scene = ImageComposeScene(920, 920) {
            DesktopNetworkWindow(
                null, { ClientObservationContext("Локальный профиль", "private-fixture") },
                {
                    logsRead++
                    listOf("private-fixture")
                }, reducedMotion = true, access = fake
            )
        }
        try {
            fun until(label: String, condition: () -> Boolean) {
                val deadline = System.nanoTime() + 8_000_000_000L
                do {
                    pumpFrames(scene)
                } while (!condition() && System.nanoTime() < deadline)
                assertTrue(label, condition())
            }
            fun find(id: String) = allNodes(scene).firstOrNull { tag(it) == id }
            fun contains(value: String) = allNodes(scene).any {
                it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text -> value in text.text } == true
            }
            until("First snapshot") { find("report_search") != null }
            clickTag(scene, "network-check-ip", scroll = true)
            assertTrue(requests.isEmpty())
            AppTraffic.set(AppTraffic.Route.Closed)
            AppTraffic.set(AppTraffic.Route.Direct)
            until("Consent changed") { find("network-ip-confirm")?.config?.contains(SemanticsProperties.Disabled) == true }
            saveFrame(scene, File("build/observation-previews/network-ip-changed.png").apply { parentFile.mkdirs() })
            clickTag(scene, "network-ip-cancel")
            assertTrue(requests.isEmpty())
            clickTag(scene, "network-check-ip", scroll = true)
            val shown = AppTraffic.bind()
            clickTag(scene, "network-ip-confirm")
            until("Result") { contains("8.8.8.8") && contains("AS15169") && contains("IPtoASN · 01.11.2026") }
            saveFrame(scene, File("build/observation-previews/network-exit.png").apply { parentFile.mkdirs() })
            assertTrue(requests.single() === shown)
            AppTraffic.set(AppTraffic.Route.Closed)
            until("Route changed") { contains("Путь изменился") && !contains("AS15169") && !contains("Внешний IPv4") }
            AppTraffic.set(AppTraffic.Route.Direct)
            scroll(scene, -10000f)
            clickTag(scene, "network-menu")
            clickTag(scene, "network-export")
            clickText(scene, "Сохранить в файл")
            until("Saved") { Files.exists(output) && contains("Отчёт сохранён") }
            val saved = Files.newInputStream(output).use(NetworkReportFile::read)
            assertTrue(saved.id == "fresh" && saved.diagnosticLog.isEmpty())
            assertTrue(saved.sources.none { it.id == "lernet-context" } && logsRead == 0)
            assertTrue("IPtoASN" !in Files.readString(output) && "AS15169" !in Files.readString(output))
            clickTag(scene, "network-menu")
            clickTag(scene, "network-file-open")
            until("Opened") { find("report-file") != null }
            clickTag(scene, "report-file-close")
            assertTrue(picked == listOf("LerNET-network-${file.finishedAt}.json", null))
            assertTrue(requests.size == 1)
        } finally {
            AppTraffic.set(AppTraffic.Route.Direct)
            scene.close()
            Files.deleteIfExists(output)
            Files.deleteIfExists(dir)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun matchingARecordOpensItsSourceAndBackRestoresTheWholeQuery() {
        val report = fixtureSnapshot()
        val scene = ImageComposeScene(780, 720) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    report, null, false, "Оставили предыдущий снимок", {}, {}, {}, null,
                    {}, {}, false, ""
                )
            }
        }
        try {
            fun input() = allNodes(scene).single { tag(it) == "report_search" }
            fun awaitResult() {
                val deadline = System.nanoTime() + 5_000_000_000L
                while (allNodes(scene).none { tag(it) == "report-hit-0" } && System.nanoTime() < deadline) pumpFrames(scene)
                assertTrue(allNodes(scene).count { tag(it)?.startsWith("report-hit-") == true } == 1)
            }
            pumpFrames(scene)
            assertText(scene, "Оставили предыдущий снимок")
            val query = "192.0.2.1 wifi-dns"
            input().config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query))
            pumpFrames(scene)
            awaitResult()
            clickTag(scene, "report-hit-0")
            assertText(scene, "192.0.2.1")
            saveFrame(scene, File("build/observation-previews/network-found-record.png").apply { parentFile.mkdirs() })
            clickTag(scene, "report-hit-source")
            clickTag(scene, "network-row-wifi-dns", scroll = true)
            clickText(scene, "К записям")
            scroll(scene, -10000f)
            clickTag(scene, "report-return")
            awaitResult()
            assertTrue(input().config[SemanticsProperties.EditableText].text == query)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun eventRecordingCanBeStoppedWhileTheSourceIsUnavailableOrFiltered() {
        val report = fixtureSnapshot().let { it.copy(sources = it.sources.filterNot { source -> source.id == "events" }) }
        val active = mutableStateOf(false)
        var starts = 0
        var stops = 0
        val scene = ImageComposeScene(520, 620, Density(1f, 1.30f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    report, null, false, null, {}, {}, {}, null,
                    onStartTrace = {
                        starts++
                        active.value = true
                    }, onStopTrace = {
                        stops++
                        active.value = false
                    },
                    traceRunning = active.value, traceStatus = if (active.value) "Идёт запись" else ""
                )
            }
        }
        try {
            pumpFrames(scene)
            selectPage(scene, "EVENTS")
            assertText(scene, "Разобрать сбой")
            clickText(scene, "Разобрать сбой")
            saveFrame(scene, File("build/observation-previews/network-trace-consent.png").apply { parentFile.mkdirs() })
            clickText(scene, "Отмена")
            assertTrue(starts == 0)
            clickText(scene, "Разобрать сбой")
            clickText(scene, "Начать запись")
            assertTrue(starts == 1 && stops == 0)
            val search = allNodes(scene).single { it.config.contains(SemanticsActions.SetText) }
            search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("ничего"))
            pumpFrames(scene)
            assertText(scene, "Остановить")
            scroll(scene, -10000f)
            selectPage(scene, "OVERVIEW")
            saveFrame(scene, File("build/observation-previews/network-trace-active.png"))
            clickText(scene, "Остановить")
            assertTrue(starts == 1 && stops == 1)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun reportMenuFollowsCollectionStateAndCopiesTheCurrentSnapshot() {
        val report = mutableStateOf<NetworkSnapshot?>(null)
        val busy = mutableStateOf(false)
        var refreshCount = 0
        var cancelCount = 0
        val clipboard = Clipboard("report test")
        var locked = true
        val copy: (String) -> Boolean = { text ->
            UserClipboard.write(text) {
                check(!locked) { "busy" }
                clipboard
            }
        }
        val scene = ImageComposeScene(460, 580) {
            CompositionLocalProvider(LocalUserCopy provides copy) {
                InstrumentAppearance(150, true) {
                    MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                        DesktopNetworkObservation(
                            report.value, null, busy.value, null,
                            onRefresh = {
                                refreshCount++
                                busy.value = true
                            }, onExport = {}, onProbe = {}, probeResult = null,
                            onStartTrace = {}, onStopTrace = {}, traceRunning = false, traceStatus = "",
                            onCancel = {
                                cancelCount++
                                busy.value = false
                            }
                        )
                    }
                }
            }
        }
        fun disabled(id: String) = allNodes(scene).single { tag(it) == id }.config.contains(SemanticsProperties.Disabled)
        try {
            pumpFrames(scene)
            val menuBounds = allNodes(scene).single { tag(it) == "network-menu" }.boundsInRoot
            clickTag(scene, "network-menu")
            assertTrue(disabled("network-copy-all") && disabled("network-export"))
            clickText(scene, "Исследовать")
            assertTrue(refreshCount == 1 && busy.value)
            clickTag(scene, "network-menu")
            assertTrue(allNodes(scene).none { tag(it) == "network-refresh" })
            clickText(scene, "Отменить сбор")
            assertTrue(cancelCount == 1 && !busy.value)

            report.value = fixtureSnapshot()
            pumpFrames(scene)
            assertTrue(allNodes(scene).single { tag(it) == "network-menu" }.boundsInRoot == menuBounds)
            clickTag(scene, "network-menu")
            clickText(scene, "Обновить")
            assertTrue(refreshCount == 2 && busy.value)
            clickTag(scene, "network-menu")
            assertTrue(!disabled("network-copy-all") && disabled("network-export"))
            clickText(scene, "Скопировать таблицу")
            assertTrue(allNodes(scene).any { tag(it) == "network_copy_error" })
            assertTrue(clipboard.getContents(null) == null)
            locked = false
            clickTag(scene, "network-menu")
            clickText(scene, "Скопировать таблицу")
            assertTrue(allNodes(scene).none { tag(it) == "network_copy_error" })
            val text = clipboard.getData(DataFlavor.stringFlavor) as String
            assertTrue(text.startsWith("Анализ сети · Windows") && text.contains("192.0.2.1"))
            assertTrue(allNodes(scene).none { tag(it) == "network-copy-all" })
            clickTag(scene, "network-menu")
            val outside = Offset(20f, 20f)
            scene.sendPointerEvent(PointerEventType.Press, outside, buttons = PointerButtons(isPrimaryPressed = true))
            scene.sendPointerEvent(PointerEventType.Release, outside)
            pumpFrames(scene)
            assertTrue(allNodes(scene).none { tag(it) == "network-cancel" })
            assertTrue(busy.value && cancelCount == 1)
            clickTag(scene, "network-interface", scroll = true)
            saveFrame(scene, File("build/observation-previews/network-interface.png").apply { parentFile.mkdirs() })
            clickTag(scene, "network-interface-choice-1")
            // At 150% on a short window the menu deliberately leaves the viewport with the heading.
            val reportPage = allNodes(scene).single { tag(it) == "report_pages" }
            reportPage.config[SemanticsActions.ScrollToIndex].action!!.invoke(0)
            pumpFrames(scene)
            clickTag(scene, "network-menu")
            clickText(scene, "Скопировать таблицу")
            val ethernet = clipboard.getData(DataFlavor.stringFlavor) as String
            assertTrue("198.51.100.22/24" in ethernet && "192.0.2.22" !in ethernet)
            assertTrue("Не подключён" in ethernet)
            assertTrue(refreshCount == 2)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun allNodes(scene: ImageComposeScene) = scene.semanticsOwners.flatMap { nodes(it.rootSemanticsNode) }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun selectPage(scene: ImageComposeScene, id: String) {
        val chapter = when (id) {
            "OVERVIEW" -> "Выводы"
            "ADAPTERS", "ROUTES", "DNS", "FILTERS" -> "Путь"
            "APPS", "SYSTEM", "EVENTS" -> "Устройство"
            else -> "История"
        }
        clickTag(scene, "report-chapter-$chapter")
        if (id != "OVERVIEW") clickTag(scene, "report-page-$id")
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun clickTag(scene: ImageComposeScene, wanted: String, scroll: Boolean = false) {
        var match = allNodes(scene).firstOrNull { tag(it) == wanted }
        if (match == null && scroll) {
            repeat(12) {
                if (match == null) {
                    allNodes(scene).filter {
                        it.config.contains(SemanticsActions.ScrollBy) && it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
                    }.maxByOrNull { it.boundsInRoot.width }?.let {
                        it.config[SemanticsActions.ScrollBy].action?.invoke(0f, 180f)
                    }
                    pumpFrames(scene)
                    match = allNodes(scene).firstOrNull { tag(it) == wanted }
                }
            }
        }
        assertTrue("Missing click target $wanted", match != null)
        assertTrue(checkNotNull(match!!.config[SemanticsActions.OnClick].action).invoke())
        pumpFrames(scene)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scroll(scene: ImageComposeScene, distance: Float) {
        allNodes(scene).filter {
            it.config.contains(SemanticsActions.ScrollBy) && it.config.contains(SemanticsProperties.VerticalScrollAxisRange)
        }.maxByOrNull { it.boundsInRoot.width }?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, distance)
        pumpFrames(scene)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun clickText(scene: ImageComposeScene, wanted: String) {
        val node = allNodes(scene).first {
            it.config.contains(SemanticsActions.OnClick) &&
                it.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { text -> text.text.contains(wanted) } == true
        }
        assertTrue(checkNotNull(node.config[SemanticsActions.OnClick].action).invoke())
        pumpFrames(scene)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun assertText(scene: ImageComposeScene, wanted: String) {
        assertTrue(
            "Missing explanation $wanted",
            allNodes(scene).any { node ->
                node.config.getOrElseNullable(SemanticsProperties.Text) { null }?.any { it.text.contains(wanted) } == true
            }
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun pumpFrames(scene: ImageComposeScene) {
        repeat(8) {
            Snapshot.sendApplyNotifications()
            frameTime += 50_000_000
            scene.render(frameTime).close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun saveFrame(scene: ImageComposeScene, destination: File) {
        frameTime += 50_000_000
        val image = scene.render(frameTime)
        try {
            val encoded = checkNotNull(image.encodeToData(EncodedImageFormat.PNG))
            try {
                destination.writeBytes(encoded.bytes)
                recordFrame(destination.name, scene)
            } finally {
                encoded.close()
            }
        } finally {
            image.close()
        }
    }
    private fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::nodes)
    private fun tag(node: SemanticsNode): String? = node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }

    private fun fixtureSnapshot(): NetworkSnapshot {
        val time = 1_790_780_000_000
        val adapters = listOf(
            ObservedAdapter(
                "wifi-guid", 8, "Wi-Fi", "Intel Wi-Fi · используемая сеть", true,
                addresses = listOf("192.0.2.22/24"), dns = listOf("192.0.2.1"), metric = 25, mtu = 1500
            ),
            ObservedAdapter(
                "ethernet-guid", 4, "Ethernet", "Intel Ethernet · кабель отключён", false,
                addresses = listOf("198.51.100.22/24"), metric = 5, mtu = 1500
            ),
        )
        val routes = listOf(
            ObservedRoute("0.0.0.0/0", "192.0.2.1", "wifi-guid", 8, 0, 25),
            ObservedRoute("0.0.0.0/0", "198.51.100.1", "ethernet-guid", 4, 0, 5),
            ObservedRoute("224.0.0.0/4", "0.0.0.0", "ethernet-guid", 4, 256, 5)
        )
        fun source(id: String, title: String, vararg rows: EvidenceRow) = ObservationSource(
            id,
            title,
            "",
            rows = rows.toList(),
            capturedAt = time
        )
        val sources = listOf(
            source(
                "adapters", "Сетевые адаптеры",
                *adapters.map {
                    EvidenceRow(
                        it.id, it.name,
                        linkedMapOf(
                            "Status" to if (it.up) "Up" else "Disconnected", "InterfaceDescription" to it.description,
                            "InterfaceIndex" to it.index.toString(), "MTU" to "1500"
                        )
                    )
                }.toTypedArray()
            ),
            source(
                "routes", "Таблица маршрутов",
                *routes.mapIndexed { index, route ->
                    EvidenceRow(
                        "route-$index", route.prefix,
                        linkedMapOf(
                            "DestinationPrefix" to route.prefix, "NextHop" to route.nextHop,
                            "InterfaceIndex" to route.interfaceIndex.toString(), "RouteMetric" to route.metric.toString()
                        )
                    )
                }.toTypedArray()
            ),
            source(
                "dns",
                "DNS-серверы",
                EvidenceRow("wifi-dns", "Wi-Fi", mapOf("InterfaceAlias" to "Wi-Fi", "ServerAddresses" to "192.0.2.1"))
            ),
            source(
                "vpn-user", "Профили VPN пользователя",
                EvidenceRow(
                    "office",
                    "Корпоративный VPN",
                    mapOf("TunnelType" to "Sstp", "ConnectionStatus" to "Disconnected", "SplitTunneling" to "True")
                )
            ),
            source(
                "wfp", "Фильтры Windows",
                EvidenceRow(
                    "filter",
                    "Пример фильтра",
                    mapOf("Action" to "Allow", "Direction" to "Outbound", "Conditions" to "Приложение и адрес")
                )
            ),
            source(
                "bindings", "Компоненты адаптеров",
                EvidenceRow(
                    "binding",
                    "IPv4 · Wi-Fi",
                    mapOf("InterfaceAlias" to "Wi-Fi", "Enabled" to "True", "ComponentID" to "ms_tcpip")
                )
            ),
            source(
                "events", "События сети",
                EvidenceRow(
                    "event",
                    "Смена сети",
                    mapOf("Event ID" to "10000", "Источник" to "NetworkProfile", "Время UTC" to "2026-09-30T10:00:00Z")
                )
            ),
        )
        val base = NetworkSnapshot(
            platform = "Windows · демонстрационные данные", startedAt = time - 3000, finishedAt = time,
            elevated = true, adapters = adapters, routes = routes, sources = sources
        )
        return base.copy(findings = NetworkObservationAnalysis.analyze(base))
    }
}
