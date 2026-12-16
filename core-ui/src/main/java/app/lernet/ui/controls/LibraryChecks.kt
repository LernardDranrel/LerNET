package app.lernet.ui.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lernet.config.model.LibraryFilter
import app.lernet.engine.text.ShelfReadings

/** Viewing the last results must neither recheck a server nor change the current connection. */
@Composable
fun LibraryChecks(
    counts: ShelfReadings,
    filter: LibraryFilter,
    folder: String?,
    showFailed: () -> Unit,
    openBoost: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    counts.summary?.let { label ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).testTag("library_check_summary")
                .clickable(onClickLabel = "Разобрать проверки кассет", role = Role.Button) { open = true }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, Modifier.weight(1f), color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
            KeyIcon(KeyGlyph.Next, tint = LightGuide.accent)
        }
    }
    if (!open) return
    fun close() {
        open = false
    }
    InstrumentDialog(
        onDismissRequest = ::close, title = { Text("Проверки кассет") },
        scroll = rememberScrollState(), text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CheckBreakdown(counts)
                val failed = counts.checked - counts.answered
                if (failed > 0 && filter == LibraryFilter.ALL) {
                    InstrumentAuxKey({
                        close()
                        showFailed()
                    }, Modifier.fillMaxWidth().testTag("library_overview_failed")) {
                        Text("Показать без ответа · $failed")
                    }
                }
                Text(
                    "Проверки кассет не попадают в статистику Boost. Там учитываются соединения и проверки сервисов.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
                if (folder != null) {
                    InstrumentKey({
                        close()
                        openBoost()
                    }, Modifier.fillMaxWidth().testTag("library_overview_boost")) {
                        Text("Статистика Boost · $folder")
                    }
                }
            }
        }, confirmButton = {
            InstrumentAuxKey(::close, Modifier.fillMaxWidth().testTag("library_overview_close")) { Text("Назад") }
        }
    )
}

@Composable
private fun CheckBreakdown(counts: ShelfReadings) {
    if (counts.checked > 0) Text("С ответом / проверено", style = MaterialTheme.typography.labelLarge)
    if (counts.paths > 0) {
        ReplyBar("Полный путь", counts.pathReplies, counts.paths)
        Text(
            "Проверочный запрос через кассету. Остальные сайты могут работать иначе.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    if (counts.servers > 0) {
        ReplyBar("Сервер", counts.serverReplies, counts.servers)
        Text(
            "Обычная проверка неактивной кассеты обращается к серверу напрямую. " +
                "Его ответ ещё не подтверждает доступ к сайтам.",
            style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
        )
    }
    if (counts.pending > 0) Text("В очереди и в работе · ${counts.pending}")
    val missing = counts.total - counts.pending - counts.checked
    if (missing > 0) Text("Без замера · $missing", color = LightGuide.muted)
    if (counts.total == 0) Text("В этой выборке больше нет кассет.")
}

@Composable
private fun ReplyBar(label: String, ok: Int, total: Int) {
    val reply = LightGuide.success
    val absent = LightGuide.problem
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$label · $ok/$total", style = MaterialTheme.typography.titleSmall)
        Canvas(Modifier.fillMaxWidth().height(5.dp)) {
            drawRect(absent)
            if (ok > 0) drawRect(reply, size = Size(size.width * ok / total, size.height))
        }
    }
}
