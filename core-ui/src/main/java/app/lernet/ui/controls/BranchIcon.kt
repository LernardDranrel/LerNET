package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.routing.policy.PolicyTarget

enum class BranchGlyph(val label: String, val signal: Color) {
    DEVICE("Устройство", LightGuide.accent), BRANCH("Условие", LightGuide.warning), EXIT("Выход VPN", LightGuide.success),
    FOLDER("Выход папки", LightGuide.phosphor), DIRECT("Напрямую", LightGuide.accent), CHANNEL("Канал", LightGuide.warning),
    BLOCK("Блокировка", LightGuide.problem);

    companion object {
        fun forNode(target: PolicyTarget?, children: Boolean): BranchGlyph = when {
            target == null -> DEVICE
            children -> BRANCH
            else -> when (target) {
                PolicyTarget.Block -> BLOCK
                PolicyTarget.Direct -> DIRECT
                is PolicyTarget.Folder -> FOLDER
                is PolicyTarget.Channel -> CHANNEL
                is PolicyTarget.Profile, PolicyTarget.CurrentExit -> EXIT
            }
        }
    }
}

@Composable
fun BranchIcon(kind: BranchGlyph, tone: Color = kind.signal) {
    val shape = RoundedCornerShape(4.dp)
    Box(Modifier.size(28.dp).semantics { contentDescription = kind.label }.background(LightGuide.well, shape)
        .border(1.dp, LightGuide.rim, shape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(18.dp)) {
            val u = size.width / 18f
            fun at(x: Int, y: Int) = Offset(x * u, y * u)
            val stroke = Stroke(1.3f * u)
            fun line(x: Int, y: Int, x2: Int, y2: Int) = drawLine(tone, at(x,y), at(x2,y2), stroke.width)
            when (kind) {
                BranchGlyph.DEVICE -> {
                    drawRect(tone, at(1,3), Size(14*u,9*u), style = stroke)
                    line(8,12,8,15); line(5,15,11,15)
                }
                BranchGlyph.BRANCH -> {
                    line(4,3,4,14); line(4,9,13,3)
                    listOf(at(4,3), at(4,14), at(13,3)).forEach { drawCircle(tone, 1.8f*u, it) }
                }
                BranchGlyph.EXIT -> listOf(3,10).forEach { y ->
                    drawRect(tone, at(1,y), Size(14*u,4*u), style = stroke)
                    drawCircle(tone,u,at(12,y+2))
                }
                BranchGlyph.BLOCK -> { drawCircle(tone, 6*u, at(8,9), style = stroke); line(4,13,12,5) }
                BranchGlyph.FOLDER -> {
                    line(1,5,6,5); line(6,5,8,7); line(8,7,15,7); line(15,7,15,14); line(15,14,1,14); line(1,14,1,5)
                }
                BranchGlyph.DIRECT -> { line(1,9,14,9); line(10,5,14,9); line(10,13,14,9) }
                BranchGlyph.CHANNEL -> { drawCircle(tone, 2*u, at(3,9), style = stroke)
                    drawCircle(tone, 2*u, at(14,9), style = stroke); line(5,9,12,9) }
            }
            drawCircle(tone, 1.3f*u, at(17,1))
        }
    }
}
