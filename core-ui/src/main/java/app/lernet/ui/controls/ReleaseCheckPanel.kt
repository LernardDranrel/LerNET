package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.update.UpdateState
import app.lernet.engine.text.SettingsWords

@Composable
fun ReleaseCheckPanel(state: UpdateState, onCheck: () -> Unit) {
    val status: @Composable (Modifier) -> Unit = { width ->
        Column(width.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink)
            if (!state.checking) {
                state.lastAttemptLabel?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
                }
            }
        }
    }
    val key: @Composable (Modifier) -> Unit = { width ->
        InstrumentAuxKey(
            onClick = onCheck, enabled = !state.checking,
            modifier = width.heightIn(min = 48.dp).testTag("settings_updates_now")
        ) {
            Text(if (state.checking) "Проверяем…" else SettingsWords.UPDATES_NOW)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.preferenceError) {
            Text(
                "Не удалось прочитать или сохранить настройки проверки. Проверьте доступ к хранилищу.",
                color = LightGuide.warning, style = MaterialTheme.typography.bodySmall
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 430.dp * LocalDensity.current.fontScale) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    status(Modifier.fillMaxWidth())
                    key(Modifier.fillMaxWidth())
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    status(Modifier.weight(1f))
                    key(Modifier)
                }
            }
        }
        state.published?.takeIf { it.notes.isNotBlank() }?.let { release ->
            var open by rememberSaveable(release.version) { mutableStateOf(false) }
            InstrumentJackRow(
                "Что нового в v${release.version}", "", if (open) "Свернуть" else "Прочитать",
                { open = !open }, Modifier.testTag("settings_release_notes")
            )
            if (open) {
                SelectionContainer {
                    Text(release.notes, style = MaterialTheme.typography.bodySmall, color = LightGuide.ink)
                }
            }
        }
    }
}
