package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

val LocalInstrumentMotionReduced = staticCompositionLocalOf { false }

@Composable
fun InstrumentAppearance(scale: Int, reducedMotion: Boolean, content: @Composable () -> Unit) {
    val system = LocalDensity.current
    val adjusted = remember(system, scale) { Density(system.density, system.fontScale * scale.coerceIn(85,150) / 100f) }
    CompositionLocalProvider(LocalDensity provides adjusted, LocalInstrumentMotionReduced provides reducedMotion, content = content)
}

@Composable
fun AppearanceControls(scale: Int, reduced: Boolean, onScale: (Int) -> Unit, onReduced: (Boolean) -> Unit) {
    InstrumentPlate {
        Text("Размер надписей", style = MaterialTheme.typography.titleMedium)
        InstrumentTabs(listOf(85,100,115,130,150), scale, { "$it %" }, onScale)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Сократить движение", Modifier.weight(1f), color = LightGuide.ink)
            InstrumentSwitch(reduced, onReduced)
        }
    }
}
