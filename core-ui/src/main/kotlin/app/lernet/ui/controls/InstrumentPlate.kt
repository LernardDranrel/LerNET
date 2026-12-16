package app.lernet.ui.controls

// Only this Android source root decodes the plates with BitmapFactory.

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.lernet.engine.net.LocalAsn
import app.lernet.engine.net.LocalGeoIp
import java.util.WeakHashMap

private val plates = WeakHashMap<AssetManager, MutableMap<String, ImageBitmap>>()
private val locationIndexes = WeakHashMap<AssetManager, LocalGeoIp>()
private val mechanismMeshes = WeakHashMap<AssetManager, CassetteMesh>()

internal fun mechanismFrame(pixels: IntArray, width: Int, height: Int): ImageBitmap =
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

@Composable internal fun instrumentMechanism(): CassetteMesh {
    val assets = LocalContext.current.assets
    return remember(assets) {
        synchronized(mechanismMeshes) {
            mechanismMeshes.getOrPut(assets) { CassetteMesh.read(assets.open(CassetteMesh.ASSET_PATH)) }
        }
    }
}

@Composable internal fun localInstrumentAsn(): LocalAsn {
    val assets = LocalContext.current.assets
    return remember(assets) { LocalAsn { assets.open(LocalAsn.FILE_NAME) } }
}

@Composable internal fun localInstrumentGeoIp(): LocalGeoIp {
    val assets = LocalContext.current.assets
    return remember(assets) {
        synchronized(locationIndexes) { locationIndexes.getOrPut(assets) { LocalGeoIp { assets.open("hop-geoip.idx") } } }
    }
}

@Synchronized private fun decode(assets: AssetManager, name: String): ImageBitmap =
    plates.getOrPut(assets) { mutableMapOf() }.getOrPut(name) {
        assets.open("instrument/$name.png").use { BitmapFactory.decodeStream(it).asImageBitmap() }
    }

@Composable
internal fun instrumentPlate(name: String): ImageBitmap {
    val assets = LocalContext.current.assets
    return remember(assets, name) { decode(assets, name) }
}
