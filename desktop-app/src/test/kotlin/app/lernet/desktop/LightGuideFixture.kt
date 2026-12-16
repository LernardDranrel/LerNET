package app.lernet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import app.lernet.ui.controls.LightGuide
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import org.jetbrains.skia.EncodedImageFormat

/** The fixture renders production widgets without a window, controller or network service. */
@OptIn(ExperimentalComposeUiApi::class)
abstract class LightGuideFixture {
    protected fun scene(width: Int, height: Int, content: @Composable () -> Unit) =
        ImageComposeScene(width, height, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Surface(Modifier.fillMaxSize(), color = LightGuide.background, content = content)
            }
        }

    protected fun capture(scene: ImageComposeScene, startMs: Long): ByteArray {
        repeat(3) { scene.render((startMs + it * 150) * 1_000_000).close() }
        return scene.render((startMs + 450) * 1_000_000).use { image ->
            requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).use { it.bytes }
        }
    }

    protected fun bitmap(bytes: ByteArray) = ImageIO.read(ByteArrayInputStream(bytes))

    protected fun containsColor(image: BufferedImage, rect: Rect, color: Color): Boolean {
        val rgb = color.toArgb()
        for (y in rect.top.toInt() until rect.bottom.toInt()) {
            for (x in rect.left.toInt() until rect.right.toInt()) {
                if (image.getRGB(x, y) == rgb) return true
            }
        }
        return false
    }

    protected fun nodes(scene: ImageComposeScene, merged: Boolean = true): List<SemanticsNode> {
        fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)
        return scene.semanticsOwners.flatMap { flatten(if (merged) it.rootSemanticsNode else it.unmergedRootSemanticsNode) }
    }

    protected fun node(scene: ImageComposeScene, label: String) = nodes(scene).first {
        label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    protected fun tag(scene: ImageComposeScene, name: String) =
        nodes(scene).first { it.config.getOrNull(SemanticsProperties.TestTag) == name }
}
