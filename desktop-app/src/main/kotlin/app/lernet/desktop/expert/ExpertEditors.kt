package app.lernet.desktop.expert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lernet.desktop.RouteCommit
import app.lernet.desktop.RouteEditorModal
import app.lernet.routing.policy.ProfileExitPolicy
import app.lernet.ui.controls.ChoiceSheet
import app.lernet.ui.controls.ExitTimingEditor
import app.lernet.ui.controls.InstrumentKey
import app.lernet.ui.controls.InstrumentMenu
import app.lernet.ui.controls.InstrumentMenuItem
import app.lernet.ui.controls.InstrumentToggleRow
import app.lernet.ui.controls.ToggleLayout
import app.lernet.ui.controls.rememberExitTiming

@Composable
internal fun ExpertProfileLifecycleEditor(
    profileId: String,
    state: ExpertUiState,
    onDismiss: () -> Unit,
    pending: Boolean = false,
    onSave: (ProfileExitPolicy) -> Unit,
) {
    val policy = remember(profileId) {
        state.draft.profilePolicies.firstOrNull { it.profileId == profileId } ?: ProfileExitPolicy(profileId)
    }
    val timing = rememberExitTiming(policy.lifecycle, profileId)
    RouteEditorModal(
        "Холодный старт конфига",
        onDismiss,
        RouteCommit(
            { timing.value()?.let { onSave(policy.copy(lifecycle = it)) } },
            canSave = timing.value() != null && !pending && !state.busy,
            modified = timing.modified,
            pending = pending,
        ),
    ) {
        EditorPersistenceNotice(state, pending)
        Text(
            state.profiles.firstOrNull { it.id == profileId }?.name ?: "Конфиг недоступен", color = ExpertColors.text,
            fontWeight = FontWeight.SemiBold
        )
        ExitTimingEditor(timing, enabled = !pending)
        ExpertMessage(
            "Самостоятельный выход конфига",
            "Эти настройки действуют при прямом выборе кассеты. У папки и у канала свои настройки запуска."
        )
    }
}

@Composable
internal fun EditorPersistenceNotice(state: ExpertUiState, pending: Boolean) {
    if (pending) ExpertMessage("Сохраняем черновик", "Окно закроется после подтверждения записи. Активная сеть не изменяется.")
    state.error?.let { ExpertMessage("Изменение не подтверждено", it, error = true) }
}

@Composable
internal fun <T> ExpertSelect(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    disabledOptions: Set<T> = emptySet(),
    enabled: Boolean = true,
    tag: String? = null,
    onChange: (T) -> Unit
) {
    // ChoiceSheet uses row indices for generic values. Never let a refresh
    // silently bind an open option to another network interface.
    var expanded by remember(options, selected, disabledOptions, enabled) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = ExpertColors.muted, fontSize = 12.sp)
        Box {
            InstrumentKey(
                onClick = { expanded = true }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).then(if (tag == null) Modifier else Modifier.testTag(tag))
            ) {
                Text(options.firstOrNull { it.first == selected }?.second ?: "Сохранённое значение недоступно", Modifier.weight(1f))
                Text("▾")
            }
            if (expanded && options.size > 6) {
                ChoiceSheet(
                    label, options.mapIndexed { i, option -> i.toString() to option.second },
                    { expanded = false }, enabled = { options[it.toInt()].first !in disabledOptions },
                    chosen = options.indexOfFirst { it.first == selected }.takeIf { it >= 0 }?.toString()
                ) { key ->
                    expanded = false
                    onChange(options[key.toInt()].first)
                }
            } else {
                InstrumentMenu(expanded, onDismissRequest = { expanded = false }) {
                    options.forEachIndexed { index, option ->
                        InstrumentMenuItem(
                            text = { Text(option.second) },
                            trailingIcon = { if (option.first == selected) Text("✓") },
                            modifier = Modifier.then(if (tag == null) Modifier else Modifier.testTag("$tag:$index")),
                            enabled = option.first !in disabledOptions, onClick = {
                                expanded = false
                                onChange(option.first)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExpertToggle(
    title: String,
    explanation: String,
    value: Boolean,
    enabled: Boolean = true,
    tag: String? = null,
    onChange: (Boolean) -> Unit
) {
    InstrumentToggleRow(
        value,
        onChange,
        Modifier.fillMaxWidth().then(if (tag == null) Modifier else Modifier.testTag(tag)),
        enabled,
        layout = ToggleLayout(gap = 12.dp, padding = PaddingValues(vertical = 4.dp)),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = ExpertColors.text, fontWeight = FontWeight.Medium)
            Text(explanation, color = ExpertColors.muted, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}
