package app.lernet.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.config.net.AppTraffic
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.observation.WindowsObservationTrace
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ReportContents
import app.lernet.ui.controls.InstrumentAppearance
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertTrue
import org.junit.Test

internal class DesktopReportInteractionTest : NetworkReportFixture() {
    @OptIn(ExperimentalComposeUiApi::class)
    private inner class ClipboardReport {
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
                            DesktopReport(report.value, previous = null, busy = busy.value, error = null),
                            DesktopReportActions(
                                onRefresh = {
                                    refreshCount++
                                    busy.value = true
                                },
                                onExport = {},
                                onCancel = {
                                    cancelCount++
                                    busy.value = false
                                },
                            ),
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
        }
        fun disabled(id: String) = allNodes(scene).single { tag(it) == id }.config.contains(SemanticsProperties.Disabled)

        private fun verifyClipboard() {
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
        }

        fun verify() {
            try {
                verifyClipboard()
            } finally {
                scene.close()
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private inner class MountedWorkspace {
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

        init {
            AppTraffic.set(AppTraffic.Route.Direct)
        }

        val scene = ImageComposeScene(920, 920) {
            DesktopNetworkWindow(
                null, { ClientObservationContext("Локальный профиль", "private-fixture") },
                {
                    logsRead++
                    listOf("private-fixture")
                }, reducedMotion = true, access = fake
            )
        }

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

        private fun verifyActiveAddress() {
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
        }

        private fun verifyExport() {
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
        }

        fun verify() {
            try {
                verifyActiveAddress()
                verifyExport()
            } finally {
                AppTraffic.set(AppTraffic.Route.Direct)
                scene.close()
                Files.deleteIfExists(output)
                Files.deleteIfExists(dir)
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun renderReadingFlowAtDesktopAndCompactWidths() {
        val snapshot = fixtureSnapshot()
        val destination = File("build/observation-previews").apply { mkdirs() }
        for (width in listOf(1240, 780, 560)) {
            renderAt(width, snapshot, destination)
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun mountedWorkspaceInspectsOnlyTheConfirmedAddressAndReopensTheExactSelectedFile() {
        MountedWorkspace().verify()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun matchingARecordOpensItsSourceAndBackRestoresTheWholeQuery() {
        val report = fixtureSnapshot()
        val scene = ImageComposeScene(780, 720) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    DesktopReport(
                        report,
                        previous = null,
                        busy = false,
                        error = "Оставили предыдущий снимок",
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
                    DesktopReport(report, previous = null, busy = false, error = null),
                    DesktopReportActions(onRefresh = {}, onExport = {}),
                    DesktopAddressReading(onProbe = {}, probeResult = null),
                    DesktopTraceReading(
                        onStartTrace = {
                            starts++
                            active.value = true
                        },
                        onStopTrace = {
                            stops++
                            active.value = false
                        },
                        traceRunning = active.value,
                        traceStatus = if (active.value) "Идёт запись" else "",
                    ),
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
        ClipboardReport().verify()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun renderAt(width: Int, snapshot: NetworkSnapshot, destination: File) {
        frameTime = 0L
        var exported: ReportContents? = null
        val scene = ImageComposeScene(width = width, height = 900) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                DesktopNetworkObservation(
                    DesktopReport(snapshot, previous = null, busy = false, error = null),
                    DesktopReportActions(onRefresh = {}, onExport = { exported = it }),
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
            verifySources(scene, destination, width)
            scroll(scene, -10000f)
            pumpFrames(scene)
            selectPage(scene, "ROUTES")
            saveFrame(scene, File(destination, "network-$width-routes.png"))
            assertTrue(allNodes(scene).any { tag(it) == "network-route-playground" })
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun verifySources(scene: ImageComposeScene, destination: File, width: Int) {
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
    }
}
