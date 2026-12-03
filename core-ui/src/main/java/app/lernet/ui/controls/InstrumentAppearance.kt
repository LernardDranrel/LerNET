package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    var mechanics by rememberSaveable { mutableStateOf(false) }
    InstrumentPlate {
        Text("Размер надписей", style = MaterialTheme.typography.titleMedium)
        InstrumentTabs(listOf(85,100,115,130,150), scale, { "$it %" }, onScale)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Уменьшить анимацию", color = LightGuide.ink)
                Text("Останавливает вращение катушек и сокращает переходы.", style = MaterialTheme.typography.bodySmall)
            }
            InstrumentSwitch(reduced, onReduced)
        }
        InstrumentJackRow("Механика органов управления", "Попробовать кассету, рубильник и барабаны", "",
            onOpen = { mechanics = true })
    }
    if (mechanics) {
        var mounted by rememberSaveable { mutableStateOf(false) }
        var lever by rememberSaveable { mutableStateOf(false) }
        var address by rememberSaveable { mutableStateOf("192.0.2.1") }
        InstrumentDialog(onDismissRequest = { mechanics = false }, title = { Text("Механика органов управления") }, text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Учебный пульт. Его можно попробовать при любом состоянии подключения.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                GroupLegend("Кассета")
                ProfileSelector(if (mounted) "Резерв" else "Основная", "Учебный конфиг", "Сменить кассету", "",
                    onChoose = { mounted = !mounted }, onRules = null, reducedMotion = reduced)
                GroupLegend("Рубильник")
                NetworkLever(lever, { lever = it }, "Учебный рубильник", if (lever) "Включён" else "Выключен",
                    if (lever) NetworkLeverLamp.HEALTHY else NetworkLeverLamp.OFF, if (lever) "Горит" else "Погашена", reducedMotion = reduced)
                GroupLegend("Барабаны")
                DnsIpv4Field(address, { address = it }, true, label = "Учебный IPv4")
            }
        }, confirmButton = { LightGuideKey("Готово", { mechanics = false }, Modifier.fillMaxWidth()) })
    }
}
