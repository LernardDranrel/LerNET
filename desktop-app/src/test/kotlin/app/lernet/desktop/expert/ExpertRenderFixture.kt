package app.lernet.desktop.expert

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import app.lernet.desktop.SceneThreadRule
import app.lernet.desktop.desktopColors
import app.lernet.desktop.desktopTypography
import app.lernet.review.recordFrame
import app.lernet.routing.ConditionBlock
import app.lernet.routing.ConditionKind
import app.lernet.routing.RuleConditions
import app.lernet.routing.policy.PolicyNode
import app.lernet.routing.policy.PolicyTarget
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Rule
import org.junit.rules.TestRule

/** Renders pure Compose content to an image; no Window, controller, VPN or adapter is instantiated. */
@OptIn(ExperimentalComposeUiApi::class)
internal abstract class ExpertRenderFixture {
    @get:Rule val sceneThread: TestRule = SceneThreadRule()

    protected fun byTag(scene: ImageComposeScene, tag: String): SemanticsNode {
        val n = nodes(scene)
        return n.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            ?: error("No $tag in ${n.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.take(30)}")
    }

    protected fun pressTag(scene: ImageComposeScene, tag: String) {
        check(byTag(scene, tag).config[SemanticsActions.OnClick].action!!.invoke())
        repeat(4) { scene.render(0).close() }
    }

    protected fun enterText(scene: ImageComposeScene, tag: String, value: String) {
        check(byTag(scene, tag).config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(value)))
        repeat(3) { scene.render(0).close() }
    }

    protected fun expertScene(width: Int, height: Int, font: Float = 1f, body: @Composable () -> Unit) =
        ImageComposeScene(width, height, Density(1f, font)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                CompositionLocalProvider(LocalInspectionMode provides true) {
                    Surface(color = desktopColors.background, contentColor = desktopColors.onBackground) {
                        body()
                    }
                }
            }
        }

    protected fun render(scene: ImageComposeScene) {
        repeat(5) { scene.render(0).close() }
    }

    @OptIn(InternalComposeUiApi::class)
    protected fun send(scene: ImageComposeScene, key: Key) {
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
        scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
        render(scene)
    }

    protected fun click(scene: ImageComposeScene, text: String) {
        val node = nodes(scene).first { texts(it).contains(text) && it.config.getOrNull(SemanticsActions.OnClick) != null }
        node.config[SemanticsActions.OnClick].action!!.invoke()
        repeat(3) { scene.render(0).close() }
    }

    protected fun branchForWindow(id: String, title: String, index: Int, parent: String? = null) =
        PolicyNode(
            id, title = title, sortIndex = index, parentId = parent, target = PolicyTarget.Block,
            conditions = RuleConditions(blocks = listOf(ConditionBlock(ConditionKind.DOMAIN, listOf("$id.example"))))
        )

    protected fun screenshot(scene: ImageComposeScene, name: String) {
        repeat(3) { scene.render(0).close() }
        scene.render(0).use { image ->
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
            File("build/expert-ui-review").apply { mkdirs() }.resolve("$name.png").writeBytes(bytes)
            recordFrame("$name.png", scene)
        }
    }

    protected fun nodes(scene: ImageComposeScene): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(it.rootSemanticsNode) }
    }

    protected fun texts(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
}
