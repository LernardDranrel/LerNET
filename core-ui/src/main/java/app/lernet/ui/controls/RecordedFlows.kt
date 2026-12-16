package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lernet.engine.policy.FlowInspection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun recordedEndpoint(destination: String, port: Int?): String {
    if (port == null ||
        destination.endsWith("]:$port") ||
        destination.count { it == ':' } == 1 &&
        destination.endsWith(":$port")
    ) {
        return destination
    }
    val host = if (':' in destination && !destination.startsWith("[")) "[$destination]" else destination
    return "$host:$port"
}

/** A list snapshot for choosing an example. The caller supplies payload-free copies. */
class RecordedFlow<T>(
    val item: T,
    val id: String,
    val application: String,
    val destination: String,
    val transport: String,
    val startedAtMs: Long?,
    val active: Boolean?,
    val selected: Boolean,
    val details: List<String>,
)

@Composable
fun <T> RecordedFlowPicker(
    title: String,
    capture: () -> List<RecordedFlow<T>>,
    partial: Boolean,
    dismiss: () -> Unit,
    action: String = "Использовать в примере",
    select: (T) -> Unit,
) {
    // Freeze the result set at open. New traffic cannot move the intended
    // target under a finger, even when two rows have the same visible title.
    val snapshot = remember {
        capture().sortedWith(
            compareByDescending<RecordedFlow<T>> { it.startedAtMs ?: 0L }
                .thenByDescending { it.id.substringAfterLast(':').toLongOrNull() ?: 0L }
        )
    }
    val limited = remember { partial }
    val time = remember { SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT) }
    var query by remember { mutableStateOf("") }
    val rows = remember(snapshot, query) {
        val token = query.trim()
        if (token.isEmpty()) {
            snapshot
        } else {
            snapshot.filter { row ->
                row.application.contains(token, true) ||
                    row.destination.contains(token, true) ||
                    row.transport.contains(token, true) ||
                    row.details.any { it.contains(token, true) }
            }
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }
    InstrumentDialog(
        onDismissRequest = dismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (snapshot.isNotEmpty()) {
                    InstrumentSearch(
                        query, { query = it }, "Программа, адрес или порт", Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("flow_history_search")
                    )
                    Text(
                        (if (limited) "Неполный снимок" else "Снимок при открытии") + " · ${rows.size} из ${snapshot.size}",
                        color = if (limited) LightGuide.warning else LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
                DialogList(
                    Modifier.fillMaxWidth().heightIn(max = 410.dp).testTag("flow_history_list"),
                    state = list, verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (rows.isEmpty()) {
                        item {
                            Text(
                                if (snapshot.isEmpty()) {
                                    "В истории пока нет соединений. Можно создать свой пример."
                                } else {
                                    "Совпадений нет. Измените запрос или очистите поиск."
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    itemsIndexed(rows) { index, row ->
                        val started = remember(row) { row.startedAtMs?.takeIf { it > 0 }?.let { time.format(Date(it)) } }
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = 60.dp).phosphorDisplay()
                                .testTag("flow_history_item_$index").semantics { selected = row.selected }
                                .clickable(role = Role.Button, onClickLabel = action) { select(row.item) }
                                .padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                row.application, style = MaterialTheme.typography.labelLarge, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, color = LightGuide.ink
                            )
                            Text(
                                row.destination, style = MaterialTheme.typography.bodyMedium, maxLines = 3,
                                overflow = TextOverflow.Ellipsis, color = LightGuide.phosphor
                            )
                            val status = when (row.active) {
                                true -> "открыто"
                                false -> "завершено"
                                else -> "статус неизвестен"
                            }
                            Text(
                                listOfNotNull("Выбрано".takeIf { row.selected }, started, row.transport.takeIf { it.isNotBlank() }, status)
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (row.selected) LightGuide.warning else LightGuide.muted
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { InstrumentCommand(dismiss, Modifier.testTag("flow_history_close")) { Text("Закрыть") } },
    )
}

/** Capture only after an explicit request. A 500-row history must not
 * inflate the exit dialog or reorder entries while someone chooses one. */
@Composable
fun <T : Any> ExitHistoryButton(
    count: Int,
    partial: Boolean,
    historyChange: Long,
    capture: () -> List<RecordedFlow<T>>,
    details: @Composable (T, () -> Unit) -> Unit,
) {
    var open by remember(historyChange) { mutableStateOf(false) }
    var selected by remember(historyChange) { mutableStateOf<T?>(null) }
    if (count > 0) {
        InstrumentKey({ open = true }, Modifier.fillMaxWidth().testTag("exit_history")) {
            Text("Соединения в журнале · $count")
        }
    } else {
        Text(
            "Для этого выхода в журнале пока нет соединений.", style = MaterialTheme.typography.bodySmall,
            color = LightGuide.muted
        )
    }
    if (open) {
        RecordedFlowPicker(
            "Соединения выхода", capture, partial,
            dismiss = { open = false }, action = "Открыть соединение"
        ) { choice ->
            open = false
            selected = choice
        }
    }
    selected?.let { details(it) { selected = null } }
}

/** Each stroke is one real observation. Heights are relative to the largest
 * visible transfer. An absent sample leaves no decorative activity. */
@Composable
fun FlowTransferKey(inspection: FlowInspection?, open: () -> Unit) {
    val events = inspection?.transfers?.takeLast(FlowInspection.TRANSFER_LIMIT).orEmpty()
    if (events.isEmpty()) return
    val peak = events.maxOf { it.bytes }.coerceAtLeast(1L).toFloat()
    val outgoing = LightGuide.warning
    val incoming = LightGuide.accent
    val rail = LightGuide.muted.copy(alpha = .46f)
    InstrumentAuxKey(
        open,
        Modifier.heightIn(min = 48.dp).widthIn(min = 78.dp)
            .testTag("flow_quick_data").semantics { contentDescription = "Открыть передачи, всего ${inspection?.transferCount}" },
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Canvas(Modifier.width(58.dp).height(18.dp)) {
                val center = size.height / 2
                val pitch = size.width / FlowInspection.TRANSFER_LIMIT
                drawLine(rail, Offset(0f, center), Offset(size.width, center), 1.dp.toPx())
                events.forEachIndexed { index, event ->
                    val x = pitch * (index + FlowInspection.TRANSFER_LIMIT - events.size + .5f)
                    val height = center * (event.bytes.toFloat() / peak).coerceIn(.18f, 1f)
                    drawLine(
                        if (event.upload) outgoing else incoming,
                        Offset(x, center), Offset(x, center + if (event.upload) -height else height), pitch * .64f
                    )
                }
            }
            Text("Передачи", style = MaterialTheme.typography.labelSmall)
        }
    }
}
