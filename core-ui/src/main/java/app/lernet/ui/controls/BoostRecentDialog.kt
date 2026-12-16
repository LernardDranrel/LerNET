package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.engine.boost.BoostExitLabels
import app.lernet.engine.boost.BoostRecentTraffic
import app.lernet.engine.boost.BoostTrafficInspection
import app.lernet.engine.boost.BoostVisitedHost
import app.lernet.engine.boost.BoostWindow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** Names and search text live only in this open sheet. Do not put either in saved state or list keys. */
@Composable
internal fun BoostRecentDialog(
    inspection: BoostTrafficInspection,
    window: BoostWindow,
    labels: BoostExitLabels,
    close: () -> Unit,
) {
    var visible by remember(window) { mutableStateOf(true) }
    if (!visible) return
    fun dismiss() {
        if (!visible) return
        visible = false
        close()
    }
    var refresh by remember(window) { mutableIntStateOf(0) }
    var reading by remember(window, refresh) { mutableStateOf<BoostRecentTraffic?>(null) }
    var loading by remember(window, refresh) { mutableStateOf(true) }
    LaunchedEffect(window, refresh) {
        val result = inspection.read(window)
        if (!visible) return@LaunchedEffect
        reading = result
        loading = false
        delay(90_000)
        reading = null
    }
    InstrumentDialog(
        onDismissRequest = ::dismiss,
        title = { Text("Домены за 90 с") },
        text = {
            val result = reading
            if (result == null) {
                Text(if (loading) "Открываем список…" else "Список скрыт. Нажмите «Обновить», чтобы увидеть свежие данные.")
            } else {
                val names = remember(window, result) { labels }
                RecentList(result, names, window.network.label)
            }
        },
        confirmButton = {
            LightGuideKey("Готово", ::dismiss, Modifier.fillMaxWidth().testTag("boost_recent_done"))
        },
        dismissButton = {
            val version = refresh
            val listed = reading != null
            val ready = !loading
            key(window, version, listed, ready) {
                InstrumentAuxKey(
                    {
                        if (visible && ready && version == refresh && listed == (reading != null)) refresh++
                    },
                    Modifier.fillMaxWidth().testTag("boost_recent_refresh"), enabled = ready,
                ) { Text("Обновить") }
            }
        },
    )
}

@Composable
private fun RecentList(reading: BoostRecentTraffic, labels: BoostExitLabels, network: String) {
    val clock = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
    var search by remember(reading) { mutableStateOf("") }
    var misses by remember(reading) { mutableStateOf(false) }
    val list = rememberLazyListState()
    val rows = remember(reading, search, misses) {
        val query = search.trim()
        reading.rows.filter { (!misses || it.counts.unanswered > 0) && it.domain.contains(query, ignoreCase = true) }
    }
    LaunchedEffect(misses, search) { list.scrollToItem(0) }
    DialogList(Modifier.fillMaxWidth().testTag("boost_recent_list"), list, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("$network · снимок в ${clock.format(Date(reading.atMs))}", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Только учтённые соединения. Просмотр не отправляет запросов. Через 90 секунд список скроется.",
                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                )
                if (reading.incomplete) {
                    Text("В сеансе были пропуски наблюдения.", color = LightGuide.warning, style = MaterialTheme.typography.bodySmall)
                }
                if (reading.rows.size > 5) {
                    InstrumentSearch(
                        search, { search = it }, "Найти домен", Modifier.fillMaxWidth(),
                        inputModifier = Modifier.testTag("boost_recent_search")
                    )
                }
                if (reading.total.unanswered > 0 && reading.rows.any { it.counts.unanswered == 0L }) {
                    InstrumentCheckLine(
                        "Только с попытками без ответа", misses,
                        modifier = Modifier.testTag("boost_recent_unanswered")
                    ) { misses = it }
                }
            }
        }
        if (rows.isEmpty()) {
            item {
                Text(
                    if (reading.rows.isEmpty()) "За последние 90 секунд нет соединений с результатом." else "Совпадений нет.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        items(rows) { row ->
            RecentHost(row, clock.format(Date(row.latestMs)), labels.liveTitle(row.exit) ?: "Название выхода недоступно")
        }
    }
}

@Composable
private fun RecentHost(row: BoostVisitedHost, time: String, exit: String) {
    val count = row.counts
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(row.domain, style = MaterialTheme.typography.titleSmall)
        Text("$time · $exit", style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
        Text(
            "С ответом · ${count.replied}  Без ответа · ${count.unanswered}",
            color = if (count.unanswered > 0) LightGuide.warning else LightGuide.accent,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
