package app.lernet.ui.controls

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.lernet.engine.text.SettingsWords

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
    UPDATES("updates", "Обновления", "Установленная версия и источник");

    fun titleFor(platform: SettingsPlatform): String =
        if (this == APPS && platform == SettingsPlatform.ANDROID) SettingsWords.APPS else title
}

@Composable
fun SettingsDirectory(
    reading: (SettingPanel) -> String,
    open: (SettingPanel) -> Unit,
    platform: SettingsPlatform,
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
    returnTo: SettingPanel? = null,
    fieldLabels: Map<SettingPanel, List<String>> = emptyMap()
) {
    val hits = remember(query, platform, fieldLabels) {
        settingHits(query, platform, fieldLabels).associateBy { it.panel }
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val returnFocus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val pendingReturn = remember(returnTo) {
        mutableStateOf(returnTo?.takeIf { it in hits && input.inputMode == InputMode.Keyboard })
    }
    val searching = query.isNotBlank()
    val sections = listOf(
        "Подключение" to listOf(SettingPanel.RUNTIME, SettingPanel.DEFAULTS, SettingPanel.PROXY, SettingPanel.APPS),
        "Надёжность" to listOf(SettingPanel.PROTECTION, SettingPanel.RECOVERY, SettingPanel.LOGGING),
        "Клиент" to listOf(SettingPanel.INTEGRATION, SettingPanel.APPEARANCE, SettingPanel.UPDATES)
    )
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        InstrumentSearch(
            query, { onQuery(it.take(128)) }, "Найти настройку", Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("settings_search"), wellHeight = 46.dp
        )
        if (hits.isEmpty()) {
            InstrumentPlate(fasteners = true) {
                Text("Настройка не найдена", style = MaterialTheme.typography.titleMedium, color = LightGuide.ink)
                Text(
                    "Попробуйте «пароль», «шрифт» или «MTU».", color = LightGuide.muted,
                    style = MaterialTheme.typography.bodyMedium
                )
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
                                        InstrumentJackRow(
                                            panel.titleFor(platform), hint, reading(panel), {
                                                focus.clearFocus()
                                                keyboard?.hide()
                                                open(panel)
                                            },
                                            Modifier.weight(1f).testTag("settings_open_" + panel.screenId)
                                                .then(if (returnTo == panel) Modifier.focusRequester(returnFocus) else Modifier)
                                        )
                                        // A row inside BoxWithConstraints is only attached during subcomposition.
                                        if (pendingReturn.value == panel) {
                                            LaunchedEffect(panel) {
                                                pendingReturn.value = null
                                                if (input.inputMode == InputMode.Keyboard) returnFocus.requestFocus()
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
    }
}

@Composable
fun InstrumentJackRow(
    title: String,
    hint: String,
    value: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueColor: Color = LightGuide.phosphor
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val hover by interaction.collectIsHoveredAsState()
    val travel by animateFloatAsState(
        if (pressed) 1f else 0f,
        tween(if (LocalInstrumentMotionReduced.current) 0 else 85), label = "index-key"
    )
    BoxWithConstraints(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(InstrumentShapes.small).hoverable(interaction, enabled)
            .then(if (focused) Modifier.border(1.dp, LightGuide.accent, InstrumentShapes.small) else Modifier)
            .then(if (hover && enabled) Modifier.background(LightGuide.selection.copy(alpha = .46f)) else Modifier)
            .then(
                if (enabled) {
                    Modifier.clickable(interaction, indication = null, role = Role.Button, onClick = onOpen)
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        disabled()
                    }
                }
            )
            .padding(horizontal = 5.dp, vertical = 6.dp)
    ) {
        val density = LocalDensity.current
        val scale = density.fontScale.coerceAtLeast(1f)
        val widthBudget = minOf(148.dp * scale, maxWidth * .4f)
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelSmall
        val tooWide = if (value.isBlank()) {
            false
        } else {
            remember(value, style, measurer, widthBudget, density) {
                value.length > 64 ||
                    measurer.measure(value, style, softWrap = false).size.width >
                    with(density) { (widthBudget - 10.dp).roundToPx() }
            }
        }
        val stacked = maxWidth < 254.dp * scale || tooWide
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink, fontWeight = FontWeight.SemiBold)
                if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                if (stacked && value.isNotBlank()) Text(value, style = MaterialTheme.typography.labelMedium, color = valueColor)
            }
            if (!stacked && value.isNotBlank()) {
                Box(
                    Modifier.widthIn(max = widthBudget).background(LightGuide.well, InstrumentShapes.extraSmall)
                        .border(1.dp, LightGuide.rim, InstrumentShapes.extraSmall).padding(horizontal = 5.dp, vertical = 3.dp)
                ) {
                    Text(value, style = style, color = valueColor)
                }
            }
            if (enabled) {
                Box(
                    Modifier.size(21.dp, 23.dp).background(LightGuide.well, InstrumentShapes.extraSmall)
                        .padding(start = 1.dp, end = 1.dp, top = 1.dp, bottom = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer { translationY = 1.5.dp.toPx() * travel }
                            .background(Brush.verticalGradient(listOf(LightGuide.bevel, LightGuide.elevated)), InstrumentShapes.extraSmall),
                        contentAlignment = Alignment.Center
                    ) {
                        KeyIcon(KeyGlyph.Next, Modifier.size(12.dp), tint = LightGuide.ink)
                    }
                }
            }
        }
    }
}
