package app.lernet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.ConnectionNetworkInventory
import app.lernet.routing.ConnectionNetworkSelector
import app.lernet.ui.controls.LocalConnectionNetworkInventory
import app.lernet.ui.controls.RouteValueEditor
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
internal abstract class StudioFixture {
    protected val dir = File("build/reports/ui/studio").apply { mkdirs() }

    // A real window returns from IO on its UI thread. Unconfined can instead write state on the worker during a frame.
    protected val ui = StandardTestDispatcher()
    protected var time = 0L

    @OptIn(ExperimentalCoroutinesApi::class)
    protected fun ImageComposeScene.frame(name: String? = null, ms: Int = 50) {
        time += ms
        ui.scheduler.advanceTimeBy(ms.toLong())
        ui.scheduler.runCurrent()
        render(time * 1_000_000L).use { image ->
            if (name != null) {
                requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use {
                    dir.resolve("$name.png").writeBytes(it.bytes)
                    recordFrame("$name.png", this)
                }
            }
        }
    }

    protected fun ImageComposeScene.tag(name: String): SemanticsNode {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        val nodes = semanticsOwners.flatMap { all(it.unmergedRootSemanticsNode) }
        return requireNotNull(nodes.singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == name }) {
            "$name missing in " + nodes.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        }
    }

    /** Deliver changes from the IO worker before reading the lazy rows. Never retry a click. */
    protected fun ImageComposeScene.awaitTag(wanted: String) {
        val deadline = System.nanoTime() + 5_000_000_000L
        do {
            Snapshot.sendApplyNotifications()
            frame()
            if (runCatching { tag(wanted) }.isSuccess) return
            Thread.sleep(8)
        } while (System.nanoTime() < deadline)
        tag(wanted)
    }

    protected fun ImageComposeScene.pointer(event: PointerEventType, point: Offset, pressed: Boolean) {
        sendPointerEvent(event, point, timeMillis = time + 1, buttons = PointerButtons(isPrimaryPressed = pressed))
        frame(ms = 20)
    }

    protected fun ImageComposeScene.press(name: String) {
        val point = tag(name).boundsInRoot.center
        pointer(PointerEventType.Move, point, false)
        pointer(PointerEventType.Press, point, true)
        pointer(PointerEventType.Release, point, false)
        repeat(3) { frame(ms = 100) }
    }

    protected fun ImageComposeScene.invokeTag(name: String) {
        assertTrue(name, tag(name).config[SemanticsActions.OnClick].action!!.invoke())
        repeat(5) { frame() }
    }

    protected fun ImageComposeScene.label(name: String) =
        tag(name).config[SemanticsProperties.Text].joinToString { it.text }

    protected fun ImageComposeScene.pulseHeads(frame: String): Pair<Int?, Int?> {
        val strip = tag("traffic_conductors").boundsInRoot
        val image = ImageIO.read(dir.resolve("$frame.png"))

        // Only the moving heads are white. The copper and the resting LEDs stay tinted.
        fun head(top: Int, bottom: Int) = (strip.left.toInt() until strip.right.toInt()).firstOrNull { x ->
            (top until bottom).any { y ->
                val rgb = image.getRGB(x, y)
                (rgb shr 16 and 255) > 238 && (rgb shr 8 and 255) > 238 && (rgb and 255) > 238
            }
        }
        val mid = strip.center.y.toInt()
        return head(strip.top.toInt(), mid) to head(mid, strip.bottom.toInt())
    }

    protected fun patternScene(block: ConditionBlock, saved: (ConditionBlock) -> Unit): ImageComposeScene =
        ImageComposeScene(550, 780, Density(1f, 1.15f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { RouteConditionBlockEditor(block, saved, {}) } }
            }
        }.also { scene -> repeat(4) { scene.frame() } }

    protected fun ImageComposeScene.changeText(name: String, text: String) {
        assertTrue(tag(name).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
    }

    protected fun networkScene(
        inventory: ConnectionNetworkInventory,
        saved: (ConnectionNetworkSelector) -> Unit
    ): ImageComposeScene {
        val selected = mutableStateOf(ConnectionNetworkSelector("cellular"))
        return ImageComposeScene(440, 500, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalConnectionNetworkInventory provides inventory) {
                    Surface(Modifier.fillMaxSize()) {
                        Column {
                            RouteConditionBlockEditor(
                                ConditionBlock(ConditionKind.CONNECTION_NETWORK, connection = selected.value),
                                { block ->
                                    selected.value = requireNotNull(block.connection)
                                    saved(selected.value)
                                }, {}
                            )
                        }
                    }
                }
            }
        }.also { scene -> repeat(4) { scene.frame() } }
    }

    protected fun routeEditor(block: ConditionBlock, saved: (ConditionBlock) -> Unit): ImageComposeScene =
        ImageComposeScene(520, 800, Density(1f, 1.25f), coroutineContext = ui) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize()) { Column { RouteValueEditor(block, saved) } }
            }
        }.also { scene -> repeat(4) { scene.frame() } }

    protected fun ImageComposeScene.action(name: String) = tag(name).config[SemanticsActions.OnClick].action!!
}
