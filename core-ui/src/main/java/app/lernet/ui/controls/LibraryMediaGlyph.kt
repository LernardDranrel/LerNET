package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.lernet.ui.routes.MapRegion
import app.lernet.ui.routes.MapRegions
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Shelf miniatures use the same carrier and folder as the full-size rig. The row supplies its accessible name. */
@Composable
fun LibraryMediaGlyph(folder: Boolean) {
    Image(
        instrumentPlate(if (folder) "folder" else "mini-cartridge"), contentDescription = null,
        modifier = Modifier.size(if (folder) 26.dp else 35.dp, 23.dp)
    )
}

internal data class CountryMark(val region: MapRegion, val origin: String)

@Composable
internal fun profileCountry(name: String, assigned: String?, outboundJson: String?): CountryMark? {
    val explicit = assigned?.uppercase()?.takeIf { it in MapRegions.all }
    val named = remember(name) { MapRegions.labelCountry(name) }
    val index = localInstrumentGeoIp()
    val fromAddress by key(outboundJson, explicit, named) {
        produceState<String?>(null) {
            if (explicit == null && named == null && !outboundJson.isNullOrBlank()) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        val host = Json.parseToJsonElement(outboundJson).jsonObject["server"]?.jsonPrimitive?.contentOrNull
                        host?.let(index::country)
                    }.getOrNull()
                }
            }
        }
    }
    val region = MapRegions.all[explicit ?: named ?: fromAddress] ?: return null
    val origin = when {
        explicit != null -> "страна конфига"
        named != null -> "страна из названия"
        else -> "страна IP сервера"
    }
    return CountryMark(region, origin)
}

@Composable
internal fun FlagStamp(mark: CountryMark, modifier: Modifier) {
    val flags = instrumentPlate("country-flags")
    Canvas(modifier.semantics { contentDescription = "${mark.origin} · ${mark.region.code}" }) {
        val index = mark.region.flag
        drawImage(
            flags, IntOffset(index % 16 * 48, index / 16 * 36), IntSize(48, 36),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
        )
    }
}

@Composable
fun LibraryProfileDetails(
    name: String,
    assigned: String? = null,
    outboundJson: String? = null,
    showCassette: Boolean = false,
    content: @Composable () -> Unit
) {
    val mark = profileCountry(name, assigned, outboundJson)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (showCassette) {
            Box(Modifier.size(24.dp, 17.dp), contentAlignment = Alignment.Center) { LibraryMediaGlyph(folder = false) }
        }
        if (mark != null) FlagStamp(mark, Modifier.size(16.dp, 12.dp).testTag("flag_" + mark.region.code))
        content()
    }
}

@Composable
fun FolderDisclosure(expanded: Boolean, change: () -> Unit, tag: String, enabled: Boolean = true) {
    val angle by animateFloatAsState(
        if (expanded) 90f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 145),
        label = "folder disclosure"
    )
    Box(
        Modifier.width(32.dp).heightIn(min = 40.dp).testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = change)
            .semantics { contentDescription = if (expanded) "Свернуть папку" else "Раскрыть папку" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(10.dp).rotate(angle)) {
            val ink = LightGuide.muted.copy(alpha = .68f)
            val a = size.width
            drawLine(ink, Offset(a * .3f, a * .14f), Offset(a * .68f, a * .50f), 1.45.dp.toPx(), StrokeCap.Round)
            drawLine(ink, Offset(a * .68f, a * .50f), Offset(a * .3f, a * .86f), 1.45.dp.toPx(), StrokeCap.Round)
        }
    }
}
