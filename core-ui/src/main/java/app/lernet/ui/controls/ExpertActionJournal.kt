package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.ExpertReason
import app.lernet.engine.policy.ExpertReasonLevel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private data class ActionLine(val event: ExpertReason, val timestamp: String) {
    val important get() = event.level != ExpertReasonLevel.INFO
    val levelTitle get() = when (event.level) {
        ExpertReasonLevel.INFO -> "Событие"
        ExpertReasonLevel.WARNING -> "Предупреждение"
        ExpertReasonLevel.ERROR -> "Ошибка"
    }
    fun matches(query: String): Boolean = query.isEmpty() ||
        timestamp.contains(query) ||
        levelTitle.contains(query, ignoreCase = true) ||
        event.message.contains(query, ignoreCase = true)
}

/** The controller appends already-redacted events. Arrival order survives wall-clock corrections.
 * Keep searches in memory and leave the row being read anchored as new decisions arrive. */
@Composable
fun ExpertActionJournal(events: List<ExpertReason>, modifier: Modifier = Modifier, showConnections: () -> Unit) {
    var search by remember { mutableStateOf("") }
    var important by remember { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val entries = remember(events, zone) {
        val format = DateTimeFormatter.ofPattern("dd.MM.yyyy · HH:mm:ss", Locale.ROOT).withZone(zone)
        events.asReversed().map { event -> ActionLine(event, format.format(Instant.ofEpochMilli(event.atMs))) }
    }
    val all = remember(entries, search) {
        val query = search.trim()
        entries.filter { it.matches(query) }
    }
    val priority = remember(all) { all.filter { it.important } }
    val visible = if (important) priority else all
    val list = rememberLazyListState()
    val below by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val scope = rememberCoroutineScope()
    Column(modifier) {
        if (below && events.isNotEmpty()) {
            InstrumentAuxKey(
                { scope.launch { list.scrollToItem(0) } },
                Modifier.fillMaxWidth().testTag("expert_actions_top")
            ) {
                Text("К новым событиям и поиску")
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("expert_actions_journal"),
            state = list, contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            if (events.isEmpty()) {
                item {
                    EmptySignalPanel(
                        "Событий пока нет", "Здесь появятся решения LerNET о схеме, проверках и смене выхода.",
                        action = "К соединениям", onAction = showConnections,
                    )
                }
            } else {
                item(key = "filters") {
                    ActionFilters(search, { search = it }, important, { important = it }, priority.size)
                    val summary = when {
                        search.isNotBlank() || important -> "Найдено · ${visible.size} из ${entries.size}"
                        events.first().sequence > 1 -> "Последние ${entries.size} событий"
                        else -> "Действия и решения"
                    }
                    Text(
                        "$summary · новые сверху", Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                    )
                }
                if (visible.isEmpty()) {
                    item {
                        EmptySignalPanel(
                            "Совпадений нет", "Измените запрос или вернитесь ко всем событиям.",
                            action = "Сбросить фильтры", onAction = {
                                search = ""
                                important = false
                            }
                        )
                    }
                }
                items(visible, key = { it.event.sequence }) { ActionRow(it) }
            }
        }
    }
}

@Composable
private fun ActionFilters(search: String, onChange: (String) -> Unit, important: Boolean, select: (Boolean) -> Unit, count: Int) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 310.dp * LocalDensity.current.fontScale
        val filter: @Composable (Modifier) -> Unit = { modifier ->
            InstrumentChoice(
                important, { select(!important) }, { Text("Важные · $count") },
                modifier.testTag("expert_actions_important")
            )
        }
        val input: @Composable (Modifier) -> Unit = { modifier ->
            InstrumentSearch(
                search, onChange, "Текст или время", modifier, wellHeight = 46.dp,
                inputModifier = Modifier.testTag("expert_actions_search")
            )
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                input(Modifier.fillMaxWidth())
                filter(Modifier.fillMaxWidth())
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                input(Modifier.weight(1f))
                filter(Modifier)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionRow(line: ActionLine) {
    val tone = when (line.event.level) {
        ExpertReasonLevel.INFO -> LightGuide.accent
        ExpertReasonLevel.WARNING -> LightGuide.warning
        ExpertReasonLevel.ERROR -> LightGuide.problem
    }
    InstrumentPlate(Modifier.testTag("expert_action_${line.event.sequence}")) {
        FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                Modifier.padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                InstrumentLamp(tone)
                Text(line.levelTitle, color = tone, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            Text(line.timestamp, color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
        }
        Text(line.event.message, color = LightGuide.ink, style = MaterialTheme.typography.bodyMedium)
    }
}
