package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

private val settingsSections = listOf(
    "Подключение" to listOf(SettingPanel.RUNTIME, SettingPanel.DEFAULTS, SettingPanel.PROXY, SettingPanel.APPS),
    "Надёжность" to listOf(SettingPanel.PROTECTION, SettingPanel.RECOVERY, SettingPanel.LOGGING),
    "Клиент" to listOf(SettingPanel.INTEGRATION, SettingPanel.APPEARANCE, SettingPanel.UPDATES)
)

@Composable
fun SettingsDirectory(
    reading: (SettingPanel) -> String,
    open: (SettingPanel) -> Unit,
    directory: SettingsIndex,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val platform = directory.platform
    val query = directory.query
    val returnTo = directory.returnTo
    val hits = remember(query, platform, directory.fieldLabels) {
        settingHits(query, platform, directory.fieldLabels).associateBy { it.panel }
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val returnFocus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val pendingReturn = remember(returnTo) {
        mutableStateOf(returnTo?.takeIf { it in hits && input.inputMode == InputMode.Keyboard })
    }
    val searching = query.isNotBlank()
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
        SettingsGrid(hits.keys, searching) { panel, width ->
            val hint = if (searching) hits.getValue(panel).matches else panel.description
            InstrumentJackRow(
                panel.titleFor(platform), hint, reading(panel), {
                    focus.clearFocus()
                    keyboard?.hide()
                    open(panel)
                },
                width.testTag("settings_open_" + panel.screenId)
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

@Composable
private fun SettingsGrid(
    visible: Set<SettingPanel>,
    searching: Boolean,
    cell: @Composable (SettingPanel, Modifier) -> Unit,
) {
    InstrumentPlate {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (!searching && maxWidth >= 600.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                settingsSections.forEach { (title, panels) ->
                    val matching = panels.filter { it in visible }
                    if (matching.isEmpty()) return@forEach
                    Column {
                        GroupLegend(title)
                        matching.chunked(columns).forEachIndexed { index, row ->
                            if (index > 0) HorizontalDivider(color = LightGuide.outlineMuted)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { panel -> cell(panel, Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
