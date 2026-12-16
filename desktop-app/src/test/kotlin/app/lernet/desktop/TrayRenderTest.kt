package app.lernet.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.VpnStatus
import app.lernet.review.recordFrame
import com.google.common.truth.Truth
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test

/** Exercise the same painters the host gives Tray and Window. No live taskbar or profile is needed. */
@OptIn(ExperimentalComposeUiApi::class)
class TrayRenderTest {
    private val states = listOf(VpnStatus.OFF, VpnStatus.CHECKING, VpnStatus.ONLINE, VpnStatus.NO_REPLY)

    @Test fun changingStateKeepsTheWholeMarkAndShowsAnIndicatorAtRealTaskbarSizes() {
        for (size in listOf(16, 20, 24, 32, 48, 96, 256)) {
            // The Windows host renders each icon on its own surface. A translated horizontal strip
            // changes the rounding of filtered pixels at non-integral scales.
            val images = states.map { state ->
                val value = trayChrome(null, null, state)
                val scene = ImageComposeScene(size, size, Density(1f)) {
                    Image(TrayPainter(value.icon), value.tooltip, Modifier.size(size.dp))
                }
                try {
                    scene.render().use { frame ->
                        requireNotNull(frame.encodeToData(EncodedImageFormat.PNG)).use { data ->
                            ImageIO.read(data.bytes.inputStream())
                        }
                    }
                } finally {
                    scene.close()
                }
            }
            verifyMark(images, size)
            if (size == 256 && System.getenv("LERNET_EXPORT_TRAY") == "1") {
                val out = File("build/tray-icons").apply { mkdirs() }
                listOf("", "-pending", "-running", "-failed").forEachIndexed { index, suffix ->
                    check(ImageIO.write(images[index], "png", out.resolve("lernet-icon$suffix.png")))
                }
            }
        }
    }

    private fun verifyMark(images: List<BufferedImage>, size: Int) {
        for (index in states.indices) {
            var accent = 0
            var light = 0
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val value = images[index].getRGB(x, y)
                    // Compare the visible channel contribution. Unpremultiplication of almost transparent
                    // edge pixels magnifies single-channel rounding errors at e.g. 20 px.
                    val alpha = value ushr 24
                    if (x < size * .56 || y < size * .56) {
                        if (value != images.first().getRGB(x, y)) {
                            Truth.assertWithMessage("state=%s size=%s pos=%s/%s", states[index], size, x, y)
                                .that(value).isEqualTo(images.first().getRGB(x, y))
                        }
                        if ((value and 255) * alpha > 145 * 255) light++
                        continue
                    }
                    val red = (value ushr 16 and 255) * alpha / 255
                    val green = (value ushr 8 and 255) * alpha / 255
                    val blue = (value and 255) * alpha / 255
                    val signal = when (index) {
                        1 -> red > 128 && red > green + 12 && green > blue + 25
                        2 -> green > 128 && green > red + 30
                        3 -> red > 128 && red > green + 35 && abs(blue - green) < 20
                        else -> red > green + 25 || green > red + 30
                    }
                    if (signal) accent++
                }
            }
            val check = Truth.assertWithMessage("state=%s size=%s", states[index], size)
            check.that(light).isGreaterThan(0)
            if (index == 0) {
                check.that(accent).isEqualTo(0)
            } else {
                check.that(accent).isAtLeast((size * size / 100).coerceAtLeast(3))
            }
        }
    }

    @Test fun reviewBothBackgroundsAndTheLabelsActuallySentToWindows() {
        val scene = ImageComposeScene(816, 342, Density(1f)) {
            MaterialTheme(colorScheme = desktopColors, typography = desktopTypography) {
                Column {
                    for (light in listOf(false, true)) {
                        val base = if (light) Color(0xfff2f1ed) else Color(0xff192427)
                        val ink = if (light) Color(0xff263133) else Color(0xfff3efe2)
                        Row(Modifier.fillMaxWidth().height(171.dp).background(base)) {
                            for (state in states) {
                                val value = trayChrome(null, null, state)
                                val painter = TrayPainter(value.icon)
                                Column(
                                    Modifier.width(204.dp).height(171.dp), verticalArrangement = Arrangement.SpaceEvenly,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Image(painter, null, Modifier.size(82.dp))
                                    Text(state.text, color = ink, style = MaterialTheme.typography.bodyMedium)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        for (size in listOf(16, 20, 24, 32)) Image(painter, value.tooltip, Modifier.size(size.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        try {
            repeat(3) { scene.render().close() }
            val file = File("build/expert-ui-review/windows-tray-mark.png")
            file.parentFile.mkdirs()
            scene.render().use { file.writeBytes(requireNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes) }
            recordFrame(file.name, scene)
        } finally {
            scene.close()
        }
    }
}
