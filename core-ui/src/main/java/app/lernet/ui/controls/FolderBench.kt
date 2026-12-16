package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.model.FolderConnection
import app.lernet.engine.boost.BoostRuntime
import app.lernet.engine.text.ConfigListWords
import app.lernet.engine.text.ShelfReadings

class FolderBenchState(
    val name: String,
    val readings: ShelfReadings,
    val autoSwap: Boolean,
    val folderId: String,
    val members: List<String>,
    val connection: FolderConnection,
    val session: BoostSession,
    val runtime: BoostRuntime?,
)

class FolderControls(
    val close: () -> Unit,
    val probe: () -> Unit,
    val settings: () -> Unit,
    val boost: () -> Unit,
    val swap: (Boolean) -> Unit,
    val rules: () -> Unit,
) {
    internal fun open(action: () -> Unit) {
        close()
        action()
    }
}

class FolderLibrary(
    val add: (() -> Unit)?,
    val subscription: (() -> Unit)?,
    val refresh: (() -> Unit)?,
    val export: () -> Unit,
    val rename: () -> Unit,
    val remove: () -> Unit,
) {
    internal val owned get() = subscription != null
}

@Composable
fun FolderBench(state: FolderBenchState, controls: FolderControls, library: FolderLibrary, order: ShelfOrder) {
    InstrumentDialog(
        onDismissRequest = controls.close,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LibraryMediaGlyph(folder = true)
                Text(if (library.owned) "Подписка" else "Папка", Modifier.weight(1f))
                Text(
                    ConfigListWords.configCount(state.readings.total),
                    style = MaterialTheme.typography.labelMedium, color = LightGuide.muted,
                )
            }
        },
        scroll = rememberScrollState(),
        layout = DialogLayout(viewport = Modifier.testTag("library_folder_panel")),
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                state.Measurement(controls, library)
                state.Connection(controls)
                library.Actions(controls, order, state.readings.total)
            }
        },
        confirmButton = {
            InstrumentAuxKey(controls.close, Modifier.fillMaxWidth()) { Text("Закрыть") }
        },
    )
}

@Composable
private fun FolderBenchState.Measurement(controls: FolderControls, library: FolderLibrary) {
    Text(
        name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 12.dp, vertical = 6.dp),
        color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium
    )
    if (readings.total > 0) {
        InstrumentJackRow(
            if (readings.pending > 0) "Проверяем папку…" else "Проверить папку", readings.detail, "", controls.probe,
            Modifier.testTag("library_folder_probe"), enabled = readings.pending == 0
        )
    } else {
        Text(
            if (library.owned) "Обновите список, чтобы получить конфиги." else "Добавьте первый конфиг в папку.",
            color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
        )
        library.add?.let { InstrumentCommand({ controls.open(it) }, Modifier.fillMaxWidth()) { Text("Добавить конфиг сюда") } }
    }
}

@Composable
private fun FolderBenchState.Connection(controls: FolderControls) {
    val ids = remember(members) { members.toSet() }
    val observed = runtime?.activity?.collectAsState()?.value
    val signal = boostSignal(folderId, ids, connection, session, observed)
    InstrumentJackRow(
        "Настройки выхода папки", "Порядок, страны и резерв", "", { controls.open(controls.settings) },
        Modifier.testTag("library_folder_settings")
    )
    InstrumentJackRow(
        "Boost", "Смена выхода по отдельным сервисам", signal.spoken,
        { controls.open(controls.boost) }, Modifier.testTag("library_folder_boost"), valueColor = signal.tone
    )
    InstrumentToggleRow(
        autoSwap,
        controls.swap,
        Modifier.fillMaxWidth().testTag("library_folder_swap"),
        layout = ToggleLayout(padding = PaddingValues(5.dp)),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Автосмена конфига", style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink)
            Text(
                if (readings.total < 2) "Для резерва нужны два конфига" else "Если текущий выход недоступен",
                color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
            )
        }
    }
    InstrumentJackRow("Правила папки", "", "", { controls.open(controls.rules) }, Modifier.testTag("library_folder_rules"))
}

@Composable
private fun FolderLibrary.Actions(controls: FolderControls, order: ShelfOrder, count: Int) {
    GroupLegend("Библиотека")
    subscription?.let { InstrumentJackRow("Сведения о подписке", "Источник и расписание", "", { controls.open(it) }) }
    refresh?.let { InstrumentJackRow("Обновить список", "", "", { controls.open(it) }) }
    if (count > 0) add?.let { InstrumentJackRow("Добавить конфиг сюда", "", "", { controls.open(it) }) }
    InstrumentJackRow("Переименовать", "", "", { controls.open(rename) })
    order.Keys(controls.close)
    InstrumentJackRow("Экспортировать папку", "", "", { controls.open(export) })
    InstrumentAuxKey({ controls.open(remove) }, Modifier.fillMaxWidth().testTag("library_folder_delete")) {
        Text(if (owned) "Удалить подписку" else "Удалить папку", color = LightGuide.problem)
    }
}
