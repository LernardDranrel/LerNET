package app.lernet.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.Density
import app.lernet.config.net.AppTraffic
import app.lernet.desktop.observation.ClientObservationContext
import app.lernet.desktop.observation.WindowsObservationTrace
import app.lernet.engine.net.observation.EvidenceRow
import app.lernet.engine.net.observation.NetworkReportFile
import app.lernet.engine.net.observation.NetworkSnapshot
import app.lernet.engine.net.observation.ObservationSource
import app.lernet.engine.net.observation.ReportContents
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test

internal class DesktopNetworkConsentTest : NetworkReportFixture() {
    @OptIn(ExperimentalComposeUiApi::class)
    private inner class ReportConsent {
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

        fun until(label: String, condition: () -> Boolean) {
            val deadline = System.nanoTime() + 8_000_000_000L
            do {
                pumpFrames(scene)
            } while (!condition() && System.nanoTime() < deadline)
            assertTrue(label, condition())
        }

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

        private fun awaitInitialReport() {
            until("First snapshot") { allNodes(scene).any { tag(it) == "report_search" } }
        }

        private fun verifyContents() {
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
        }

        fun verify() {
            try {
                awaitInitialReport()
                verifyContents()
            } finally {
                scene.close()
                outputs.forEach { Files.deleteIfExists(it) }
                Files.deleteIfExists(dir)
            }
        }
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
    fun onlyExplicitlyChosenLogsAndRecordingEventsReachTheExportedFile() {
        ReportConsent().verify()
    }
}
