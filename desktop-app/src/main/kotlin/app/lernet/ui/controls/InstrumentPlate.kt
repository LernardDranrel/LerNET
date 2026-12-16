package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.lernet.engine.net.LocalAsn
import app.lernet.engine.net.LocalGeoIp
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

private val locationIndex = LocalGeoIp { requireNotNull(InstrumentResources::class.java.getResourceAsStream("/hop-geoip.idx")) }

internal val desktopAsn = LocalAsn {
    InstrumentResources::class.java.getResourceAsStream("/${LocalAsn.FILE_NAME}") ?: throw FileNotFoundException(LocalAsn.FILE_NAME)
}

@Composable internal fun localInstrumentAsn(): LocalAsn = desktopAsn

@Composable internal fun localInstrumentGeoIp(): LocalGeoIp = locationIndex

private object InstrumentResources {
    val plates = ConcurrentHashMap<String, ImageBitmap>()
    val mechanism by lazy {
        CassetteMesh.read(requireNotNull(javaClass.getResourceAsStream("/${CassetteMesh.ASSET_PATH}")))
    }
}

@Composable internal fun instrumentMechanism(): CassetteMesh = InstrumentResources.mechanism

internal fun mechanismFrame(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    val buffer = ByteBuffer.allocate(pixels.size * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    buffer.asIntBuffer().put(pixels)
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)
    return Image.makeRaster(info, buffer.array(), width * Int.SIZE_BYTES).use { it.toComposeImageBitmap() }
}

@Composable
internal fun instrumentPlate(name: String): ImageBitmap = remember(name) {
    InstrumentResources.plates.computeIfAbsent(name) { key ->
        val resource = requireNotNull(InstrumentResources::class.java.getResource("/instrument/$key.png"))
        resource.openStream().use { stream ->
            Image.makeFromEncoded(stream.readBytes()).use { it.toComposeImageBitmap() }
        }
    }
}
