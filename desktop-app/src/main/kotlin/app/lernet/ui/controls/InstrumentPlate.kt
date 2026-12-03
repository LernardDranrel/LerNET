package app.lernet.ui.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import java.util.concurrent.ConcurrentHashMap
import app.lernet.engine.net.LocalGeoIp

private val locationIndex = LocalGeoIp { requireNotNull(InstrumentResources::class.java.getResourceAsStream("/hop-geoip.idx")) }
@Composable internal fun localInstrumentGeoIp(): LocalGeoIp = locationIndex

private object InstrumentResources {
    val plates = ConcurrentHashMap<String, ImageBitmap>()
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
