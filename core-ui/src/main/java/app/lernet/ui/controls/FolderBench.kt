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

/** Folder commands have the same order and the same scope on both shelves. */
@Composable
fun FolderBench(
    name: String,
    readings: ShelfReadings,
    autoSwap: Boolean,
    folderId: String,
    members: List<String>,
    connection: FolderConnection,
    session: BoostSession,
    runtime: BoostRuntime?,
    close: () -> Unit,
    probe: () -> Unit,
    settings: () -> Unit,
    boost: () -> Unit,
    swap: (Boolean) -> Unit,
    rules: () -> Unit,
    add: (() -> Unit)?,
    subscription: (() -> Unit)?,
    refresh: (() -> Unit)?,
    export: () -> Unit,
    rename: () -> Unit,
    remove: () -> Unit,
    earlier: (() -> Unit)?,
    later: (() -> Unit)?,
) {
    val owned = subscription != null
    val ids = remember(members) { members.toSet() }
    val observed = runtime?.activity?.collectAsState()?.value
    val signal = boostSignal(folderId, ids, connection, session, observed)
    fun open(action: () -> Unit) {
        close()
        action()
    }
    InstrumentDialog(
        onDismissRequest = close, title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LibraryMediaGlyph(folder = true)
                Text(if (owned) "Подписка" else "Папка", Modifier.weight(1f))
                Text(ConfigListWords.configCount(readings.total), style = MaterialTheme.typography.labelMedium, color = LightGuide.muted)
            }
        },
        scroll = rememberScrollState(), viewport = Modifier.testTag("library_folder_panel"),
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    name, Modifier.fillMaxWidth().paperStock().padding(horizontal = 12.dp, vertical = 6.dp),
                    color = LightGuide.paperInk, style = MaterialTheme.typography.titleMedium
                )
                if (readings.total > 0) {
                    InstrumentJackRow(
                        if (readings.pending > 0) "Проверяем папку…" else "Проверить папку", readings.detail, "", probe,
                        Modifier.testTag("library_folder_probe"), enabled = readings.pending == 0
                    )
                } else {
                    Text(
                        if (owned) "Обновите список, чтобы получить конфиги." else "Добавьте первый конфиг в папку.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium
                    )
                    add?.let { InstrumentCommand({ open(it) }, Modifier.fillMaxWidth()) { Text("Добавить конфиг сюда") } }
                }
                InstrumentJackRow(
                    "Настройки выхода папки", "Порядок, страны и резерв", "", { open(settings) },
                    Modifier.testTag("library_folder_settings")
                )
                InstrumentJackRow(
                    "Boost", "Смена выхода по отдельным сервисам", signal.spoken,
                    { open(boost) }, Modifier.testTag("library_folder_boost"), valueColor = signal.tone
                )
                InstrumentToggleRow(
                    autoSwap, swap, Modifier.fillMaxWidth().testTag("library_folder_swap"),
                    padding = PaddingValues(5.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Автосмена конфига", style = MaterialTheme.typography.bodyMedium, color = LightGuide.ink)
                        Text(
                            if (readings.total < 2) "Для резерва нужны два конфига" else "Если текущий выход недоступен",
                            color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                InstrumentJackRow("Правила папки", "", "", { open(rules) }, Modifier.testTag("library_folder_rules"))
                GroupLegend("Библиотека")
                subscription?.let { InstrumentJackRow("Сведения о подписке", "Источник и расписание", "", { open(it) }) }
                refresh?.let { InstrumentJackRow("Обновить список", "", "", { open(it) }) }
                if (readings.total > 0) add?.let { InstrumentJackRow("Добавить конфиг сюда", "", "", { open(it) }) }
                InstrumentJackRow("Переименовать", "", "", { open(rename) })
                if (earlier != null || later != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InstrumentAuxKey({ earlier?.let { open(it) } }, Modifier.weight(1f), enabled = earlier != null) { Text("↑ Выше") }
                        InstrumentAuxKey({ later?.let { open(it) } }, Modifier.weight(1f), enabled = later != null) { Text("↓ Ниже") }
                    }
                }
                InstrumentJackRow("Экспортировать папку", "", "", { open(export) })
                InstrumentAuxKey({ open(remove) }, Modifier.fillMaxWidth().testTag("library_folder_delete")) {
                    Text(if (owned) "Удалить подписку" else "Удалить папку", color = LightGuide.problem)
                }
            }
        }, confirmButton = {
            InstrumentAuxKey(close, Modifier.fillMaxWidth()) { Text("Закрыть") }
        }
    )
}
