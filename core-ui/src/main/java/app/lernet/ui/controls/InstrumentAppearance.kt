package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

val LocalInstrumentMotionReduced = staticCompositionLocalOf { false }

@Composable
fun InstrumentAppearance(scale: Int, reducedMotion: Boolean, content: @Composable () -> Unit) {
    val system = LocalDensity.current
    val adjusted = remember(system, scale) { Density(system.density, system.fontScale * scale.coerceIn(85, 150) / 100f) }
    val depth = LocalAnnouncementBlocks.current ?: remember { mutableIntStateOf(0) }
    CompositionLocalProvider(
        LocalDensity provides adjusted,
        LocalInstrumentMotionReduced provides reducedMotion,
        LocalAnnouncementBlocks provides depth,
        content = content,
    )
}

@Composable
fun AppearanceControls(scale: Int, reduced: Boolean, onScale: (Int) -> Unit, onReduced: (Boolean) -> Unit) {
    var mechanics by rememberSaveable { mutableStateOf(false) }
    val reduceMotion = reduced || LocalInstrumentMotionReduced.current
    InstrumentPlate {
        Text("Размер надписей", style = MaterialTheme.typography.titleMedium)
        InstrumentTabs(listOf(85, 100, 115, 130, 150), scale, { "$it %" }, onScale)
        InstrumentToggleRow(
            reduced,
            onReduced,
            Modifier.fillMaxWidth().testTag("appearance_reduce"),
            layout = ToggleLayout(gap = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Уменьшить анимацию", color = LightGuide.ink)
                Text("Останавливает вращение катушек и сокращает переходы.", style = MaterialTheme.typography.bodySmall)
                if (reduceMotion && !reduced) {
                    Text(
                        "Сейчас движение уже сокращено системой.",
                        color = LightGuide.accent, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        InstrumentJackRow(
            "Механика органов управления", "Попробовать кассету, рубильник и барабаны", "",
            onOpen = { mechanics = true }
        )
    }
    if (mechanics) MechanismDemo(reduceMotion) { mechanics = false }
}

@Composable
private fun MechanismDemo(reduceMotion: Boolean, close: () -> Unit) {
    var mounted by rememberSaveable { mutableStateOf(false) }
    var lever by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("192.0.2.1") }
    InstrumentDialog(
        onDismissRequest = close, title = { Text("Механика органов управления") },
        scroll = rememberScrollState(),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Учебный пульт. Его можно попробовать при любом состоянии подключения.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
                GroupLegend("Кассета")
                ProfileSelector(
                    CassetteSource(
                        if (mounted) "Резерв" else "Основная",
                        subtitle = "Учебный конфиг",
                    ),
                    CassetteControls("Сменить кассету", onChoose = { mounted = !mounted }),
                    reducedMotion = reduceMotion,
                )
                GroupLegend("Рубильник")
                NetworkLever(
                    lever,
                    { lever = it },
                    LeverReading(
                        accessibleName = "Учебный рубильник",
                        stateLabel = if (lever) "Включён" else "Выключен",
                        lamp = if (lever) NetworkLeverLamp.HEALTHY else NetworkLeverLamp.OFF,
                        lampDescription = if (lever) "Горит" else "Погашена",
                    ),
                    reducedMotion = reduceMotion,
                )
                GroupLegend("Барабаны")
                DnsIpv4Field(
                    address,
                    { address = it },
                    true,
                    options = Ipv4FieldOptions(label = "Учебный адрес"),
                )
            }
        }, confirmButton = { LightGuideKey("Готово", close, Modifier.fillMaxWidth()) }
    )
}
