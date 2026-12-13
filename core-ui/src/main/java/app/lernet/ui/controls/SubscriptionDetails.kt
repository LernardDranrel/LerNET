package app.lernet.ui.controls

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.subscription.SubscriptionSchedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reading the local schedule never triggers a refresh. Only the server name is shown. */
@Composable
fun SubscriptionDetails(folder: String, url: String, count: Int, read: (String) -> SubscriptionEntry?,
    request: (String) -> Unit, close: () -> Unit) {
    var loading by remember(url) { mutableStateOf(true) }
    var record by remember(url) { mutableStateOf<SubscriptionEntry?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    val host = remember(url) { runCatching { URI(url).host }.getOrNull() }
    LaunchedEffect(url) {
        val state = withContext(Dispatchers.IO) { runCatching { read(url) } }
        record = state.getOrNull()
        failed = state.isFailure
        loading = false
    }
    val entry = record
    val date = remember { SimpleDateFormat("dd.MM.yyyy  HH:mm", Locale.ROOT) }
    fun time(value: Long) = if (value > 0) date.format(Date(value)) else "Нет данных"
    InstrumentDialog(close, title = { Text("Подписка") }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(folder, style = MaterialTheme.typography.titleMedium)
            Column(Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("subscription_readings"),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InstrumentLamp(when {
                        failed || entry?.failedSinceSuccess == true -> LightGuide.warning
                        entry != null && entry.lastSuccessMs > 0 -> LightGuide.phosphor
                        else -> LightGuide.rim
                    })
                    Text(host ?: "Источник подписки", color = LightGuide.phosphor)
                }
                Text("Кассет в папке · " + count, color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
                when {
                    loading -> Text("Читаем расписание…")
                    failed -> Text("Не удалось прочитать расписание", color = LightGuide.warning)
                    entry == null -> Text("Время обновления пока неизвестно")
                    else -> {
                        if (entry.failedSinceSuccess) Text("Последняя попытка не удалась", color = LightGuide.warning)
                        Text("Успешная загрузка  ·  " + time(entry.lastSuccessMs))
                        if (entry.lastAttemptMs > entry.lastSuccessMs) Text("Последняя попытка  ·  " + time(entry.lastAttemptMs))
                    }
                }
            }
            if (entry != null) {
                val retry = entry.failedSinceSuccess && entry.lastAttemptMs > 0
                val due = SubscriptionSchedule.dueAt(entry)
                Text(if (retry) "Повтор после ошибки" else "Автообновление",
                    style = MaterialTheme.typography.titleSmall)
                Text(when {
                    due <= System.currentTimeMillis() -> "Срок уже наступил. LerNET проверит подписку при ближайшем проходе."
                    else -> "Не раньше " + time(due) + " по времени устройства."
                })
                val hours = SubscriptionSchedule.intervalMs(entry.intervalHours) / 3_600_000L
                Text("Обычный интервал · " + hours + " ч. Время следующей попытки может сдвигаться.",
                    color = LightGuide.muted, style = MaterialTheme.typography.bodySmall)
            }
            PrintedDivider()
            Text("При обновлении список в этой папке задаёт поставщик. Чтобы изменить отдельную кассету независимо, откройте её меню и выберите «Скопировать себе».",
                style = MaterialTheme.typography.bodyMedium)
        }
    }, dismissButton = { InstrumentAuxKey(close, Modifier.testTag("subscription_close")) { Text("Закрыть") } },
        confirmButton = { InstrumentCommand({ close(); request(url) }, Modifier.testTag("subscription_refresh")) { Text("Обновить") } })
}
