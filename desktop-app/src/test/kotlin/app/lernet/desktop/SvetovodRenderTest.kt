package app.lernet.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.review.recordFrame
import app.lernet.ui.controls.CassetteControls
import app.lernet.ui.controls.CassetteMechanismButton
import app.lernet.ui.controls.CassetteMesh
import app.lernet.ui.controls.CassetteSource
import app.lernet.ui.controls.InstrumentAuxKey
import app.lernet.ui.controls.InstrumentDialog
import app.lernet.ui.controls.ProfileSelector
import app.lernet.ui.controls.RouteMapCamera
import app.lernet.ui.controls.mappedLegs
import app.lernet.ui.routes.RouteMapHop
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class SvetovodRenderTest {
    private val hops = listOf(
        RouteMapHop(1, "84.200.69.80", "DE", 24),
        RouteMapHop(2, null, null, null),
        RouteMapHop(3, "8.8.8.8", "US", 61),
        RouteMapHop(4, "1.1.1.1", "AU", 92),
    )

    @Test
    fun silentHopLeavesOneMarkedGapAndTheActualCountriesRemainZoomable() {
        val legs = mappedLegs(hops)
        assertEquals(listOf(1 to 3, 3 to 4), legs.map { it.from.number to it.to.number })
        assertTrue(legs.first().hasGap)
        assertFalse(legs.last().hasGap)
        assertEquals(2, legs.last().segments.size)
        assertEquals(hops[0].position, legs.first().segments.first().first)
        assertEquals(hops[2].position, legs.first().segments.last().second)
        val point = requireNotNull(hops[2].position)
        val small = Size(318f, 226f)
        val camera = RouteMapCamera.fit(hops).zoomBy(1.7f)
        val p = camera.project(small).pixel(point)
        assertTrue(p.x.isFinite() && p.y.isFinite())
        val moved = camera.pan(Offset(20f, 0f), camera.project(small).world)
        assertTrue(moved.project(small).pixel(point).x >= p.x)
    }

    @Test
    fun routeWithOneKnownPositionHasNoMovingLeg() {
        val sameCountry = RouteMapHop(5, "9.9.9.9", "US", 94)
        val privateAddress = RouteMapHop(6, "192.168.8.1", null, 2)
        val tcpOnly = RouteMapHop(7, "1.1.1.1", "AU", 88, tcpOnly = true)
        assertTrue(mappedLegs(listOf(hops[2], sameCountry, privateAddress, tcpOnly)).isEmpty())
    }

    @Test
    fun sourceCaptionIsReadableAtPhoneWidthAndLargeType() {
        for (fontScale in listOf(1f, 1.5f)) {
            val scene = ImageComposeScene(300, 360, Density(1f, fontScale)) {
                MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                    Surface {
                        ProfileSelector(
                            CassetteSource("Studio A", subtitle = "Папка «Студия»"),
                            CassetteControls("Выбрать", onChoose = {}),
                            reducedMotion = true,
                        )
                    }
                }
            }
            try {
                capture(scene, "cassette-label-${(fontScale * 100).toInt()}", 60)
                val detail = nodes(scene).single {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { text -> "Папка «Студия»" in text.text } == true
                }
                assertTrue("Caption height at scale $fontScale: ${detail.boundsInRoot.height}", detail.boundsInRoot.height >= 8f)
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun dialogKeysShareTheTallestLabelAtLargeType() {
        val scene = ImageComposeScene(320, 570, Density(1f, 1.5f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                InstrumentDialog(
                    {}, title = { Text("Журнал") },
                    dismissButton = { InstrumentAuxKey({}, Modifier.testTag("dialog_close")) { Text("Закрыть") } },
                    confirmButton = {
                        InstrumentAuxKey({}, Modifier.testTag("dialog_save")) { Text("Сохранить последний журнал") }
                    }
                )
            }
        }
        try {
            capture(scene, "dialog-at-large-type", 60)
            val close = node(scene, "dialog_close").boundsInRoot
            val save = node(scene, "dialog_save").boundsInRoot
            assertEquals(close.height, save.height, 1f)
            assertEquals(close.width, save.width, 1f)
            assertEquals(close.top, save.top, 1f)
            assertTrue(save.height >= 48f)
        } finally {
            scene.close()
        }
    }

    @Test
    fun realBlenderMeshRespondsToRotationAndOpensTheExplodedView() {
        val resource = requireNotNull(javaClass.getResourceAsStream("/${CassetteMesh.ASSET_PATH}"))
        val geometry = CassetteMesh.read(resource)
        val area = Size(392f, 255f)
        val closed = geometry.view(-.15f, -.55f, 0f, area)
        val open = geometry.view(-.15f, -.55f, 1f, area)
        val rotated = geometry.view(.55f, -.21f, 1f, area)
        assertTrue(closed.size > 2000)
        assertNotEquals(closed, open)
        assertNotEquals(open, rotated)
        assertTrue(rotated.zipWithNext().all { (a, b) -> a.depth <= b.depth })
        val scene = ImageComposeScene(740, 670, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface { Box(Modifier.fillMaxSize()) { CassetteMechanismButton() } }
            }
        }
        try {
            scene.render(0).close()
            click(scene, "cassette_cutaway")
            // Opening the dialog creates a new semantics owner on a subsequent frame.
            val assembledAt = awaitPosition(scene, split = false, fromMs = 0)
            capture(scene, "windows-cassette-assembled", assembledAt + 16)
            click(scene, "cassette_explode_true")
            val splitAt = awaitPosition(scene, split = true, fromMs = assembledAt + 16)
            // Walk through the whole 300 ms transition before recording the second view.
            for (step in 1..22) scene.render((splitAt + step * 16) * 1_000_000L).close()
            capture(scene, "windows-cassette-cutaway", splitAt + 368)
            assertTrue(node(scene, "cassette_explode_true").config[SemanticsProperties.Selected])
        } finally {
            scene.close()
        }
    }

    private fun awaitPosition(scene: ImageComposeScene, split: Boolean, fromMs: Long): Long {
        val selected = "cassette_explode_$split"
        for (frame in 1..30) {
            val now = fromMs + 16L * frame
            scene.render(now * 1_000_000L).close()
            val controls = nodes(scene).associateBy { it.config.getOrNull(SemanticsProperties.TestTag) }
            if (controls["cassette_mesh"]?.boundsInRoot?.isEmpty == false &&
                controls[selected]?.config?.getOrNull(SemanticsProperties.Selected) == true &&
                controls["cassette_explode_${!split}"]?.config?.getOrNull(SemanticsProperties.Selected) == false
            ) {
                return now
            }
        }
        error("Cassette mechanism did not reach $selected within 30 frames")
    }

    private fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(it: SemanticsNode): List<SemanticsNode> = listOf(it) + it.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.unmergedRootSemanticsNode) }
    }

    private fun node(scene: ImageComposeScene, tag: String): SemanticsNode =
        nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun click(scene: ImageComposeScene, tag: String) {
        assertTrue(node(scene, tag).config[SemanticsActions.OnClick].action!!.invoke())
    }

    private fun capture(scene: ImageComposeScene, name: String, timeMs: Long) {
        scene.render(timeMs * 1_000_000L).use { image ->
            requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { data ->
                val file = File("build/reports/ui/svetovod/$name.png")
                file.parentFile?.mkdirs()
                file.writeBytes(data.bytes)
                recordFrame(file.name, scene)
            }
        }
    }
}
