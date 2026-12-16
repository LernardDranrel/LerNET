package app.lernet.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.ui.controls.RouteWorldMap
import app.lernet.ui.controls.TraceWorkspace
import app.lernet.ui.routes.RouteMapHop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioTraceTest : StudioFixture() {
    private fun replayScene(): ImageComposeScene {
        val path = listOf(
            RouteMapHop(1, "84.200.69.80", "DE", 15),
            RouteMapHop(2, "84.200.70.40", "DE", 17),
            RouteMapHop(3, null, null, null),
            RouteMapHop(4, "8.8.8.8", "US", 95),
            RouteMapHop(5, "1.1.1.1", "AU", 177)
        )
        return ImageComposeScene(664, 900, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { RouteWorldMap(path) }
            }
        }.also { scene -> repeat(4) { scene.frame() } }
    }

    private fun ImageComposeScene.playhead() = tag("trace_seek").config[SemanticsProperties.ProgressBarRangeInfo].current

    @Test fun displayedHopAndSliderAgreeWithoutHidingOtherMarkers() {
        val scene = replayScene()
        try {
            assertEquals("01 / 04", scene.label("trace_step"))
            assertEquals(0f, scene.playhead(), 0f)
            val first = scene.tag("route_hop_1").boundsInRoot
            scene.press("route_hop_4")
            assertEquals("03 / 04", scene.label("trace_step"))
            assertEquals(2f, scene.playhead(), 0f)
            assertEquals(first, scene.tag("route_hop_1").boundsInRoot)
            scene.frame("trace-chosen")
            scene.invokeTag("trace_play")
            assertTrue(scene.playhead() in 2.01f..2.99f)
            scene.invokeTag("trace_play")
            assertEquals("03 / 04", scene.label("trace_step"))
        } finally {
            scene.close()
        }
    }

    @Test fun playPauseAndSeekKeepTheirBoundsAsTheCaptionChanges() {
        val scene = replayScene()
        try {
            scene.invokeTag("trace_reset")
            fun geometry() = listOf("trace_play", "trace_reset", "trace_seek").map { scene.tag(it).boundsInRoot }
            val idle = geometry()
            scene.press("trace_play")
            assertTrue(scene.playhead() in .01f..1f)
            assertEquals(idle, geometry())
            scene.frame("trace-playing")
            scene.press("trace_play")
            val frozen = scene.playhead()
            scene.frame("trace-paused", 1500)
            assertEquals(frozen, scene.playhead(), 0f)
            assertEquals(idle, geometry())
        } finally {
            scene.close()
        }
    }

    @Test fun traceWorkspaceDoesNotStartANewProbeOrDiscardTheImportedPathWhenVisitingTheJournal() {
        val trace = mutableStateOf(
            TraceSnapshot(
                "vpn.example",
                hops = listOf(
                    TraceHop(1, "84.200.69.80", 14, "DE"), TraceHop(2, "84.200.70.40", 18, "DE"),
                    TraceHop(3), TraceHop(4, "8.8.8.8", 73, "US")
                ),
                finishedAt = 42_000L
            )
        )
        val selected = mutableStateOf("vpn.example")
        val visible = mutableStateOf(true)
        val state = TraceWorkspace()
        val calls = mutableListOf<String>()
        val scene = ImageComposeScene(635, 710, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    if (visible.value) {
                        DesktopTracePage(
                            selected.value, trace.value, state,
                            { calls += it }, { calls += "cancel" }, { calls += "back" }, { visible.value = false }
                        )
                    }
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("trace_reset")
            assertEquals("01 / 03", scene.label("trace_step"))
            scene.tag("trace_seek").config[SemanticsActions.SetProgress].action!!.invoke(1f)
            repeat(3) { scene.frame() }
            assertEquals("02 / 03", scene.label("trace_step"))
            scene.frame("trace-local-step")
            scene.invokeTag("trace_details")
            scene.invokeTag("trace_details")
            scene.invokeTag("trace_origin_server")
            scene.invokeTag("trace_import")
            val set = scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!
            assertTrue(set(AnnotatedString("1  10.1.0.1  5 ms\n4  203.0.113.8  14 ms")))
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            scene.awaitTag("trace_missing_lines")
            assertTrue(scene.label("trace_missing_lines").contains("узлами · 2"))
            scene.invokeTag("trace_exit_journal")
            assertFalse(visible.value)
            visible.value = true
            repeat(4) { scene.frame() }
            assertTrue(scene.label("trace_hops_summary").contains("Переходов · 2"))
            scene.frame("trace-return")
            scene.invokeTag("trace_clear")
            scene.invokeTag("trace_origin_device")
            selected.value = "other.example"
            repeat(3) { scene.frame() }
            assertEquals("—", scene.label("trace_step"))
            assertTrue(calls.isEmpty())
            scene.invokeTag("trace_start")
            trace.value = TraceSnapshot(target = "other.example", running = true)
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_cancel")
            scene.invokeTag("trace_back")
            assertEquals(listOf("other.example", "cancel", "back"), calls)
        } finally {
            scene.close()
        }
    }

    @Test fun traceImportKeepsBadTextForCorrectionAndReturnsToTheJournal() {
        var journal = false
        val state = TraceWorkspace()
        val scene = ImageComposeScene(730, 1024, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) {
                    DesktopTracePage("", TraceSnapshot(), state, { error("Unexpected probe") }, {}, {}, { journal = true })
                }
            }
        }
        try {
            repeat(4) { scene.frame() }
            scene.invokeTag("trace_origin_server")
            scene.invokeTag("trace_guide")
            scene.frame("trace-inbox")
            scene.invokeTag("trace_exit_journal")
            assertTrue(journal)
            scene.invokeTag("trace_import")
            val set = scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!
            assertTrue(set(AnnotatedString("example.org")))
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            scene.awaitTag("trace_import_problem")
            assertEquals("example.org", scene.tag("trace_import_text").config[SemanticsProperties.EditableText].text)
            scene.frame("trace-invalid")
            assertTrue(
                scene.tag("trace_import_text").config[SemanticsActions.SetText].action!!(
                    AnnotatedString("1  192.0.2.1  2 ms\n2  * * *\n3  8.8.8.8  18.030 ms * 1.1.1.1 22,4 ms")
                )
            )
            repeat(3) { scene.frame() }
            scene.invokeTag("trace_import_confirm")
            scene.awaitTag("trace_network_source")
            assertTrue(scene.label("trace_network").contains("AS15169"))
            assertTrue(scene.label("trace_network_source").contains("IPtoASN · 01.11.2026"))
            assertTrue(runCatching { scene.tag("trace-registry") }.isFailure)
            assertTrue(scene.label("trace_hops_summary").contains("Без ответа · 1"))
            val reading = scene.tag("trace_network_source").boundsInRoot
            assertTrue(reading.height > 8f && reading.bottom <= 1024f)
            scene.frame("trace-open")
            scene.invokeTag("trace_samples")
            scene.awaitTag("trace_sample_values_1")
            assertEquals("18,030  ·  *", scene.label("trace_sample_values_0"))
            assertEquals("1.1.1.1", scene.label("trace_sample_ip_1"))
            assertEquals("22,4", scene.label("trace_sample_values_1"))
            scene.frame("trace-samples")
            scene.invokeTag("trace_samples_close")
            scene.awaitTag("trace_hops_summary")
        } finally {
            scene.close()
        }
    }
}
