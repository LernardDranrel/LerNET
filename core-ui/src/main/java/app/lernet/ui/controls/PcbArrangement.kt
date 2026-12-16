package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Recentring is immediate. Losing manual placements needs the exact set shown on the board. */
@Composable
fun rememberBoardAlignment(
    owner: Any?,
    positions: Map<String, *>,
    enabled: Boolean,
    align: () -> Unit,
): () -> Unit {
    var offered by remember(owner) { mutableStateOf<Map<String, *>?>(null) }
    offered?.let { seen ->
        val changed = positions != seen
        val dismiss = { offered = null }
        InstrumentDialog(dismiss, title = { Text("Выровнять схему?") }, scroll = rememberScrollState(), text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (changed) {
                    Text(
                        "Положение узлов изменилось. Проверь схему и открой выравнивание заново.",
                        Modifier.testTag("board_align_changed"), color = LightGuide.warning
                    )
                } else {
                    Text("Закреплено вручную · ${seen.size}", Modifier.testTag("board_align_count"))
                    Text("Узлы вернутся на свои места по сетке. Правила, связи и текущее подключение сохранятся.")
                }
            }
        }, confirmButton = {
            InstrumentCommand({
                if (enabled && !changed && offered == seen) {
                    dismiss()
                    align()
                }
            }, Modifier.testTag("board_align_confirm"), enabled = enabled && !changed) { Text("Выровнять") }
        }, dismissButton = { InstrumentAuxKey(dismiss, Modifier.testTag("board_align_cancel")) { Text("Отмена") } })
    }
    return {
        if (enabled && offered == null) {
            if (positions.isEmpty()) align() else offered = positions.toMap()
        }
    }
}
