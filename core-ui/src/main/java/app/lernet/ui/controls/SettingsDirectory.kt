package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class SettingPanel(val screenId: String, val title: String, val description: String) {
    RUNTIME("runtime", "Способ работы", "VPN, прокси и владелец сеанса"),
    DEFAULTS("defaults", "Параметры ядра по умолчанию", "DNS, MTU, XHTTP и TLS"),
    PROXY("proxy", "Локальный прокси", "Адрес слушателя и доступ"),
    PROTECTION("protection", "Защита при сбое", "Поведение при остановке туннеля"),
    APPS("vpn-apps", "Программы через VPN", "Какие программы используют туннель"),
    RECOVERY("recovery", "Проверки и восстановление", "Проверка пути и повтор подключения"),
    LOGGING("logging", "Параметры журнала", "Уровень, размер и сохранение"),
    INTEGRATION("integration", "Системная интеграция", "Быстрая панель и запуск клиента"),
    APPEARANCE("appearance", "Оформление и ввод", "Размер интерфейса и движение"),
    UPDATES("updates", "Обновления", "Установленная версия и источник"),
}

@Composable
fun SettingsDirectory(reading: (SettingPanel) -> String, open: (SettingPanel) -> Unit, modifier: Modifier = Modifier) {
    InstrumentPlate(modifier) {
        Text("Настройки клиента", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Column {
            SettingPanel.entries.forEach { panel ->
                HorizontalDivider(color = LightGuide.outlineMuted)
                InstrumentJackRow(panel.title, panel.description, reading(panel), { open(panel) },
                    Modifier.testTag("settings_open_" + panel.screenId))
            }
        }
    }
}

@Composable
fun InstrumentJackRow(title: String, hint: String, value: String, onOpen: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    Row(modifier.fillMaxWidth().heightIn(min = 51.dp).then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
        .padding(horizontal = 4.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Canvas(Modifier.size(18.dp)) {
            drawCircle(Brush.linearGradient(listOf(Color(0xffbebaa3),LightGuide.bevel,LightGuide.well)))
            drawCircle(LightGuide.well, size.width*.35f)
            drawCircle(Color(0xff45564d),size.width*.25f)
            drawCircle(Color(0xff708477),size.width*.12f, center - Offset(size.width*.04f,size.width*.04f))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink, fontWeight = FontWeight.SemiBold)
            if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        }
        if (value.isNotBlank()) Box(Modifier.widthIn(max = 100.dp).background(LightGuide.well,InstrumentShapes.extraSmall)
            .border(1.dp, LightGuide.rim, InstrumentShapes.extraSmall).padding(horizontal = 5.dp, vertical = 3.dp)) {
            Text(value, style = MaterialTheme.typography.labelSmall, color = LightGuide.phosphor, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (enabled) Text("›", style = MaterialTheme.typography.titleMedium, color = LightGuide.accent)
    }
}
