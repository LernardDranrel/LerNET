package app.lernet.ui.controls

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class CassettePrint(
    val kind: String,
    val name: String,
    val detail: String,
    val mark: CountryMark? = null,
)

/** All cassette surfaces use the same print area and moving parts as the mounted source. */
@Composable
internal fun CassetteFace(
    print: CassettePrint,
    modifier: Modifier = Modifier,
    verified: Boolean = false,
    reducedMotion: Boolean = true,
    nameTag: String? = null
) {
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(CASSETTE_ASPECT)) {
        val w = maxWidth
        val h = maxHeight
        PrintedPart("carrier", Modifier.matchParentSize())
        print.Label(w, h, nameTag)
        val reel = w * .0912f
        CassetteReel(verified, reducedMotion, 0f, Modifier.offset(w * .669f - reel / 2, h * .46f - reel / 2).size(reel))
        CassetteReel(verified, reducedMotion, 60f, Modifier.offset(w * .7795f - reel / 2, h * .46f - reel / 2).size(reel))
    }
}

@Composable
private fun CassettePrint.Label(w: Dp, h: Dp, nameTag: String?) {
    val expandedText = !printedDetailFits(w)
    val kindSize = (w.value * .025f).coerceIn(8f, 13f)
    val detailSize = (w.value * .028f).coerceIn(9f, 14f)
    val showKind = !expandedText && (kind.isNotBlank() || mark != null)
    val showDetail = !expandedText && detail.isNotBlank()
    val scale = LocalDensity.current.fontScale
    val header = if (showKind) (kindSize + 2f) * scale else 0f
    val footer = if (showDetail) (detailSize + 2f) * scale + h.value * .036f + 1f else 0f
    val space = h.value * .361f - header - footer - 1f
    // These bounds are in the native coordinate system of the Blender plate.
    Column(
        Modifier.offset(w * .167f, h * .287f).size(w * .385f, h * .361f)
            .clip(RoundedCornerShape(2.dp)),
        verticalArrangement = Arrangement.Center
    ) {
        if (showKind) Legend(kindSize)
        val plate = when {
            expandedText && nameTag != null -> Modifier.clearAndSetSemantics {}
            nameTag != null -> Modifier.testTag(nameTag)
            else -> Modifier
        }
        Signature(w, space, Modifier.fillMaxWidth().weight(1f, fill = false).then(plate))
        if (showDetail) {
            Spacer(Modifier.fillMaxWidth().padding(vertical = h * .018f).height(1.dp).background(Color(0x66493619)))
            Text(
                detail, color = LightGuide.paperInk, fontSize = detailSize.sp, lineHeight = (detailSize + 2f).sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CassettePrint.Signature(w: Dp, space: Float, modifier: Modifier) {
    val printDensity = LocalDensity.current
    val nameSize = (w.value * .05f).coerceIn(12f, 32f)
    val signature = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
        fontWeight = FontWeight.Bold, color = Color(0xff232723),
        fontSize = with(printDensity) { nameSize.dp.toSp() },
        lineHeight = with(printDensity) { (nameSize + 3f).dp.toSp() }
    )
    val full = rememberTextMeasurer()
        .measure(name.take(96), style = signature, softWrap = false, maxLines = 1).size.width
    val split = full > with(printDensity) { (w * .385f).roundToPx() }
    val pitch = (space / 2f).coerceIn(11.5f, nameSize + 3f)
    val writing = if (!split) {
        signature
    } else {
        signature.copy(
            fontSize = with(printDensity) { (pitch - 1.5f).dp.toSp() },
            lineHeight = with(printDensity) { pitch.dp.toSp() }
        )
    }
    Text(
        name, modifier, style = writing,
        maxLines = if (split) 2 else 1, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun CassettePrint.Legend(kindSize: Float) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        mark?.let { FlagStamp(it, Modifier.size(13.dp, 9.dp)) }
        Text(
            kind.uppercase(), color = LightGuide.paperInk, fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace, fontSize = kindSize.sp, lineHeight = (kindSize + 2f).sp, maxLines = 1
        )
    }
}

@Composable
private fun CassetteReel(verified: Boolean, reducedMotion: Boolean, start: Float, modifier: Modifier) {
    val angle = if (verified && !reducedMotion) {
        val motion = rememberInfiniteTransition(label = "source-reel")
        val distance = if (start == 0f) 360f else -360f
        val period = if (start == 0f) 4200 else 3700
        motion.animateFloat(0f, distance, infiniteRepeatable(tween(period, easing = LinearEasing)), label = "rotation")
    } else {
        null
    }
    PrintedPart("reel", modifier.graphicsLayer { rotationZ = start + (angle?.value ?: 0f) })
}
