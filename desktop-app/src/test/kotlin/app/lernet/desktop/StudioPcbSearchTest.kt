package app.lernet.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RouteBoardLayout
import app.lernet.routing.RouteLayoutNode
import app.lernet.routing.RuleConditions
import app.lernet.ui.controls.PcbAddress
import app.lernet.ui.controls.PcbBranchKey
import app.lernet.ui.controls.PcbDirectory
import app.lernet.ui.controls.PcbFrame
import app.lernet.ui.controls.PcbLocatorDialog
import app.lernet.ui.controls.PcbModuleState
import app.lernet.ui.controls.PcbRulePanel
import app.lernet.ui.controls.RoutePcbModule
import app.lernet.ui.controls.pcbRect
import app.lernet.ui.controls.pcbRuleReadout
import app.lernet.ui.controls.readablePcbCamera
import app.lernet.ui.controls.rememberPcbPanelHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
internal class StudioPcbSearchTest : StudioFixture() {
    private inner class LongRuleSearch {
        val values = (1..5200).map { "site-$it.department.office.example" }
        val conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, values)))
        val panel = PcbRulePanel("Корпоративная сеть", pcbRuleReadout(conditions, false, emptyList()))
        val directory = PcbDirectory(mapOf("long" to panel), mapOf("long" to null), emptyList())
        val branches = listOf(PcbBranchKey("long", panel.title, "1"))
        val locating = mutableStateOf(false)
        val found = mutableStateOf<PcbAddress?>(null)
        val viewport = Size(1080f, 1100f)
        var height = 0f
        var clicks = 0
        var visits = 0
        var dismissals = 0
        val scene = ImageComposeScene(1080, 1100, Density(2f, 1.35f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                val measure = rememberPcbPanelHeight()
                val board = RouteBoardLayout.arrange(listOf(RouteLayoutNode("long", null)), null, 0, true) { _, w ->
                    measure(panel, w)
                }
                val part = board.rules.getValue("long").pcbRect()
                height = part.height
                val camera = found.value?.let { readablePcbCamera(board.plate.pcbRect(), it.bounds, viewport, 2f, it.focus) }
                val transform = if (camera == null) {
                    RouteCanvasTransform(1f, Offset(540f - part.center.x * 2f, 1078f - part.bottom * 2f))
                } else {
                    RouteCanvasTransform(camera.scale, camera.offset)
                }
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        RouteEditorPositioned(part.topLeft, transform) {
                            RoutePcbModule(
                                panel,
                                "VPN",
                                "1",
                                PcbModuleState(enabled = true, selected = false, matched = false),
                                PcbFrame(part.width, height, Modifier.testTag("test-module").clickable { clicks++ }),
                            )
                        }
                        if (locating.value) {
                            PcbLocatorDialog(
                                board, branches, directory, {
                                    visits++
                                    found.value = it
                                }, { error("Unexpected fit") },
                                {
                                    dismissals++
                                    locating.value = false
                                }
                            )
                        }
                    }
                }
            }
        }

        private fun locateLastDomain() {
            repeat(3) { scene.frame() }
            assertTrue(height * 2f > 262142f)
            assertEquals(1078f, scene.tag("test-module").boundsInRoot.bottom, 2f)
            scene.frame("windows-pcb-giant-end")
            val point = Offset(540f, 1040f)
            scene.pointer(PointerEventType.Move, point, false)
            scene.pointer(PointerEventType.Press, point, true)
            scene.pointer(PointerEventType.Release, point, false)
            assertEquals(1, clicks)
            locating.value = true
            repeat(6) { scene.frame() }
            val key = "pcb-locate:rule:long"
            val old = scene.action(key)
            scene.changeText("pcb-find", values.last().uppercase())
            old()
            assertEquals(0, visits)
            assertEquals(0, dismissals)
            repeat(5) { scene.frame() }
            scene.frame("windows-pcb-giant-query")
            val choose = scene.action(key)
            choose()
            choose()
            repeat(5) { scene.frame() }
            scene.frame("windows-pcb-giant-found")
            assertEquals(1, visits)
            assertEquals(1, dismissals)
            val target = requireNotNull(found.value)
            assertEquals("long", target.rule)
            assertEquals(height, target.bounds.height, .1f)
            val line = requireNotNull(target.focus)
            assertTrue(line.center.y > height * .99f)
            assertTrue(line.height in 12f..130f)
            assertTrue(scene.tag("test-module").boundsInRoot.bottom in 450f..950f)
        }

        fun verify() {
            try {
                locateLastDomain()
            } finally {
                scene.close()
            }
        }
    }

    @Test fun pcbSearchFindsTheLastDomainBeyondTheSingleLayerLimit() {
        LongRuleSearch().verify()
    }
}
