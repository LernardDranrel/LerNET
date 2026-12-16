package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.lernet.config.net.AppTraffic
import app.lernet.config.subscription.RefreshReceipt
import app.lernet.config.subscription.SubscriptionApproval
import app.lernet.config.subscription.SubscriptionEntry
import app.lernet.config.subscription.SubscriptionInUse
import app.lernet.config.subscription.SubscriptionNotice
import app.lernet.config.subscription.SubscriptionNotices
import app.lernet.config.subscription.SubscriptionSchedule
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SUBSCRIPTION_CHANGES_HINT =
    "При обновлении список в этой папке задаёт поставщик. " +
        "Чтобы изменить отдельную кассету независимо, откройте её меню и выберите «Скопировать себе»."

/** A separate target outside the folder's activation gesture. Opens the local receipt only. */
@Composable
fun SubscriptionNoticeKey(folderId: String, notice: SubscriptionNotice, open: () -> Unit) {
    val label = when (notice) {
        SubscriptionNotice.REVIEW -> "Сверить изменения защиты"
        SubscriptionNotice.WAITING -> "Обновление отложено"
        SubscriptionNotice.FAILED -> "Сбой обновления"
        SubscriptionNotice.UNREADABLE -> "Сбой расписания"
    }
    InstrumentAuxKey(
        open, Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).testTag("subscription_notice_$folderId")
    ) {
        Text(label, color = LightGuide.warning, style = MaterialTheme.typography.labelLarge)
    }
}

