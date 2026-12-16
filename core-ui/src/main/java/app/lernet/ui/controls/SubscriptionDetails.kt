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
import androidx.compose.runtime.key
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
    actions: SubscriptionActions,
    notices: SubscriptionNotices? = null,
    close: () -> Unit,
) {
    val state = remember(url) { SubscriptionScheduleState() }
    val host = remember(url) { runCatching { URI(url).host }.getOrNull() }
    LaunchedEffect(url, notices) { state.load { actions.read(url) } }
    val reading = state.reading
    val entry = reading.record
    val date = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT) }
    fun time(value: Long) = if (value > 0) date.format(Date(value)) else "Нет данных"
    val back = { if (!state.saving) close() }
    val schedule = actions.schedule
    InstrumentDialog(
        back, title = { Text("Подписка") }, scroll = rememberScrollState(), text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(folder, style = MaterialTheme.typography.titleMedium)
                reading.Summary(host, count, ::time)
                entry?.let { it.Schedule(::time) }
                if (schedule != null) state.ScheduleKey(ready = reading is SubscriptionReading.Ready)
                if (!entry?.history.isNullOrEmpty()) key(url) { SubscriptionHistory(entry.history, ::time) }
                PrintedDivider()
                Text(SUBSCRIPTION_CHANGES_HINT, style = MaterialTheme.typography.bodyMedium)
            }
        }, dismissButton = { InstrumentAuxKey(back, Modifier.testTag("subscription_close"), !state.saving) { Text("Закрыть") } },
        confirmButton = {
            InstrumentCommand({
                close()
                actions.request(url)
            }, Modifier.testTag("subscription_refresh"), !state.saving) { Text("Обновить") }
        }
    )
    val scope = rememberCoroutineScope()
    if (state.open && schedule != null) {
        SubscriptionOptions(
            entry = entry,
            cancel = { state.open = false },
            selectHours = { hours -> state.save(scope) { schedule(url, hours) } },
            pathChoice = actions.waitForConnection?.let { write -> { enabled -> state.save(scope) { write(url, enabled) } } },
        )
    }
}

@Composable
private fun SubscriptionScheduleState.ScheduleKey(ready: Boolean) {
    InstrumentAuxKey(
        ::edit,
        Modifier.fillMaxWidth().testTag("subscription_schedule"), enabled = ready && !saving
    ) {
        Text(if (saving) "Сохраняем…" else "Изменить расписание")
    }
    if (saveFailed) Text("Не удалось сохранить расписание. Действуют прежние настройки.", color = LightGuide.warning)
}

@Composable
private fun SubscriptionReading.Summary(host: String?, count: Int, time: (Long) -> String) {
    val entry = record
    Column(
        Modifier.fillMaxWidth().phosphorDisplay().padding(11.dp).testTag("subscription_readings"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InstrumentLamp(
                when {
                    this@Summary is SubscriptionReading.Failed ||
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
            this@Summary is SubscriptionReading.Loading -> Text("Читаем расписание…")
            this@Summary is SubscriptionReading.Failed -> Text("Не удалось прочитать расписание", color = LightGuide.warning)
            entry == null -> Text("Время обновления пока неизвестно")
            else -> entry.LastRefresh(time)
        }
    }
}

@Composable
private fun SubscriptionEntry.LastRefresh(time: (Long) -> String) {
    if (failedSinceSuccess) Text("Последняя попытка не удалась", color = LightGuide.warning)
    if (needsReview) {
        Text(
            SubscriptionApproval.postponed(history.first().reviewCounts),
            Modifier.testTag("subscription_review_pending"), color = LightGuide.warning
        )
    }
    if (waitingForIdle) {
        Text(
            SubscriptionInUse.DESCRIPTION,
            color = LightGuide.warning
        )
    }
    if (lastSuccessMs > 0) {
        Text("Успешная загрузка  ·  " + time(lastSuccessMs))
    } else {
        Text("На этом устройстве ещё не было успешной загрузки.")
    }
    if (lastAttemptMs > lastSuccessMs) Text("Последняя попытка  ·  " + time(lastAttemptMs))
}

@Composable
private fun SubscriptionEntry.Schedule(time: (Long) -> String) {
    if (manualOnly) {
        Text("Только вручную", style = MaterialTheme.typography.titleSmall)
        Text("Папка останется без автоматических запросов. Чтобы получить новый список, нажмите «Обновить».")
        return
    }
    val now = System.currentTimeMillis()
    val path by AppTraffic.bindings.collectAsState()
    val waiting = waitForLerNet && path.route !is AppTraffic.Route.Through
    val due = SubscriptionSchedule.dueAt(this)
    Text(scheduleLabel(), style = MaterialTheme.typography.titleSmall)
    Text(
        when {
            waiting && due <= now ->
                "Срок наступил. Ждём обычный VPN или прокси LerNET."
            waitingForIdle && due <= now ->
                "Срок наступил. Проверим список, когда кассета освободится."
            due <= now -> "Срок уже наступил. LerNET проверит подписку при ближайшем проходе."
            else -> "Не раньше " + time(due) + " по времени устройства."
        }
    )
    if (waitForLerNet) {
        Text(
            "Автозагрузка только при обычном подключении LerNET. Кнопка «Обновить» использует текущую сеть.",
            Modifier.testTag("subscription_path_status"),
            color = LightGuide.phosphor,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    val hours = SubscriptionSchedule.intervalMs(localHours ?: intervalHours) / 3_600_000L
    Text(
        "Обычный интервал · " + hours + " ч. Время следующей попытки может сдвигаться.",
        color = LightGuide.muted, style = MaterialTheme.typography.bodySmall
    )
}

private fun SubscriptionEntry.scheduleLabel() = when {
    waitingForIdle -> "Повтор после смены кассеты"
    needsReview -> "Следующая сверка подписки"
    failedSinceSuccess && lastAttemptMs > 0 -> "Повтор после ошибки"
    else -> "Автообновление"
}

@Composable
private fun SubscriptionHistory(events: List<RefreshReceipt>, time: (Long) -> String) {
    var historyOpen by remember { mutableStateOf(false) }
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
                Text(event.summary(), color = if (event.warning()) LightGuide.warning else LightGuide.phosphor)
            }
        }
    }
}

private fun RefreshReceipt.warning(): Boolean {
    val incomplete = waitingForIdle || needsReview || kept || skipped > 0
    return readFailed || saveFailed || incomplete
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
