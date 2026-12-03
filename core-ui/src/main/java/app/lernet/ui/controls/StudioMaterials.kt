package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val brass = Color(0xffcfb286)

/** Three recessed vent slots flank the power key without a second bezel around the cap. */
@Composable
internal fun SocketVents(modifier: Modifier) {
    Canvas(modifier) {
        val inset = size.height / 2f + 12.dp.toPx()
        val length = (center.x - inset - 8.dp.toPx()).coerceIn(0f, 42.dp.toPx())
        if (length < 8.dp.toPx()) return@Canvas
        val lip = 1.dp.toPx()
        for (side in listOf(-1f, 1f)) {
            val inner = center.x + side * inset
            val outer = inner + side * length
            val shadow = Brush.horizontalGradient(listOf(Color(0xff14231f), Color.Transparent), inner, outer)
            for (row in -1..1) {
                val y = center.y + row * 7.dp.toPx()
                drawLine(shadow, Offset(inner, y), Offset(outer, y), 2 * lip)
                drawLine(Color(0x163f5851), Offset(inner, y + lip), Offset(outer, y + lip), lip)
            }
        }
    }
}

/** Fixed registration pins at the left of the printed material and the moulded fold at the right. */
internal fun Modifier.paperStock() = drawWithCache {
    val u=1.dp.toPx()
    val cut=minOf(7*u,size.height*.12f)
    val corner=Path().apply { moveTo(size.width-cut,size.height);lineTo(size.width,size.height-cut);lineTo(size.width,size.height);close() }
    onDrawBehind {
        drawRect(Brush.linearGradient(listOf(Color(0xfff0e2bf),Color(0xffdfd4b8),Color(0xffc7ba9d))))
        drawLine(Color(0xffa47150),Offset(5*u,2*u),Offset(5*u,size.height-2*u),1.5f*u)
        drawPath(corner,Color(0xff8e826a))
    }
}

@Composable
internal fun PrintedDivider(modifier: Modifier=Modifier) {
    Canvas(modifier.fillMaxWidth().height(3.dp)) {
        val u=1.dp.toPx()
        drawLine(LightGuide.outlineMuted,Offset(0f,center.y),Offset(size.width,center.y),u)
        drawLine(brass,Offset(0f,center.y),Offset(minOf(size.width,25*u),center.y),2.3f*u)
    }
}

@Composable
internal fun GroupLegend(title:String) {
    Row(Modifier.fillMaxWidth().padding(top=3.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        Text(title,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold,color=LightGuide.paper)
        Canvas(Modifier.weight(1f).height(2.dp)) {
            drawLine(LightGuide.outlineMuted,Offset.Zero,Offset(size.width,0f),1.dp.toPx())
        }
    }
}

/** Tick marks belong to the punched strip on the drawer, not to the moving rows. */
internal fun Modifier.indexedSelection(active:Boolean, target:Boolean) = drawWithCache {
    val u=1.dp.toPx()
    onDrawBehind {
        if(active || target) {
            val tint=if(target) LightGuide.success else LightGuide.accent
            drawRect(Brush.horizontalGradient(listOf(LightGuide.selection,LightGuide.selection.copy(alpha=.6f))))
            drawRoundRect(tint,Offset(0f,4*u),Size(2.6f*u,(size.height-8*u).coerceAtLeast(u)),CornerRadius(1.3f*u))
            drawLine(tint.copy(alpha=.30f),Offset(3*u,size.height-u*.5f),Offset(size.width,size.height-u*.5f),u)
        }
    }
}
