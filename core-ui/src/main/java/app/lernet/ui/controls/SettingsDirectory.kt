package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
fun SettingsDirectory(reading: (SettingPanel) -> String, open: (SettingPanel) -> Unit,
    platform: SettingsPlatform, query: String, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    val hits = remember(query, platform) { settingHits(query, platform).associateBy { it.panel } }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searching = query.isNotBlank()
    val sections = listOf(
        "Подключение" to listOf(SettingPanel.RUNTIME, SettingPanel.DEFAULTS, SettingPanel.PROXY, SettingPanel.APPS),
        "Надёжность" to listOf(SettingPanel.PROTECTION, SettingPanel.RECOVERY, SettingPanel.LOGGING),
        "Клиент" to listOf(SettingPanel.INTEGRATION, SettingPanel.APPEARANCE, SettingPanel.UPDATES))
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InstrumentSearch(query, { onQuery(it.take(128)) }, "Найти настройку", Modifier.fillMaxWidth()
            .testTag("settings_search"), wellHeight = 46.dp)
        if (hits.isEmpty()) {
            InstrumentPlate(fasteners = true) {
                Text("Настройка не найдена", style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                Text("Попробуйте «пароль», «шрифт» или «MTU».", color = LightGuide.muted,
                    style = MaterialTheme.typography.bodyMedium)
                InstrumentKey({ onQuery("") }, Modifier.fillMaxWidth().testTag("settings_show_all")) {
                    Text("Показать все настройки")
                }
            }
            return@Column
        }
        InstrumentPlate {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (!searching && maxWidth >= 600.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                sections.forEach { (title, panels) ->
                    val matching = panels.filter { it in hits }
                    if (matching.isEmpty()) return@forEach
                    Column {
                        GroupLegend(title)
                        matching.chunked(columns).forEachIndexed { index, row ->
                            if (index > 0) HorizontalDivider(color = LightGuide.outlineMuted)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { panel ->
                                    val hint = if (searching) hits.getValue(panel).matches else panel.description
                                    InstrumentJackRow(panel.title, hint, reading(panel), {
                                        focus.clearFocus()
                                        keyboard?.hide()
                                        open(panel)
                                    },
                                        Modifier.weight(1f).testTag("settings_open_" + panel.screenId))
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
fun InstrumentJackRow(title: String, hint: String, value: String, onOpen: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val hover by interaction.collectIsHoveredAsState()
    val travel by androidx.compose.animation.core.animateFloatAsState(if (pressed) 1f else 0f,
        androidx.compose.animation.core.tween(if (LocalInstrumentMotionReduced.current) 0 else 85), label = "index-key")
    BoxWithConstraints(modifier.fillMaxWidth().heightIn(min = 48.dp).clip(InstrumentShapes.small).hoverable(interaction, enabled)
        .then(if (focused) Modifier.border(1.dp, LightGuide.accent, InstrumentShapes.small) else Modifier)
        .then(if (hover && enabled) Modifier.background(LightGuide.selection.copy(alpha = .46f)) else Modifier)
        .then(if (enabled) Modifier.clickable(interaction, indication = null, role = Role.Button, onClick = onOpen) else Modifier)
        .padding(horizontal = 5.dp, vertical = 6.dp)) {
        val stacked = maxWidth < 254.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink, fontWeight = FontWeight.SemiBold)
            if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
            if (stacked && value.isNotBlank()) Text(value, style = MaterialTheme.typography.labelMedium, color = LightGuide.phosphor)
        }
        if (!stacked && value.isNotBlank()) Box(Modifier.widthIn(max = 104.dp).background(LightGuide.well,InstrumentShapes.extraSmall)
            .border(1.dp, LightGuide.rim, InstrumentShapes.extraSmall).padding(horizontal = 5.dp, vertical = 3.dp)) {
            Text(value, style = MaterialTheme.typography.labelSmall, color = LightGuide.phosphor, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        if (enabled) Box(Modifier.size(21.dp, 23.dp).background(LightGuide.well, InstrumentShapes.extraSmall)
            .padding(start = 1.dp, end = 1.dp, top = 1.dp, bottom = 3.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = 1.5.dp.toPx() * travel }
                .background(Brush.verticalGradient(listOf(LightGuide.bevel, LightGuide.elevated)), InstrumentShapes.extraSmall),
                contentAlignment = Alignment.Center) {
                KeyIcon(KeyGlyph.Next, Modifier.size(12.dp), tint = LightGuide.ink)
            }
        }
        }
    }
}
