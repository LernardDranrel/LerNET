package app.lernet.ui.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.config.model.ProfileFacts

/** Resolve facts lazily for the two chosen cassettes, even in a large subscription. */
class ComparisonSlot(
    val id: String,
    val name: String,
    val folder: String,
    val protocol: String,
    val facts: () -> ProfileFacts
)

@Composable
fun CompareProfiles(firstId: String, profiles: List<ComparisonSlot>, close: () -> Unit) {
    var secondId by remember(firstId) { mutableStateOf<String?>(null) }
    var query by remember(firstId) { mutableStateOf("") }
    var differencesOnly by remember(firstId) { mutableStateOf(true) }
    var swapped by remember(firstId) { mutableStateOf(false) }
    val first = profiles.firstOrNull { it.id == firstId }
    val other = profiles.firstOrNull { it.id == secondId }
    if (first == null || profiles.size < 2) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val options = remember(profiles, first, query) {
        profiles.filter {
            it.id != firstId &&
                (
                    it.name.contains(query.trim(), true) ||
                        it.folder.contains(query.trim(), true) ||
                        it.protocol.contains(query.trim(), true)
                    )
        }
            .sortedByDescending { it.folder == first.folder }
    }
    // Keep the shelf position while viewing a pair. A different pair starts at its own heading.
    // Forcing scrollToItem during the first layout can re-enter measurement on desktop.
    val shelf = key(firstId, query) { rememberLazyListState() }
    val table = key(firstId, other?.id, differencesOnly) { rememberLazyListState() }
    InstrumentDialog(
        close, title = { Text("Сравнение конфигов") }, text = {
            if (other == null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("С чем сравнить «" + first.name + "»?", style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    InstrumentSearch(
                        query,
                        { query = it },
                        "Имя, папка или протокол",
                        Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("compare_search")
                    )
                    DialogList(Modifier.weight(1f, fill = false).testTag("compare_choices"), state = shelf) {
                        if (options.isEmpty()) {
                            item {
                                Text("Совпадений нет. Измените запрос или очистите поиск.", style = MaterialTheme.typography.bodyMedium)
                                InstrumentAuxKey({ query = "" }, Modifier.fillMaxWidth()) { Text("Сбросить поиск") }
                            }
                        }
                        items(options, key = { it.id }) { item ->
                            InstrumentJackRow(
                                item.name, item.folder, item.protocol, { secondId = item.id },
                                Modifier.testTag("compare_pick_" + item.id)
                            )
                        }
                    }
                }
            } else {
                val a = if (swapped) other else first
                val b = if (swapped) first else other
                val left = remember(a) { a.facts() }
                val right = remember(b) { b.facts() }
                val rows = remember(left, right) { left.against(right) }
                val changed = rows.count { it.different }
                DialogList(
                    state = table, modifier = Modifier.fillMaxWidth().testTag("compare_table"),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    item {
                        Column(Modifier.fillMaxWidth().phosphorDisplay().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("А" to a, "Б" to b).forEach { (mark, slot) ->
                                Text(
                                    mark + "   " + slot.name + "  ·  " + slot.folder, color = LightGuide.phosphor,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            "Различий · " + changed + " из " + rows.size, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("compare_count")
                        )
                        Text(
                            "Сравниваются выбранные выходы и настройки профиля. Пароли, ключи, содержимое DNS и расширений исключены.",
                            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                        )
                        if (!left.readable || !right.readable) {
                            Text("Не удалось прочитать один из выходов. Сравнение неполное.", color = LightGuide.warning)
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            InstrumentAuxKey({ differencesOnly = !differencesOnly }, Modifier.weight(1f).testTag("compare_toggle")) {
                                Text(if (differencesOnly) "Все поля" else "Только различия")
                            }
                            InstrumentAuxKey({ swapped = !swapped }, Modifier.weight(1f).testTag("compare_swap")) {
                                Text("Поменять А и Б")
                            }
                        }
                    }
                    if (differencesOnly && changed == 0) {
                        item {
                            Text("По видимым параметрам конфиги совпадают.", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    items(rows.filter { !differencesOnly || it.different }, key = { it.name }) { row -> ComparisonRow(row) }
                }
            }
        }, confirmButton = {
            InstrumentCommand(close, Modifier.testTag("compare_close")) { Text("Закрыть") }
        },
        dismissButton = if (other == null) {
            null
        } else {
            (
                {
                    InstrumentAuxKey({
                        secondId = null
                        swapped = false
                    }, Modifier.testTag("compare_back")) { Text("К выбору") }
                }
                )
        }
    )
}

@Composable
private fun ComparisonRow(row: ProfileFacts.Row) {
    Column(
        Modifier.fillMaxWidth().background(LightGuide.well, InstrumentShapes.small).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            InstrumentLamp(if (row.different) LightGuide.warning else LightGuide.rim)
            Text(row.name, style = MaterialTheme.typography.labelLarge, color = LightGuide.muted)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 380.dp * LocalDensity.current.fontScale || maxOf(row.first.length, row.second.length) > 24

            @Composable fun Value(mark: String, text: String, modifier: Modifier = Modifier) {
                Text(
                    mark + "    " + text, modifier, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (row.different) FontWeight.SemiBold else FontWeight.Normal
                )
            }
            if (narrow) {
                Column {
                    Value("А", row.first)
                    Value("Б", row.second)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Value("А", row.first, Modifier.weight(1f))
                    Value("Б", row.second, Modifier.weight(1f))
                }
            }
        }
    }
}