/** Reading the local schedule never triggers a refresh. Only the server name is shown. */
@Composable
fun SubscriptionDetails(
    folder: String,
    url: String,
    count: Int,
    read: (String) -> SubscriptionEntry?,
    request: (String) -> Unit,
    schedule: (suspend (String, Int?) -> SubscriptionEntry)? = null,
    waitForConnection: (suspend (String, Boolean) -> SubscriptionEntry)? = null,
    notices: SubscriptionNotices? = null,
    close: () -> Unit,
) {
    var loading by remember(url) { mutableStateOf(true) }
    var record by remember(url) { mutableStateOf<SubscriptionEntry?>(null) }
    var failed by remember(url) { mutableStateOf(false) }
    var saving by remember(url) { mutableStateOf(false) }
    var scheduleOpen by remember(url) { mutableStateOf(false) }
    var historyOpen by remember(url) { mutableStateOf(false) }
    var scheduleFailed by remember(url) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val host = remember(url) { runCatching { URI(url).host }.getOrNull() }
    LaunchedEffect(url, notices) {
        val state = withContext(Dispatchers.IO) { runCatching { read(url) } }
        record = state.getOrNull()
        failed = state.isFailure
        loading = false
    }
    val entry = record
    val date = remember { SimpleDateFormat("dd.MM.yyyy  HH:mm", Locale.ROOT) }
    fun time(value: Long) = if (value > 0) date.format(Date(value)) else "Нет данных"
    val back = { if (!saving) close() }
    InstrumentDialog(
        back, title = { Text("Подписка") }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(folder, style = MaterialTheme.typography.titleMedium)
                Column(
                    Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("subscription_readings"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InstrumentLamp(
                            when {
                                failed ||
                                    entry?.waitingForIdle == true ||
                                    entry?.failedSinceSuccess == true ||
                                    entry?.needsReview == true -> LightGuide.warning
                                entry != null && entry.lastSuccessMs > 0 -> LightGuide.phosphor
                                else -> LightGuide.rim
                            }
                        )
                        Text(host ?: "Источник подписки", color = LightGuide.phosphor)
                    }
                    Text("Кассет в папке · " + count, color = LightGuide.muted, style = MaterialTheme.typography.bodyMedium)
                    when {
                        loading -> Text("Читаем расписание…")
                        failed -> Text("Не удалось прочитать расписание", color = LightGuide.warning)
                        entry == null -> Text("Время обновления пока неизвестно")
                        else -> {
                            if (entry.failedSinceSuccess) Text("Последняя попытка не удалась", color = LightGuide.warning)
                            if (entry.needsReview) {
                                Text(
                                    SubscriptionApproval.postponed(entry.history.first().reviewCounts),
                                    Modifier.testTag("subscription_review_pending"), color = LightGuide.warning
                                )
                            }
                            if (entry.waitingForIdle) {
                                Text(
                                    SubscriptionInUse.DESCRIPTION,
                                    color = LightGuide.warning
                                )
                            }
                            if (entry.lastSuccessMs > 0) {
                                Text("Успешная загрузка  ·  " + time(entry.lastSuccessMs))
                            } else {
                                Text("На этом устройстве ещё не было успешной загрузки.")
                            }
                            if (entry.lastAttemptMs > entry.lastSuccessMs) Text("Последняя попытка  ·  " + time(entry.lastAttemptMs))
                        }
                    }
                }
                if (entry?.manualOnly == true) {
                    Text("Только вручную", style = MaterialTheme.typography.titleSmall)
                    Text("Папка останется без автоматических запросов. Чтобы получить новый список, нажмите «Обновить».")
                } else if (entry != null) {
                    val path by AppTraffic.bindings.collectAsState()
                    val waiting = entry.waitForLerNet && path.route !is AppTraffic.Route.Through
                    val retry = entry.failedSinceSuccess && entry.lastAttemptMs > 0
                    val due = SubscriptionSchedule.dueAt(entry)
                    Text(
                        when {
                            entry.waitingForIdle -> "Повтор после смены кассеты"
                            entry.needsReview -> "Следующая сверка подписки"
                            retry -> "Повтор после ошибки"
                            else -> "Автообновление"
                        },
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        when {
                            waiting && due <= System.currentTimeMillis() ->
                                "Срок наступил. Ждём обычный VPN или прокси LerNET."
                            entry.waitingForIdle && due <= System.currentTimeMillis() ->
                                "Срок наступил. Проверим список, когда кассета освободится."
                            due <= System.currentTimeMillis() -> "Срок уже наступил. LerNET проверит подписку при ближайшем проходе."
                            else -> "Не раньше " + time(due) + " по времени устройства."
                        }
                    )
                    if (entry.waitForLerNet) {
                        Text(
                            "Автозагрузка только при обычном подключении LerNET. Кнопка «Обновить» использует текущую сеть.",
                            Modifier.testTag("subscription_path_status"),
                            color = LightGuide.phosphor,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val hours = SubscriptionSchedule.intervalMs(entry.localHours ?: entry.intervalHours) / 3_600_000L
                    Text(
                        "Обычный интервал · " + hours + " ч. Время следующей попытки может сдвигаться.",
                        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
                    )
                }
                if (schedule != null) {
                    InstrumentAuxKey(
                        {
                            scheduleFailed = false
                            scheduleOpen = true
                        },
                        Modifier.fillMaxWidth().testTag("subscription_schedule"), enabled = !loading && !failed && !saving
                    ) {
                        Text(if (saving) "Сохраняем…" else "Изменить расписание")
                    }
                    if (scheduleFailed) Text("Не удалось сохранить расписание. Действуют прежние настройки.", color = LightGuide.warning)
                }
                if (!entry?.history.isNullOrEmpty()) {
                    val events = entry.history
                    InstrumentAuxKey(
                        { historyOpen = !historyOpen },
                        Modifier.fillMaxWidth().testTag("subscription_history")
                    ) {
                        Text(if (historyOpen) "Свернуть историю" else "История обновлений · ${events.size}")
                    }
                    if (historyOpen) {
                        Column(
                            Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            events.forEachIndexed { index, event ->
                                if (index > 0) PrintedDivider()
                                Text(time(event.timeMs), color = LightGuide.muted, style = MaterialTheme.typography.labelMedium)
                                Text(
                                    event.summary(),
                                    color = if (event.readFailed ||
                                        event.saveFailed ||
                                        event.waitingForIdle ||
                                        event.needsReview ||
                                        event.kept ||
                                        event.skipped > 0
                                    ) {
                                        LightGuide.warning
                                    } else {
                                        LightGuide.phosphor
                                    }
                                )
                            }
                        }
                    }
                }
                PrintedDivider()
                Text(
                    SUBSCRIPTION_CHANGES_HINT,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }, dismissButton = { InstrumentAuxKey(back, Modifier.testTag("subscription_close"), !saving) { Text("Закрыть") } },
        confirmButton = {
            InstrumentCommand({
                close()
                request(url)
            }, Modifier.testTag("subscription_refresh"), !saving) { Text("Обновить") }
        }
    )
    if (scheduleOpen && schedule != null) {
        fun save(change: suspend () -> SubscriptionEntry) {
            if (saving || !scheduleOpen) return
            scheduleOpen = false
            saving = true
            scope.launch {
                try {
                    record = withContext(Dispatchers.IO) { change() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    scheduleFailed = true
                } finally {
                    saving = false
                }
            }
        }
        SubscriptionOptions(
            entry = entry,
            cancel = { scheduleOpen = false },
            selectHours = { hours -> save { schedule(url, hours) } },
            pathChoice = waitForConnection?.let { write -> { enabled -> save { write(url, enabled) } } },
        )
    }
}

@Composable
private fun SubscriptionOptions(
    entry: SubscriptionEntry?,
    cancel: () -> Unit,
    selectHours: (Int?) -> Unit,
    pathChoice: ((Boolean) -> Unit)?,
) {
    val providerHours = SubscriptionSchedule.intervalMs(entry?.intervalHours) / 3_600_000L
    val choices = listOf(
        null to if (entry?.intervalHours == null) "Автоматически · $providerHours ч" else "Как у поставщика · $providerHours ч",
        0 to "Только вручную",
        1 to "Каждый час", 3 to "Каждые 3 часа", 6 to "Каждые 6 часов", 12 to "Каждые 12 часов",
        24 to "Раз в сутки", 72 to "Раз в 3 дня", 168 to "Раз в неделю",
    )
    InstrumentDialog(cancel, title = { Text("Расписание") }, scroll = rememberScrollState(), text = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (pathChoice != null) {
                InstrumentToggleRow(
                    entry?.waitForLerNet == true,
                    pathChoice,
                    Modifier.fillMaxWidth().testTag("subscription_wait_connection"),
                ) { Text("Ждать подключения LerNET") }
                Text(
                    if (entry?.manualOnly == true) {
                        "Сейчас обновление только вручную. Выбор запомним для расписания."
                    } else if (entry?.waitForLerNet == true) {
                        "Ждём обычный VPN или прокси. Путь задают правила кассеты. Вручную можно и без подключения."
                    } else {
                        "Без подключения к LerNET возможен прямой запрос к поставщику."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LightGuide.muted,
                )
                PrintedDivider()
            }
            Text("Интервал на этом устройстве", style = MaterialTheme.typography.titleSmall)
            choices.forEach { (hours, label) ->
                InstrumentChoice(
                    entry?.localHours == hours,
                    { selectHours(hours) },
                    { Text(label) },
                    Modifier.fillMaxWidth().testTag("subscription_hours_${hours ?: "auto"}"),
                )
            }
        }
    }, confirmButton = { InstrumentAuxKey(cancel) { Text("Назад") } })
}

private fun RefreshReceipt.summary(): String = when {
    needsReview -> "Отложено до проверки\n" + SubscriptionApproval.summary(reviewCounts)
    waitingForIdle -> "Отложено. Источник убрал работающую кассету."
    readFailed -> "Не удалось получить список."
    saveFailed -> "Не удалось сохранить изменения."
    else -> buildList {
        add(
            if (added + changed + removed == 0) {
                "Без изменений"
            } else {
                "Добавлено · $added\nИзменено · $changed\nУдалено · $removed"
            }
        )
        if (skipped > 0) add("Пропущено строк · $skipped")
        if (kept) add("Старые кассеты оставлены в папке.")
    }.joinToString("\n")
}
