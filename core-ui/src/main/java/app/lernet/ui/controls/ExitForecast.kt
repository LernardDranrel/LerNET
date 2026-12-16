package app.lernet.ui.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lernet.config.model.CountryFallback
import app.lernet.config.model.FolderConnection
import app.lernet.config.model.MemberOrder
import app.lernet.engine.policy.FolderReadings
import kotlinx.coroutines.delay

/** Dry run of the draft. Never probes a server, changes the live selection or writes a setting. */
@Composable
internal fun FolderForecast(
    members: List<Pair<String, String>>,
    policy: FolderConnection,
    swap: Boolean,
    liveId: String?,
    readings: () -> FolderReadings,
    close: () -> Unit,
) {
    val names = remember(members) { members.toMap() }
    val ids = remember(names) { names.keys.toList() }
    var outage by remember(liveId, swap) { mutableStateOf(swap && liveId in names) }
    var from by remember(liveId, members) { mutableStateOf(liveId?.takeIf(names::containsKey)) }
    var pick by remember { mutableStateOf(false) }
    if (pick) {
        ChoiceSheet("Если перестанет отвечать", members, { pick = false }, chosen = from) {
            from = it
            pick = false
        }
        return
    }
    val latest by rememberUpdatedState(readings)
    var evidence by remember { mutableStateOf(readings()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(members) {
        while (true) {
            evidence = latest()
            now = System.currentTimeMillis()
            delay(3_000)
        }
    }
    val previous = if (outage && swap) from ?: evidence.order(policy, ids, nowMs = now).firstOrNull() else null
    val result = ExitForecast(names, policy, evidence, now, previous)
    InstrumentDialog(onDismissRequest = close, title = { Text("Выбор выхода") }, text = {
        DialogList(
            Modifier.fillMaxWidth().testTag("folder-forecast-list"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (swap) {
                item {
                    InstrumentTabs(listOf(false, true), outage, { if (it) "При сбое" else "При запуске" }, { outage = it })
                }
            }
            if (previous != null) {
                item {
                    LightGuideKey(
                        "Если недоступен · ${names[previous]}", { pick = true },
                        Modifier.fillMaxWidth().testTag("folder-forecast-previous")
                    )
                }
            }
            item { result.Summary() }
            item {
                Text(
                    "Расчёт по текущим настройкам без подключения. Замеры пути действуют 45 секунд.",
                    style = MaterialTheme.typography.bodySmall, color = LightGuide.muted
                )
            }
            items(result.rows, key = { "exit-$it" }) { id -> result.Measurement(id) }
        }
    }, confirmButton = { LightGuideKey("Назад", close, Modifier.fillMaxWidth()) })
}

/** The result and the explanations must refer to the same readings and timestamp. */
internal class ExitForecast(
    val names: Map<String, String>,
    val policy: FolderConnection,
    private val evidence: FolderReadings,
    private val now: Long,
    val previous: String?,
) {
    private val ids = names.keys.toList()
    private val ordered = evidence.order(policy, ids, previous, now)
    private val rank = ordered.withIndex().associate { it.value to it.index + 1 }
    private val other = ids.filter { it !in rank && it != previous }
    val rows = ordered + other
    val target = ordered.firstOrNull()

    fun explanation(): String {
        val requiresCountry = policy.country == CountryFallback.REQUIRE_PREVIOUS
        return when {
            names.isEmpty() -> "В папке пока нет конфигов."
            previous != null && requiresCountry && previous !in policy.countries ->
                "Для этого выхода не указана страна. Укажите её в настройках папки."
            target == null && ids.size == 1 -> "Для смены выхода добавьте ещё один конфиг."
            target == null -> "Проверьте ограничения страны и паузы после сбоев."
            previous != null && requiresCountry ->
                "Подходят только выходы той же страны · ${policy.countries[previous]}. " +
                    "Переключимся после ответа через резерв."
            previous != null && usesDifferentCountry(previous, target) ->
                "Нет доступной пары в той же стране. Разрешён выход из другого региона."
            else -> orderExplanation()
        }
    }

    private fun usesDifferentCountry(from: String, to: String): Boolean =
        policy.country == CountryFallback.PREFER_PREVIOUS &&
            policy.countries[from] != null && policy.countries[to] != policy.countries[from]

    private fun orderExplanation(): String = when {
        policy.order != MemberOrder.IN_ORDER && ordered.none { evidence.paths[it]?.freshAt(now) == true } ->
            "Свежих проверок пути нет. Используется порядок папки."
        previous != null && policy.order == MemberOrder.IN_ORDER ->
            "Учитываем ответ сервера. Перед переключением отдельно проверим путь через выход."
        policy.order == MemberOrder.STABILITY -> "У этого выхода самая длинная серия успешных проверок."
        policy.order == MemberOrder.LATENCY -> "У этого выхода самый быстрый ответ среди подходящих."
        else -> "Используется порядок папки."
    }

    fun label(id: String): String =
        listOfNotNull(rank[id]?.let { "$it." }, names[id], policy.countries[id]).joinToString("  ")

    fun detail(id: String): String {
        val sample = evidence.paths[id]?.takeIf { it.freshAt(now) }
        val server = evidence.servers[id]?.takeIf { it.freshAt(now) }
        return when {
            id !in rank && id in evidence.resting -> "Пауза после сбоя"
            id !in rank -> "Другая или неизвестная страна"
            sample?.latencyMs != null -> "Путь · ${sample.latencyMs} мс · подряд ${sample.consecutiveSuccesses}"
            sample != null -> "Путь не ответил"
            server?.ok == true -> "Сервер отвечает · путь не проверен"
            server != null -> "Сервер не ответил"
            else -> "Нет свежего замера"
        }
    }
}

@Composable
private fun ExitForecast.Measurement(id: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label(id), style = MaterialTheme.typography.titleSmall)
        Text(detail(id), style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    }
}

@Composable
private fun ExitForecast.Summary() {
    InstrumentPlate(fasteners = true, modifier = Modifier.fillMaxWidth()) {
        Text(
            when {
                target == null -> "Нет подходящего резерва"
                previous == null -> "При запуске · ${names[target]}"
                else -> "Проверим первым · ${names[target]}"
            },
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("folder-forecast-result")
        )
        Text(explanation(), style = MaterialTheme.typography.bodySmall, color = LightGuide.muted)
    }
}
